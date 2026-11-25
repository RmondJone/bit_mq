package com.bitmq.market.client;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.service.MarketDataService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
public class MarketWebSocketClient {

    private final MarketDataService marketDataService;
    private final ObjectMapper objectMapper;
    private final TradingPositionMapper tradingPositionMapper;
    private final StrategyConfigMapper strategyConfigMapper;

    private static final String OKX_WS_URL = "wss://ws.okx.com:443/ws/v5/public";
    private static final String OKX_REST_URL = "https://www.okx.com";

    private final Set<String> supportedSymbols = new CopyOnWriteArraySet<>(List.of(
            "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "DOGEUSDT"
    ));

    private final OkHttpClient client = new OkHttpClient.Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build();

    private WebSocket webSocket;
    private final AtomicBoolean isConnected = new AtomicBoolean(false);
    private final AtomicBoolean isFirstSyncDone = new AtomicBoolean(false);

    @PostConstruct
    public void start() {
        // 1. 启动时扫描数据库，加载活动持仓币种与配置中的候选币种
        loadActiveSymbolsFromDb();
        // 2. 启动时首先通过公开 REST API 同步一次真实价格，确保内存第一时间对齐真实市场
        syncAllPricesViaRest(true);
        // 3. 建立实时 WebSocket 连接
        connect();
    }

    private void loadActiveSymbolsFromDb() {
        try {
            LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                    .eq(TradingPosition::getStatus, "OPEN");
            List<TradingPosition> positions = tradingPositionMapper.selectList(posWrapper);
            if (positions != null) {
                for (TradingPosition pos : positions) {
                    if (pos.getSymbol() != null && !pos.getSymbol().trim().isEmpty()) {
                        String sym = pos.getSymbol().trim().toUpperCase();
                        supportedSymbols.add(sym);
                        log.info("【市场行情对齐】发现活动持仓币种: {}，自动注册实时行情监听", sym);
                    }
                }
            }

            StrategyConfig config = strategyConfigMapper.selectById(1L);
            if (config != null) {
                if (config.getActiveSymbol() != null && !config.getActiveSymbol().trim().isEmpty()) {
                    supportedSymbols.add(config.getActiveSymbol().trim().toUpperCase());
                }
                if (config.getTargetSymbols() != null && !config.getTargetSymbols().trim().isEmpty()) {
                    for (String s : config.getTargetSymbols().split(",")) {
                        String trimmed = s.trim().toUpperCase();
                        if (!trimmed.isEmpty()) {
                            supportedSymbols.add(trimmed);
                        }
                    }
                }
            }
            log.info("【市场行情对齐】系统启动时已对齐所有监听币种列表: {}", supportedSymbols);
        } catch (Exception e) {
            log.warn("从数据库加载活跃币种失败: {}", e.getMessage());
        }
    }

