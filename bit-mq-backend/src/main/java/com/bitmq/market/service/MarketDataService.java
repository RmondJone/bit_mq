package com.bitmq.market.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.dto.MarketSymbolResponseDto;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.indicator.TechnicalIndicatorCalculator;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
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
import java.util.Comparator;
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
    private final Map<String, Map<String, List<KlineBar>>> multiTfKlineHistory = new ConcurrentHashMap<>();
    private final Map<String, Boolean> klineSourceRealMap = new ConcurrentHashMap<>();
    private final Map<String, Long> klineLastSyncTimeMap = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> fundingRateMap = new ConcurrentHashMap<>();
    private final Map<String, Long> fundingRateLastSyncMap = new ConcurrentHashMap<>();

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
    private static final int KLINE_HISTORY_LIMIT = 300;
    private static final long FUNDING_RATE_TTL_MS = 5 * 60_000L;
    private static final long OKX_MIN_REQUEST_INTERVAL_MS = 120L;
    private static final long OKX_429_COOLDOWN_MS = 15_000L;
    private static final BigDecimal DEFAULT_FUNDING_RATE = new BigDecimal("0.0001");

    private final Object okxRateLimitLock = new Object();
    private volatile long lastOkxPublicRestCallMs = 0L;
    private volatile long okxPublicCooldownUntilMs = 0L;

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
        // 初始化基准预设价格（不阻塞启动，真实历史K线在首次读取时按需拉取）
        DEFAULT_BASE_PRICES.forEach(this::initSymbol);
    }

    public synchronized void resetSymbolWithRealTicker(String symbol, BigDecimal realPrice, BigDecimal change24h, BigDecimal volume24h, BigDecimal bid1, BigDecimal ask1) {
        if (realPrice == null || realPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        String sym = symbol.trim().toUpperCase();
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
        initSymbol(sym, realPrice, change24h);
        log.info("币种 {} 市场基准行情已更新为真实行情: price={}, change24h={}, volume24h={}", sym, realPrice, change24h, volume24h);
    }

    public synchronized void resetSymbolWithRealPrice(String symbol, BigDecimal realPrice) {
        resetSymbolWithRealTicker(symbol, realPrice, null, null, null, null);
    }

    private void initSymbol(String symbol, BigDecimal basePrice) {
        initSymbol(symbol, basePrice, change24hMap.get(symbol));
    }

    private void initSymbol(String symbol, BigDecimal basePrice, BigDecimal change24h) {
        String sym = symbol.trim().toUpperCase();
        currentPrices.put(sym, basePrice);
        markPrices.putIfAbsent(sym, basePrice);

        List<KlineBar> bars = buildFallbackBars(basePrice, change24h, KlineTimeframe.M1);
        klineHistory.put(sym, bars);
        Map<String, List<KlineBar>> tfMap = multiTfKlineHistory.computeIfAbsent(sym, k -> new ConcurrentHashMap<>());
        // 仅在尚未拉取到真实 1m K线时先放置兜底缓冲，防止覆盖真实K线
        tfMap.putIfAbsent(KlineTimeframe.M1.getCode(), bars);
    }

    private List<KlineBar> buildFallbackBars(BigDecimal basePrice, BigDecimal change24h, KlineTimeframe tf) {
        List<KlineBar> bars = new CopyOnWriteArrayList<>();
        long now = System.currentTimeMillis();
        int totalBars = KLINE_HISTORY_LIMIT;
        long stepMs = tf.getDurationMs();

        double ratioOfDay = Math.min(1.0, (double) (totalBars * stepMs) / 86_400_000.0);
        double driftPct = (change24h != null) ? change24h.doubleValue() * ratioOfDay : 0.0;
        if (Math.abs(1.0 + driftPct) < 0.05) {
            driftPct = 0.0;
        }
        BigDecimal startPrice = basePrice.divide(BigDecimal.valueOf(1.0 + driftPct), 4, RoundingMode.HALF_UP);
        BigDecimal priceStep = basePrice.subtract(startPrice).divide(BigDecimal.valueOf(totalBars), 4, RoundingMode.HALF_UP);

        for (int i = totalBars; i >= 0; i--) {
            BigDecimal trendPrice = startPrice.add(priceStep.multiply(BigDecimal.valueOf(totalBars - i)));
            BigDecimal noise = BigDecimal.valueOf((Math.random() - 0.49) * 0.002).multiply(trendPrice);
            BigDecimal price = trendPrice.add(noise).setScale(4, RoundingMode.HALF_UP);
            long openTs = now - i * stepMs;
            bars.add(KlineBar.builder()
                    .openTime(openTs)
                    .open(price)
                    .high(price.multiply(new BigDecimal("1.001")).setScale(4, RoundingMode.HALF_UP))
                    .low(price.multiply(new BigDecimal("0.999")).setScale(4, RoundingMode.HALF_UP))
                    .close(price)
                    .volume(new BigDecimal("150.00"))
                    .closeTime(openTs + stepMs - 1)
                    .closed(i > 0)
                    .build());
        }
        return bars;
    }

    public void updatePrice(String symbol, BigDecimal price) {
        if (symbol == null || symbol.trim().isEmpty() || price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        String sym = symbol.trim().toUpperCase();
        currentPrices.put(sym, price);
        markPrices.putIfAbsent(sym, price);

        long now = System.currentTimeMillis();
        List<KlineBar> bars1m = klineHistory.computeIfAbsent(sym, k -> new CopyOnWriteArrayList<>());
        if (!bars1m.isEmpty()) {
            applyLivePriceToBars(bars1m, price, KlineTimeframe.M1.getDurationMs(), now);
        } else {
            initSymbol(sym, price);
        }

        // 同步更新各已缓存周期的当前活跃K线最新价与高低价
        Map<String, List<KlineBar>> tfMap = multiTfKlineHistory.get(sym);
        if (tfMap != null) {
            for (Map.Entry<String, List<KlineBar>> entry : tfMap.entrySet()) {
                KlineTimeframe tf = KlineTimeframe.fromCode(entry.getKey());
                List<KlineBar> tfBars = entry.getValue();
                if (tf != null && tfBars != null && !tfBars.isEmpty() && tfBars != bars1m) {
                    applyLivePriceToBars(tfBars, price, tf.getDurationMs(), now);
                }
            }
        }
    }

    private void applyLivePriceToBars(List<KlineBar> bars, BigDecimal price, long durationMs, long now) {
        if (bars.isEmpty()) {
            return;
        }
        KlineBar last = bars.get(bars.size() - 1);
        if (last.getCloseTime() > 0 && now > last.getCloseTime()) {
            last.setClosed(true);
            long alignedOpen = last.getCloseTime() + 1;
            while (alignedOpen + durationMs <= now) {
                alignedOpen += durationMs;
            }
            KlineBar newBar = KlineBar.builder()
                    .openTime(alignedOpen)
                    .open(last.getClose())
                    .high(price.max(last.getClose()))
                    .low(price.min(last.getClose()))
                    .close(price)
                    .volume(BigDecimal.ZERO)
                    .closeTime(alignedOpen + durationMs - 1)
                    .closed(false)
                    .build();
            bars.add(newBar);
            if (bars.size() > 300) {
                bars.remove(0);
            }
        } else {
            last.setClose(price);
            if (price.compareTo(last.getHigh()) > 0) {
                last.setHigh(price);
            }
            if (price.compareTo(last.getLow()) < 0) {
                last.setLow(price);
            }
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
        String sym = symbol.trim().toUpperCase();
        String instId = toOkxInstId(sym);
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
                            BigDecimal volume24h = parseOkxTickerQuoteVolume24h(item, price);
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

                            updateTicker(sym, price, change24h, volume24h, bid1, ask1);
                            log.info("【OKX REST 即时对齐成功】币种: {}, 真实市场价格: {}, 24h涨跌幅: {}, 24h成交量: {}", sym, price, change24h, volume24h);
                            return price;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX REST 即时拉取行情异常: symbol={}, 错误: {}", sym, e.getMessage());
        }
        return null;
    }

    /**
     * 按周期拉取并缓存交易所真实历史 K 线 (按时间升序排列，含真实 OHLCV 与是否收盘标记)
     */
    public List<KlineBar> getKlineHistory(String symbol, KlineTimeframe timeframe) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String sym = symbol.trim().toUpperCase();
        KlineTimeframe tf = timeframe != null ? timeframe : KlineTimeframe.M1;
        String cacheKey = sym + ":" + tf.getCode();

        Map<String, List<KlineBar>> tfMap = multiTfKlineHistory.computeIfAbsent(sym, k -> new ConcurrentHashMap<>());
        List<KlineBar> existing = tfMap.get(tf.getCode());
        long now = System.currentTimeMillis();
        long lastSync = klineLastSyncTimeMap.getOrDefault(cacheKey, 0L);
        long ttlMs = resolveKlineRefreshTtlMs(tf);

        if (existing == null || (now - lastSync) >= ttlMs) {
            List<KlineBar> realBars = fetchRealKlinesFromOkx(sym, tf, KLINE_HISTORY_LIMIT);
            if (realBars != null && !realBars.isEmpty()) {
                List<KlineBar> copy = new CopyOnWriteArrayList<>(realBars);
                tfMap.put(tf.getCode(), copy);
                if (tf == KlineTimeframe.M1) {
                    klineHistory.put(sym, copy);
                }
                klineSourceRealMap.put(cacheKey, true);
                klineLastSyncTimeMap.put(cacheKey, System.currentTimeMillis());

                // 同步最新收盘价到现价映射（仅当现价尚未由 WebSocket 更新过）
                KlineBar latest = copy.get(copy.size() - 1);
                if (latest.getClose() != null && latest.getClose().compareTo(BigDecimal.ZERO) > 0) {
                    currentPrices.putIfAbsent(sym, latest.getClose());
                    markPrices.putIfAbsent(sym, latest.getClose());
                }
                return copy;
            }
            // 拉取失败或处于限频冷却期时，也更新 lastSync 避免每秒高频重试雪崩
            if (existing != null && !existing.isEmpty()) {
                klineLastSyncTimeMap.put(cacheKey, System.currentTimeMillis());
                return existing;
            }
        }

        if (existing != null && !existing.isEmpty()) {
            return existing;
        }

        // 网络不可用时的兜底构造
        BigDecimal price = getCurrentPrice(sym);
        List<KlineBar> fallback = buildFallbackBars(price, change24hMap.get(sym), tf);
        tfMap.putIfAbsent(tf.getCode(), fallback);
        if (tf == KlineTimeframe.M1) {
            klineHistory.putIfAbsent(sym, fallback);
        }
        klineSourceRealMap.putIfAbsent(cacheKey, false);
        klineLastSyncTimeMap.put(cacheKey, System.currentTimeMillis());
        return tfMap.get(tf.getCode());
    }

    public List<KlineBar> getKlineHistory(String symbol) {
        return getKlineHistory(symbol, KlineTimeframe.M1);
    }

    public boolean isRealKlineCached(String symbol, KlineTimeframe timeframe) {
        if (symbol == null || timeframe == null) {
            return false;
        }
        return Boolean.TRUE.equals(klineSourceRealMap.get(symbol.trim().toUpperCase() + ":" + timeframe.getCode()));
    }

    public List<KlineBar> fetchRealKlinesFromOkx(String symbol, KlineTimeframe timeframe, int limit) {
        if (symbol == null || symbol.trim().isEmpty() || timeframe == null) {
            return Collections.emptyList();
        }
        if (!acquireOkxPublicRestSlot()) {
            return Collections.emptyList();
        }
        String sym = symbol.trim().toUpperCase();
        String instId = toOkxInstId(sym);
        int boundedLimit = Math.max(20, Math.min(limit, 300));
        String url = "https://www.okx.com/api/v5/market/candles?instId=" + instId
                + "&bar=" + timeframe.getOkxBar()
                + "&limit=" + boundedLimit;
        Request request = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (response.code() == 429) {
                okxPublicCooldownUntilMs = System.currentTimeMillis() + OKX_429_COOLDOWN_MS;
                log.warn("【OKX 限频保护】触发 HTTP 429，暂停公开 K 线 REST 拉取 {} 秒: symbol={}, tf={}",
                        OKX_429_COOLDOWN_MS / 1000, sym, timeframe.getCode());
                return Collections.emptyList();
            }
            if (response.isSuccessful() && response.body() != null) {
                JsonNode root = objectMapper.readTree(response.body().string());
                List<KlineBar> bars = parseOkxCandles(root, timeframe);
                if (!bars.isEmpty()) {
                    log.debug("【OKX 真实K线同步】symbol={}, tf={}, bars={}, latestClose={}, closed={}",
                            sym, timeframe.getCode(), bars.size(),
                            bars.get(bars.size() - 1).getClose(),
                            bars.get(bars.size() - 1).isClosed());
                }
                return bars;
            }
        } catch (Exception e) {
            log.warn("OKX 历史K线拉取失败: symbol={}, tf={}, err={}", sym, timeframe.getCode(), e.getMessage());
        }
        return Collections.emptyList();
    }

    private boolean acquireOkxPublicRestSlot() {
        long now = System.currentTimeMillis();
        if (now < okxPublicCooldownUntilMs) {
            return false;
        }
        synchronized (okxRateLimitLock) {
            now = System.currentTimeMillis();
            if (now < okxPublicCooldownUntilMs) {
                return false;
            }
            long waitMs = (lastOkxPublicRestCallMs + OKX_MIN_REQUEST_INTERVAL_MS) - now;
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            lastOkxPublicRestCallMs = System.currentTimeMillis();
            return true;
        }
    }

    /**
     * 解析 OKX /api/v5/market/candles 响应并反转排列为时间升序
     */
    public List<KlineBar> parseOkxCandles(JsonNode root, KlineTimeframe timeframe) {
        if (root == null || !"0".equals(root.path("code").asText()) || !root.path("data").isArray()) {
            return Collections.emptyList();
        }
        JsonNode data = root.path("data");
        if (data.isEmpty()) {
            return Collections.emptyList();
        }
        List<KlineBar> parsed = new ArrayList<>(data.size());
        long durationMs = timeframe.getDurationMs();
        for (int i = data.size() - 1; i >= 0; i--) {
            JsonNode row = data.get(i);
            if (!row.isArray() || row.size() < 6) {
                continue;
            }
            long openTs = Long.parseLong(row.get(0).asText("0"));
            BigDecimal open = new BigDecimal(row.get(1).asText("0"));
            BigDecimal high = new BigDecimal(row.get(2).asText("0"));
            BigDecimal low = new BigDecimal(row.get(3).asText("0"));
            BigDecimal close = new BigDecimal(row.get(4).asText("0"));
            // 优先使用计价币成交额 volCcyQuote (USDT)，缺失时回退张数 vol
            BigDecimal volume = BigDecimal.ZERO;
            if (row.size() > 7 && !row.get(7).asText("").isEmpty()) {
                volume = new BigDecimal(row.get(7).asText("0"));
            }
            if (volume.compareTo(BigDecimal.ZERO) <= 0) {
                volume = new BigDecimal(row.get(5).asText("0"));
            }
            boolean isClosed = row.size() <= 8 || "1".equals(row.get(8).asText("1"));

            parsed.add(KlineBar.builder()
                    .openTime(openTs)
                    .open(open)
                    .high(high)
                    .low(low)
                    .close(close)
                    .volume(volume)
                    .closeTime(openTs + durationMs - 1)
                    .closed(isClosed)
                    .build());
        }
        parsed.sort(Comparator.comparingLong(KlineBar::getOpenTime));
        return parsed;
    }

    public BigDecimal getFundingRate(String symbol) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return DEFAULT_FUNDING_RATE;
        }
        String sym = symbol.trim().toUpperCase();
        long now = System.currentTimeMillis();
        long lastSync = fundingRateLastSyncMap.getOrDefault(sym, 0L);
        BigDecimal cached = fundingRateMap.get(sym);
        if (cached != null && (now - lastSync) < FUNDING_RATE_TTL_MS) {
            return cached;
        }
        BigDecimal realRate = fetchFundingRateFromOkx(sym);
        fundingRateLastSyncMap.put(sym, now);
        if (realRate != null) {
            fundingRateMap.put(sym, realRate);
            return realRate;
        }
        return cached != null ? cached : DEFAULT_FUNDING_RATE;
    }

    private BigDecimal fetchFundingRateFromOkx(String symbol) {
        if (!acquireOkxPublicRestSlot()) {
            return null;
        }
        String instId = toOkxInstId(symbol);
        String url = "https://www.okx.com/api/v5/public/funding-rate?instId=" + instId;
        Request request = new Request.Builder().url(url).get().build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (response.code() == 429) {
                okxPublicCooldownUntilMs = System.currentTimeMillis() + OKX_429_COOLDOWN_MS;
                return null;
            }
            if (response.isSuccessful() && response.body() != null) {
                JsonNode root = objectMapper.readTree(response.body().string());
                if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                    String rateStr = root.path("data").get(0).path("fundingRate").asText("");
                    if (!rateStr.isEmpty()) {
                        return new BigDecimal(rateStr);
                    }
                }
            }
        } catch (Exception e) {
            log.trace("OKX 资金费率拉取忽略: symbol={}, err={}", symbol, e.getMessage());
        }
        return null;
    }

    private long resolveKlineRefreshTtlMs(KlineTimeframe tf) {
        return switch (tf) {
            case M1 -> 15_000L;
            case M5 -> 30_000L;
            case M15 -> 45_000L;
            case H1 -> 60_000L;
            case H4, D1 -> 120_000L;
        };
    }

    /**
     * 构建给大模型与多周期选币器使用的多周期上下文（按周期从大到小排列，方便自上而下研判）
     */
    public MultiTimeframeMarketContext getMultiTimeframeContext(String symbol, List<KlineTimeframe> timeframes) {
        String sym = (symbol != null && !symbol.trim().isEmpty()) ? symbol.trim().toUpperCase() : "BTCUSDT";
        List<KlineTimeframe> effectiveTfs = (timeframes != null && !timeframes.isEmpty())
                ? new ArrayList<>(timeframes)
                : new ArrayList<>(KlineTimeframe.defaultList());
        // 按周期从大到小排列（如 4h -> 1h -> 15m）
        effectiveTfs.sort((a, b) -> Integer.compare(b.getSortOrder(), a.getSortOrder()));

        MarketSnapshot baseSnapshot = getSnapshot(sym);
        BigDecimal currentPrice = baseSnapshot.getCurrentPrice() != null ? baseSnapshot.getCurrentPrice() : BigDecimal.ZERO;

        List<TimeframeSnapshot> tfSnapshots = new ArrayList<>(effectiveTfs.size());
        for (KlineTimeframe tf : effectiveTfs) {
            List<KlineBar> bars = getKlineHistory(sym, tf);
            boolean isReal = isRealKlineCached(sym, tf);
            tfSnapshots.add(buildTimeframeSnapshot(tf, bars, currentPrice, isReal));
        }

        return MultiTimeframeMarketContext.builder()
                .symbol(sym)
                .baseSnapshot(baseSnapshot)
                .timeframeSnapshots(tfSnapshots)
                .build();
    }

    public TimeframeSnapshot buildTimeframeSnapshot(KlineTimeframe tf, List<KlineBar> bars, BigDecimal currentPrice, boolean isReal) {
        if (bars == null || bars.isEmpty()) {
            return TimeframeSnapshot.builder()
                    .timeframe(tf.getCode())
                    .roleDescription(tf.getRoleDescription())
                    .realKline(isReal)
                    .totalBars(0)
                    .recentBars(Collections.emptyList())
                    .build();
        }

        BigDecimal ema20 = indicatorCalculator.calculateEma(bars, 20);
        BigDecimal ema50 = indicatorCalculator.calculateEma(bars, 50);
        BigDecimal ema200 = indicatorCalculator.calculateEma(bars, 200);
        BigDecimal rsi14 = indicatorCalculator.calculateRsi(bars, 14);
        BigDecimal atr = indicatorCalculator.calculateAtr(bars, 14);
        BigDecimal upper = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, true);
        BigDecimal lower = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, false);
        BigDecimal middle = upper.add(lower).divide(BigDecimal.valueOf(2), Math.max(upper.scale(), lower.scale()), RoundingMode.HALF_UP);
        TechnicalIndicatorCalculator.MacdResult macd = indicatorCalculator.calculateMacd(bars);

        BigDecimal refPrice = (currentPrice != null && currentPrice.compareTo(BigDecimal.ZERO) > 0)
                ? currentPrice
                : bars.get(bars.size() - 1).getClose();

        BigDecimal priceVsEma20Pct = (ema20 != null && ema20.compareTo(BigDecimal.ZERO) > 0 && refPrice != null)
                ? refPrice.subtract(ema20).divide(ema20, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal atrPct = (refPrice != null && refPrice.compareTo(BigDecimal.ZERO) > 0 && atr != null)
                ? atr.divide(refPrice, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        int recentCount = Math.min(bars.size(), tf.getPromptBarCount());
        List<KlineBar> recentBars = new ArrayList<>(bars.subList(bars.size() - recentCount, bars.size()));

        BigDecimal recentHigh = null;
        BigDecimal recentLow = null;
        for (KlineBar bar : recentBars) {
            if (bar.getHigh() != null && (recentHigh == null || bar.getHigh().compareTo(recentHigh) > 0)) {
                recentHigh = bar.getHigh();
            }
            if (bar.getLow() != null && (recentLow == null || bar.getLow().compareTo(recentLow) < 0)) {
                recentLow = bar.getLow();
            }
        }

        BigDecimal volumeRatio = calculateVolumeRatio(bars);

        return TimeframeSnapshot.builder()
                .timeframe(tf.getCode())
                .roleDescription(tf.getRoleDescription())
                .realKline(isReal)
                .totalBars(bars.size())
                .ema20(ema20)
                .ema50(ema50)
                .ema200(ema200)
                .priceVsEma20Pct(priceVsEma20Pct)
                .rsi14(rsi14)
                .macdDif(macd.getDif())
                .macdDea(macd.getDea())
                .macdHist(macd.getHistogram())
                .atr(atr)
                .atrPct(atrPct)
                .bollingerUpper(upper)
                .bollingerMiddle(middle)
                .bollingerLower(lower)
                .volumeRatio(volumeRatio)
                .recentHigh(recentHigh != null ? recentHigh : BigDecimal.ZERO)
                .recentLow(recentLow != null ? recentLow : BigDecimal.ZERO)
                .recentBars(recentBars)
                .build();
    }

    /**
     * 从 OKX ticker 节点统一换算 24h USDT 计价成交额，确保与 K 线成交额 (volCcyQuote) 量纲一致
     */
    public static BigDecimal parseOkxTickerQuoteVolume24h(JsonNode item, BigDecimal price) {
        if (item == null) {
            return null;
        }
        String volCcy24hStr = item.path("volCcy24h").asText("");
        if (!volCcy24hStr.isEmpty() && price != null && price.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal baseVol24h = new BigDecimal(volCcy24hStr);
            if (baseVol24h.compareTo(BigDecimal.ZERO) > 0) {
                return baseVol24h.multiply(price).setScale(2, RoundingMode.HALF_UP);
            }
        }
        String vol24hStr = item.path("vol24h").asText("");
        if (!vol24hStr.isEmpty()) {
            return new BigDecimal(vol24hStr);
        }
        return null;
    }

    private BigDecimal calculateVolumeRatio(List<KlineBar> bars) {
        if (bars == null || bars.size() < 3) {
            return BigDecimal.ONE;
        }
        KlineBar latest = bars.get(bars.size() - 1);
        // 若最新 K 线尚未收盘，统一使用最近一根已收盘 K 线计算量比，避免各周期因盘中进度不同导致口径跳变
        int targetIdx = !latest.isClosed() ? bars.size() - 2 : bars.size() - 1;
        BigDecimal targetVol = bars.get(targetIdx).getVolume();
        if (targetVol == null || targetVol.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        int start = Math.max(0, targetIdx - 20);
        BigDecimal sum = BigDecimal.ZERO;
        int cnt = 0;
        for (int i = start; i < targetIdx; i++) {
            BigDecimal vol = bars.get(i).getVolume();
            if (vol != null && vol.compareTo(BigDecimal.ZERO) > 0) {
                sum = sum.add(vol);
                cnt++;
            }
        }
        if (cnt == 0 || sum.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        BigDecimal avg = sum.divide(BigDecimal.valueOf(cnt), 6, RoundingMode.HALF_UP);
        return targetVol.divide(avg, 2, RoundingMode.HALF_UP);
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

    private List<KlineBar> getCached1mBarsWithoutForceRest(String sym, BigDecimal price) {
        Map<String, List<KlineBar>> tfMap = multiTfKlineHistory.get(sym);
        if (tfMap != null) {
            List<KlineBar> cached1m = tfMap.get(KlineTimeframe.M1.getCode());
            if (cached1m != null && !cached1m.isEmpty()) {
                return cached1m;
            }
        }
        List<KlineBar> legacy1m = klineHistory.get(sym);
        if (legacy1m != null && !legacy1m.isEmpty()) {
            return legacy1m;
        }
        initSymbol(sym, price);
        return klineHistory.getOrDefault(sym, Collections.emptyList());
    }

    public MarketSnapshot getSnapshot(String symbol) {
        String sym = (symbol != null && !symbol.trim().isEmpty()) ? symbol.trim().toUpperCase() : "BTCUSDT";
        BigDecimal price = getCurrentPrice(sym);
        BigDecimal mark = getMarkPrice(sym);
        List<KlineBar> bars = getCached1mBarsWithoutForceRest(sym, price);

        BigDecimal bid1 = bid1Map.get(sym);
        if (bid1 == null || bid1.compareTo(BigDecimal.ZERO) <= 0) {
            bid1 = price.multiply(new BigDecimal("0.9999")).setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal ask1 = ask1Map.get(sym);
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
        BigDecimal middle = upper.add(lower).divide(BigDecimal.valueOf(2), Math.max(upper.scale(), lower.scale()), RoundingMode.HALF_UP);

        TechnicalIndicatorCalculator.MacdResult macd = indicatorCalculator.calculateMacd(bars);
        BigDecimal macdDif = macd.getDif();
        BigDecimal macdDea = macd.getDea();
        BigDecimal macdHist = macd.getHistogram();

        BigDecimal change24h = change24hMap.get(sym);
        if (change24h == null && bars != null && bars.size() >= 2) {
            BigDecimal firstClose = bars.get(0).getClose();
            if (firstClose != null && firstClose.compareTo(BigDecimal.ZERO) > 0) {
                change24h = price.subtract(firstClose).divide(firstClose, 6, RoundingMode.HALF_UP);
            }
        }
        if (change24h == null) {
            change24h = BigDecimal.ZERO;
        }

        BigDecimal volume24h = volume24hMap.get(sym);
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
                .symbol(sym)
                .currentPrice(price)
                .markPrice(mark)
                .bid1Price(bid1)
                .ask1Price(ask1)
                .spreadPct(spreadPct)
                .change24hPct(change24h)
                .volume24h(volume24h)
                .fundingRate(getFundingRate(sym))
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
