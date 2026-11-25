package com.bitmq.market.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.dto.MarketSymbolResponseDto;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.indicator.TechnicalIndicatorCalculator;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.MarketSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class MarketDataService {

    private final TechnicalIndicatorCalculator indicatorCalculator;
    private final ObjectMapper objectMapper;
    private final TradingPositionMapper tradingPositionMapper;

    private final Map<String, BigDecimal> currentPrices = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> markPrices = new ConcurrentHashMap<>();
    private final Map<String, List<KlineBar>> klineHistory = new ConcurrentHashMap<>();
    private final List<MarketSymbolResponseDto> cachedSymbols = new CopyOnWriteArrayList<>();
    private final List<MarketSymbolResponseDto> cachedSimulatedSymbols = new CopyOnWriteArrayList<>();
    private final Map<String, BigDecimal> change24hMap = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> volume24hMap = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> bid1Map = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> ask1Map = new ConcurrentHashMap<>();

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .readTimeout(8, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .build();

    private static final String OKX_INSTRUMENTS_URL = "https://www.okx.com/api/v5/public/instruments?instType=SWAP";

    private static final Map<String, BigDecimal> DEFAULT_BASE_PRICES = Map.of(
            "BTCUSDT", new BigDecimal("60000.00"),
            "ETHUSDT", new BigDecimal("2500.00"),
            "SOLUSDT", new BigDecimal("68.00"),
            "BNBUSDT", new BigDecimal("600.00"),
            "DOGEUSDT", new BigDecimal("0.1500"),
            "NVDAUSDT", new BigDecimal("140.00")
    );

    @PostConstruct
    public void init() {
        // 初始化基准预设价格
        DEFAULT_BASE_PRICES.forEach(this::initSymbol);
    }

    public synchronized void resetSymbolWithRealTicker(String symbol, BigDecimal realPrice, BigDecimal change24h, BigDecimal volume24h, BigDecimal bid1, BigDecimal ask1) {
        if (realPrice == null || realPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        if (change24h != null) {
            change24hMap.put(symbol, change24h);
        }
        if (volume24h != null) {
            volume24hMap.put(symbol, volume24h);
        }
        if (bid1 != null && bid1.compareTo(BigDecimal.ZERO) > 0) {
            bid1Map.put(symbol, bid1);
        }
        if (ask1 != null && ask1.compareTo(BigDecimal.ZERO) > 0) {
            ask1Map.put(symbol, ask1);
        }
        initSymbol(symbol, realPrice, change24h);
        log.info("币种 {} 市场基准行情已更新为真实行情: price={}, change24h={}, volume24h={}", symbol, realPrice, change24h, volume24h);
    }

    public synchronized void resetSymbolWithRealPrice(String symbol, BigDecimal realPrice) {
        resetSymbolWithRealTicker(symbol, realPrice, null, null, null, null);
    }

    private void initSymbol(String symbol, BigDecimal basePrice) {
        initSymbol(symbol, basePrice, change24hMap.get(symbol));
    }

    private void initSymbol(String symbol, BigDecimal basePrice, BigDecimal change24h) {
        currentPrices.put(symbol, basePrice);
        markPrices.putIfAbsent(symbol, basePrice);

        List<KlineBar> bars = new CopyOnWriteArrayList<>();
        long now = System.currentTimeMillis();
        int totalBars = 240;

        double driftPct = (change24h != null) ? change24h.doubleValue() * (240.0 / 1440.0) : 0.0;
        BigDecimal startPrice = basePrice.divide(BigDecimal.valueOf(1.0 + driftPct), 4, RoundingMode.HALF_UP);
        BigDecimal priceStep = basePrice.subtract(startPrice).divide(BigDecimal.valueOf(totalBars), 4, RoundingMode.HALF_UP);

        for (int i = totalBars; i >= 0; i--) {
            BigDecimal trendPrice = startPrice.add(priceStep.multiply(BigDecimal.valueOf(totalBars - i)));
            BigDecimal noise = BigDecimal.valueOf((Math.random() - 0.49) * 0.002).multiply(trendPrice);
            BigDecimal price = trendPrice.add(noise).setScale(4, RoundingMode.HALF_UP);
            bars.add(KlineBar.builder()
                    .openTime(now - i * 60000L)
                    .open(price)
                    .high(price.multiply(new BigDecimal("1.001")).setScale(4, RoundingMode.HALF_UP))
                    .low(price.multiply(new BigDecimal("0.999")).setScale(4, RoundingMode.HALF_UP))
                    .close(price)
                    .volume(new BigDecimal("150.00"))
                    .closeTime(now - i * 60000L + 59999L)
                    .build());
        }
        klineHistory.put(symbol, bars);
    }

    public void updatePrice(String symbol, BigDecimal price) {
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) return;
        currentPrices.put(symbol, price);
        // 仅在尚未收到独立标记价格频道数据时作为兜底初始化，避免用最新成交价覆盖真实 markPx
        markPrices.putIfAbsent(symbol, price);

        List<KlineBar> bars = klineHistory.computeIfAbsent(symbol, k -> new CopyOnWriteArrayList<>());
        if (!bars.isEmpty()) {
            KlineBar last = bars.get(bars.size() - 1);
            long now = System.currentTimeMillis();
            if (last.getCloseTime() > 0 && now > last.getCloseTime()) {
                KlineBar newBar = KlineBar.builder()
                        .openTime(last.getCloseTime() + 1)
                        .open(last.getClose())
                        .high(price.max(last.getClose()))
                        .low(price.min(last.getClose()))
                        .close(price)
                        .volume(new BigDecimal("100.00"))
                        .closeTime(last.getCloseTime() + 60000L)
                        .build();
                bars.add(newBar);
                if (bars.size() > 300) {
                    bars.remove(0);
                }
            } else {
                last.setClose(price);
                if (price.compareTo(last.getHigh()) > 0) last.setHigh(price);
                if (price.compareTo(last.getLow()) < 0) last.setLow(price);
            }
        } else {
            initSymbol(symbol, price);
        }
    }

    public void updateMarkPrice(String symbol, BigDecimal markPrice) {
        if (symbol == null || symbol.trim().isEmpty() || markPrice == null || markPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        markPrices.put(symbol.trim().toUpperCase(), markPrice);
    }

    public void updateTicker(String symbol, BigDecimal price, BigDecimal change24h, BigDecimal volume24h, BigDecimal bid1, BigDecimal ask1) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return;
        }
        String sym = symbol.trim().toUpperCase();
        if (price != null && price.compareTo(BigDecimal.ZERO) > 0) {
            updatePrice(sym, price);
        }
        if (change24h != null) {
            change24hMap.put(sym, change24h);
        }
        if (volume24h != null) {
            volume24hMap.put(sym, volume24h);
        }
        if (bid1 != null && bid1.compareTo(BigDecimal.ZERO) > 0) {
            bid1Map.put(sym, bid1);
        }
        if (ask1 != null && ask1.compareTo(BigDecimal.ZERO) > 0) {
            ask1Map.put(sym, ask1);
        }
    }

    public void updateTicker(String symbol, BigDecimal price, BigDecimal change24h, BigDecimal volume24h) {
        updateTicker(symbol, price, change24h, volume24h, null, null);
    }

    public BigDecimal getCurrentPrice(String symbol) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return BigDecimal.ZERO;
        }
        String sym = symbol.trim().toUpperCase();

        // 1. 优先获取内存中已维护的最新价
        BigDecimal cached = currentPrices.get(sym);
        if (cached != null && cached.compareTo(BigDecimal.ZERO) > 0) {
            return cached;
        }

        // 2. 内存缺失时，立即同步向 OKX REST 接口请求真实行情 (按需实时对齐)
        BigDecimal realPrice = fetchPriceFromOkx(sym);
        if (realPrice != null && realPrice.compareTo(BigDecimal.ZERO) > 0) {
            resetSymbolWithRealPrice(sym, realPrice);
            return realPrice;
        }

        // 3. 检查是否有预设基准价格
        if (DEFAULT_BASE_PRICES.containsKey(sym)) {
            BigDecimal defaultPrice = DEFAULT_BASE_PRICES.get(sym);
            resetSymbolWithRealPrice(sym, defaultPrice);
            return defaultPrice;
        }

        // 4. 从持仓数据中回退保底价格 (持仓开仓价)，杜绝脱离市场
        BigDecimal fallbackPrice = getFallbackPriceFromPosition(sym);
        if (fallbackPrice != null && fallbackPrice.compareTo(BigDecimal.ZERO) > 0) {
            log.warn("【行情保底回退】币种 {} 使用持仓开仓价 {} 作为保底基准", sym, fallbackPrice);
            resetSymbolWithRealPrice(sym, fallbackPrice);
            return fallbackPrice;
        }

        log.error("【行情脱节警告】币种 {} 无法获取实时行情，且无历史持仓参考价！", sym);
        return BigDecimal.ZERO;
    }

    public BigDecimal getMarkPrice(String symbol) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return BigDecimal.ZERO;
        }
        String sym = symbol.trim().toUpperCase();
        BigDecimal mark = markPrices.get(sym);
        if (mark != null && mark.compareTo(BigDecimal.ZERO) > 0) {
            return mark;
        }
        return getCurrentPrice(sym);
    }

    public BigDecimal fetchPriceFromOkx(String symbol) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return null;
        }
        String instId = toOkxInstId(symbol.trim().toUpperCase());
        String url = "https://www.okx.com/api/v5/market/ticker?instId=" + instId;
        Request request = new Request.Builder().url(url).build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                String bodyStr = response.body().string();
                JsonNode root = objectMapper.readTree(bodyStr);
                if ("0".equals(root.path("code").asText()) && root.has("data") && root.path("data").isArray()) {
                    JsonNode item = root.path("data").get(0);
                    if (item != null) {
                        String lastPrice = item.path("last").asText();
                        if (!lastPrice.isEmpty()) {
                            BigDecimal price = new BigDecimal(lastPrice);
                            BigDecimal change24h = null;
                            String open24hStr = item.path("open24h").asText();
                            if (!open24hStr.isEmpty()) {
                                BigDecimal open24h = new BigDecimal(open24hStr);
                                if (open24h.compareTo(BigDecimal.ZERO) > 0) {
                                    change24h = price.subtract(open24h).divide(open24h, 6, RoundingMode.HALF_UP);
                                }
                            }
                            BigDecimal volume24h = null;
                            String vol24hStr = item.path("vol24h").asText();
                            if (!vol24hStr.isEmpty()) {
                                volume24h = new BigDecimal(vol24hStr);
                            }
                            BigDecimal bid1 = null;
                            String bidPxStr = item.path("bidPx").asText();
                            if (!bidPxStr.isEmpty()) {
                                bid1 = new BigDecimal(bidPxStr);
                            }
                            BigDecimal ask1 = null;
                            String askPxStr = item.path("askPx").asText();
                            if (!askPxStr.isEmpty()) {
                                ask1 = new BigDecimal(askPxStr);
                            }

                            updateTicker(symbol, price, change24h, volume24h, bid1, ask1);
                            log.info("【OKX REST 即时对齐成功】币种: {}, 真实市场价格: {}, 24h涨跌幅: {}, 24h成交量: {}", symbol, price, change24h, volume24h);
                            return price;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX REST 即时拉取行情异常: symbol={}, 错误: {}", symbol, e.getMessage());
        }
        return null;
    }

    private String toOkxInstId(String symbol) {
        if (symbol != null && symbol.endsWith("USDT")) {
            return symbol.substring(0, symbol.length() - 4) + "-USDT-SWAP";
        }
        return symbol;
    }

    private BigDecimal getFallbackPriceFromPosition(String symbol) {
        try {
            if (tradingPositionMapper == null) {
                return null;
            }
            LambdaQueryWrapper<TradingPosition> wrapper = new LambdaQueryWrapper<TradingPosition>()
                    .eq(TradingPosition::getSymbol, symbol)
                    .orderByDesc(TradingPosition::getId)
                    .last("LIMIT 1");
            TradingPosition pos = tradingPositionMapper.selectOne(wrapper);
            if (pos != null) {
                if (pos.getEntryPrice() != null && pos.getEntryPrice().compareTo(BigDecimal.ZERO) > 0) {
                    return pos.getEntryPrice();
                }
                if (pos.getMarkPrice() != null && pos.getMarkPrice().compareTo(BigDecimal.ZERO) > 0 && pos.getMarkPrice().compareTo(new BigDecimal("10.00")) != 0) {
                    return pos.getMarkPrice();
                }
            }
        } catch (Exception e) {
            log.trace("从持仓查询保底价格异常: {}", e.getMessage());
        }
        return null;
    }

    public List<KlineBar> getKlineHistory(String symbol) {
        List<KlineBar> bars = klineHistory.get(symbol);
        if (bars == null) {
            initSymbol(symbol, getCurrentPrice(symbol));
            bars = klineHistory.get(symbol);
        }
        return bars;
    }

    public MarketSnapshot getSnapshot(String symbol) {
        BigDecimal price = getCurrentPrice(symbol);
        BigDecimal mark = getMarkPrice(symbol);
        List<KlineBar> bars = getKlineHistory(symbol);

        BigDecimal bid1 = bid1Map.get(symbol);
        if (bid1 == null || bid1.compareTo(BigDecimal.ZERO) <= 0) {
            bid1 = price.multiply(new BigDecimal("0.9999")).setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal ask1 = ask1Map.get(symbol);
        if (ask1 == null || ask1.compareTo(BigDecimal.ZERO) <= 0) {
            ask1 = price.multiply(new BigDecimal("1.0001")).setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal spreadPct = ask1.subtract(bid1).divide(bid1, 6, RoundingMode.HALF_UP);

        BigDecimal ema20 = indicatorCalculator.calculateEma(bars, 20);
        BigDecimal ema50 = indicatorCalculator.calculateEma(bars, 50);
        BigDecimal ema200 = indicatorCalculator.calculateEma(bars, 200);
        BigDecimal rsi14 = indicatorCalculator.calculateRsi(bars, 14);
        BigDecimal atr = indicatorCalculator.calculateAtr(bars, 14);
        BigDecimal upper = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, true);
        BigDecimal lower = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, false);
        BigDecimal middle = upper.add(lower).divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);

        TechnicalIndicatorCalculator.MacdResult macd = indicatorCalculator.calculateMacd(bars);
        BigDecimal macdDif = macd.getDif();
        BigDecimal macdDea = macd.getDea();
        BigDecimal macdHist = macd.getHistogram();

        BigDecimal change24h = change24hMap.get(symbol);
        if (change24h == null && bars != null && bars.size() >= 2) {
            BigDecimal firstClose = bars.get(0).getClose();
            if (firstClose != null && firstClose.compareTo(BigDecimal.ZERO) > 0) {
                change24h = price.subtract(firstClose).divide(firstClose, 6, RoundingMode.HALF_UP);
            }
        }
        if (change24h == null) {
            change24h = BigDecimal.ZERO;
        }

        BigDecimal volume24h = volume24hMap.get(symbol);
        if (volume24h == null && bars != null && !bars.isEmpty()) {
            BigDecimal sumVol = BigDecimal.ZERO;
            for (KlineBar b : bars) {
                if (b.getVolume() != null) {
                    sumVol = sumVol.add(b.getVolume());
                }
            }
            volume24h = sumVol.setScale(2, RoundingMode.HALF_UP);
        }
        if (volume24h == null) {
            volume24h = BigDecimal.valueOf(1000);
        }

        return MarketSnapshot.builder()
                .symbol(symbol)
                .currentPrice(price)
                .markPrice(mark)
                .bid1Price(bid1)
                .ask1Price(ask1)
                .spreadPct(spreadPct)
                .change24hPct(change24h)
                .volume24h(volume24h)
                .fundingRate(new BigDecimal("0.0001"))  // 0.01%
                .ema20(ema20)
                .ema50(ema50)
                .ema200(ema200)
                .rsi14(rsi14)
                .macdDif(macdDif)
                .macdDea(macdDea)
                .macdHist(macdHist)
                .atr(atr)
                .bollingerUpper(upper)
                .bollingerMiddle(middle)
                .bollingerLower(lower)
                .timestamp(System.currentTimeMillis())
                .build();
    }

    public List<MarketSymbolResponseDto> getAllSupportedSymbols() {
        return getAllSupportedSymbols(false);
    }

    public List<MarketSymbolResponseDto> getAllSupportedSymbols(boolean okxSimulated) {
        List<MarketSymbolResponseDto> targetCache = okxSimulated ? cachedSimulatedSymbols : cachedSymbols;
        if (!targetCache.isEmpty()) {
            return targetCache;
        }
        fetchSymbolsFromOkx(okxSimulated, targetCache);
        if (targetCache.isEmpty()) {
            initFallbackSymbols(targetCache);
        }
        return targetCache;
    }

    private synchronized void fetchSymbolsFromOkx(boolean okxSimulated, List<MarketSymbolResponseDto> targetCache) {
        if (!targetCache.isEmpty()) {
            return;
        }
        try {
            Request.Builder reqBuilder = new Request.Builder().url(OKX_INSTRUMENTS_URL);
            if (okxSimulated) {
                reqBuilder.addHeader("x-simulated-trading", "1");
            }
            Request request = reqBuilder.build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if ("0".equals(root.path("code").asText()) && root.has("data")) {
                        List<MarketSymbolResponseDto> list = new ArrayList<>();
                        for (JsonNode item : root.path("data")) {
                            String instId = item.path("instId").asText();
                            String settleCcy = item.path("settleCcy").asText();
                            String state = item.path("state").asText();

                            if ("USDT".equalsIgnoreCase(settleCcy) && "live".equalsIgnoreCase(state) && instId.endsWith("-USDT-SWAP")) {
                                String baseAsset = instId.substring(0, instId.indexOf("-USDT-SWAP"));
                                String symbol = baseAsset + "USDT";
                                int lever = item.path("lever").asInt(20);
                                String instCategory = item.path("instCategory").asText();

                                String category = "加密货币";
                                String displayName = baseAsset;

                                if ("3".equals(instCategory) || "NVDA".equalsIgnoreCase(baseAsset) || "TSLA".equalsIgnoreCase(baseAsset) || "AAPL".equalsIgnoreCase(baseAsset)) {
                                    category = "美股合约/合成资产";
                                    if ("NVDA".equalsIgnoreCase(baseAsset)) displayName = "NVIDIA Corporation (英伟达)";
                                    else if ("TSLA".equalsIgnoreCase(baseAsset)) displayName = "Tesla Inc (特斯拉)";
                                    else if ("AAPL".equalsIgnoreCase(baseAsset)) displayName = "Apple Inc (苹果)";
                                } else if ("BTC".equalsIgnoreCase(baseAsset)) {
                                    displayName = "Bitcoin";
                                    category = "主流 Layer1";
                                } else if ("ETH".equalsIgnoreCase(baseAsset)) {
                                    displayName = "Ethereum";
                                    category = "主流 Layer1";
                                } else if ("SOL".equalsIgnoreCase(baseAsset)) {
                                    displayName = "Solana";
                                    category = "高性能公链";
                                } else if ("DOGE".equalsIgnoreCase(baseAsset) || "PEPE".equalsIgnoreCase(baseAsset) || "SHIB".equalsIgnoreCase(baseAsset)) {
                                    category = "Meme 概念";
                                }

                                list.add(MarketSymbolResponseDto.builder()
                                        .symbol(symbol)
                                        .baseAsset(baseAsset)
                                        .settleCcy(settleCcy)
                                        .displayName(displayName)
                                        .category(category)
                                        .maxLeverage(lever)
                                        .build());
                            }
                        }

                        // 置顶热门和特殊资产（如 NVDA, BTC, ETH, SOL, BNB, DOGE）
                        list.sort((a, b) -> {
                            int rankA = getSymbolRank(a.getSymbol());
                            int rankB = getSymbolRank(b.getSymbol());
                            if (rankA != rankB) return Integer.compare(rankA, rankB);
                            return a.getSymbol().compareTo(b.getSymbol());
                        });

                        targetCache.addAll(list);
                        log.info("成功从 OKX ({}) 加载 {} 个永续合约交易对", okxSimulated ? "模拟盘" : "主网", targetCache.size());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("从 OKX 获取交易对列表失败，将加载保底列表: {}", e.getMessage());
        }
    }

    private int getSymbolRank(String symbol) {
        if ("BTCUSDT".equalsIgnoreCase(symbol)) return 1;
        if ("ETHUSDT".equalsIgnoreCase(symbol)) return 2;
        if ("SOLUSDT".equalsIgnoreCase(symbol)) return 3;
        if ("NVDAUSDT".equalsIgnoreCase(symbol)) return 4;
        if ("BNBUSDT".equalsIgnoreCase(symbol)) return 5;
        if ("DOGEUSDT".equalsIgnoreCase(symbol)) return 6;
        if (symbol.startsWith("TSLA") || symbol.startsWith("AAPL")) return 7;
        return 50;
    }

    private synchronized void initFallbackSymbols(List<MarketSymbolResponseDto> targetCache) {
        if (!targetCache.isEmpty()) return;
        List<MarketSymbolResponseDto> fallbacks = List.of(
                MarketSymbolResponseDto.builder().symbol("NVDAUSDT").baseAsset("NVDA").settleCcy("USDT").displayName("NVIDIA Corporation (英伟达)").category("美股合约/合成资产").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("BTCUSDT").baseAsset("BTC").settleCcy("USDT").displayName("Bitcoin").category("主流 Layer1").maxLeverage(100).build(),
                MarketSymbolResponseDto.builder().symbol("ETHUSDT").baseAsset("ETH").settleCcy("USDT").displayName("Ethereum").category("主流 Layer1").maxLeverage(100).build(),
                MarketSymbolResponseDto.builder().symbol("SOLUSDT").baseAsset("SOL").settleCcy("USDT").displayName("Solana").category("高性能公链").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("BNBUSDT").baseAsset("BNB").settleCcy("USDT").displayName("BNB Chain").category("平台公链").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("DOGEUSDT").baseAsset("DOGE").settleCcy("USDT").displayName("Dogecoin").category("Meme 概念").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("PEPEUSDT").baseAsset("PEPE").settleCcy("USDT").displayName("Pepe").category("Meme 概念").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("XRPUSDT").baseAsset("XRP").settleCcy("USDT").displayName("Ripple").category("支付协议").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("SUIUSDT").baseAsset("SUI").settleCcy("USDT").displayName("Sui Network").category("Move公链").maxLeverage(50).build(),
                MarketSymbolResponseDto.builder().symbol("AVAXUSDT").baseAsset("AVAX").settleCcy("USDT").displayName("Avalanche").category("高性能公链").maxLeverage(50).build()
        );
        targetCache.addAll(fallbacks);
    }
}