    public void registerSymbols(Collection<String> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            return;
        }
        List<String> newSymbols = new ArrayList<>();
        for (String sym : symbols) {
            String trimmed = sym.trim();
            if (!trimmed.isEmpty() && supportedSymbols.add(trimmed)) {
                newSymbols.add(trimmed);
            }
        }
        if (!newSymbols.isEmpty()) {
            for (String sym : newSymbols) {
                fetchRestPrice(sym, true);
            }
            if (isConnected.get() && webSocket != null) {
                sendSubscribeForSymbols(webSocket, newSymbols);
            }
        }
    }

    private synchronized void connect() {
        if (isConnected.get()) {
            return;
        }
        try {
            Request request = new Request.Builder().url(OKX_WS_URL).build();
            webSocket = client.newWebSocket(request, new WebSocketListener() {
                @Override
                public void onOpen(WebSocket ws, Response response) {
                    isConnected.set(true);
                    log.info("OKX 公共行情 WebSocket 连接成功，开始订阅 Ticker 数据...");
                    sendSubscribeMessage(ws);
                }

                @Override
                public void onMessage(WebSocket ws, String text) {
                    try {
                        if ("pong".equalsIgnoreCase(text)) {
                            return;
                        }
                        JsonNode root = objectMapper.readTree(text);
                        String channel = root.path("arg").path("channel").asText("");
                        if (root.has("data") && root.path("data").isArray()) {
                            for (JsonNode item : root.path("data")) {
                                String instId = item.path("instId").asText();
                                if (instId.isEmpty()) {
                                    continue;
                                }
                                String symbol = fromOkxInstId(instId);
                                if ("mark-price".equalsIgnoreCase(channel)) {
                                    String markPxStr = item.path("markPx").asText("");
                                    if (!markPxStr.isEmpty()) {
                                        marketDataService.updateMarkPrice(symbol, new BigDecimal(markPxStr));
                                    }
                                    continue;
                                }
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

                                    marketDataService.updateTicker(symbol, price, change24h, volume24h, bid1, ask1);
                                }
                            }
                        }
                    } catch (Exception e) {
                        log.trace("OKX 行情消息解析忽略: {}", e.getMessage());
                    }
                }

                @Override
                public void onClosing(WebSocket ws, int code, String reason) {
                    isConnected.set(false);
                    log.warn("OKX WebSocket 正在关闭: code={}, reason={}", code, reason);
                }

                @Override
                public void onFailure(WebSocket ws, Throwable t, Response response) {
                    isConnected.set(false);
                    log.warn("OKX WebSocket 连接异常(将在定时调度中重试): {}", t.getMessage());
                }
            });
        } catch (Exception e) {
            log.warn("发起 OKX WebSocket 连接失败: {}", e.getMessage());
        }
    }

    private void sendSubscribeMessage(WebSocket ws) {
        sendSubscribeForSymbols(ws, new ArrayList<>(supportedSymbols));
    }

    private void sendSubscribeForSymbols(WebSocket ws, List<String> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("{\"op\":\"subscribe\",\"args\":[");
            for (int i = 0; i < symbols.size(); i++) {
                String instId = toOkxInstId(symbols.get(i));
                sb.append("{\"channel\":\"tickers\",\"instId\":\"").append(instId).append("\"},");
                sb.append("{\"channel\":\"mark-price\",\"instId\":\"").append(instId).append("\"}");
                if (i < symbols.size() - 1) {
                    sb.append(",");
                }
            }
            sb.append("]}");
            ws.send(sb.toString());
            log.info("已发送 OKX 行情订阅请求: {}", sb);
        } catch (Exception e) {
            log.error("发送 OKX 行情订阅失败", e);
        }
    }

    @Scheduled(fixedRate = 15000)
    public void maintainConnection() {
        if (!isConnected.get()) {
            log.info("检测到 OKX 行情连接断开，正在尝试重新连接...");
            connect();
            // 连接断开期间使用 REST 进行保底同步
            syncAllPricesViaRest(false);
        } else if (webSocket != null) {
            // OKX WebSocket 规范心跳：发送字符串 "ping"
            webSocket.send("ping");
        }
    }

    public void syncAllPricesViaRest(boolean isInitialSync) {
        for (String symbol : supportedSymbols) {
            fetchRestPrice(symbol, isInitialSync);
        }
    }

    private void fetchRestPrice(String symbol, boolean isInitialSync) {
        String instId = toOkxInstId(symbol);
        String url = OKX_REST_URL + "/api/v5/market/ticker?instId=" + instId;
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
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

                            if (isInitialSync) {
                                marketDataService.resetSymbolWithRealTicker(symbol, price, change24h, volume24h, bid1, ask1);
                            } else {
                                marketDataService.updateTicker(symbol, price, change24h, volume24h, bid1, ask1);
                            }
                            log.info("OKX REST 同步最新行情成功: symbol={}, price={}, change24h={}, volume24h={}", symbol, price, change24h, volume24h);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX REST 获取价格失败: symbol={}, err={}", symbol, e.getMessage());
        }

        String markUrl = OKX_REST_URL + "/api/v5/public/mark-price?instType=SWAP&instId=" + instId;
        Request markRequest = new Request.Builder().url(markUrl).build();
        try (Response markResponse = client.newCall(markRequest).execute()) {
            if (markResponse.isSuccessful() && markResponse.body() != null) {
                JsonNode root = objectMapper.readTree(markResponse.body().string());
                if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                    String markPxStr = root.path("data").get(0).path("markPx").asText("");
                    if (!markPxStr.isEmpty()) {
                        marketDataService.updateMarkPrice(symbol, new BigDecimal(markPxStr));
                    }
                }
            }
        } catch (Exception e) {
            log.trace("OKX REST 获取标记价格忽略: symbol={}, err={}", symbol, e.getMessage());
        }
    }

    private String toOkxInstId(String symbol) {
        if (symbol != null && symbol.endsWith("USDT")) {
            return symbol.substring(0, symbol.length() - 4) + "-USDT-SWAP";
        }
        return symbol;
    }

    private String fromOkxInstId(String instId) {
        if (instId != null && instId.endsWith("-USDT-SWAP")) {
            return instId.substring(0, instId.indexOf("-USDT-SWAP")) + "USDT";
        }
        return instId;
    }

    @PreDestroy
    public void stop() {
        if (webSocket != null) {
            webSocket.close(1000, "App shutdown");
        }
    }
}
