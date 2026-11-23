package com.bitmq.market.client;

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
        // 1. 启动时首先通过公开 REST API 同步一次真实价格，确保内存第一时间对齐真实市场
        syncAllPricesViaRest(true);
        // 2. 建立实时 WebSocket 连接
        connect();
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
                        if (root.has("data") && root.path("data").isArray()) {
                            for (JsonNode item : root.path("data")) {
                                String instId = item.path("instId").asText();
                                String lastPrice = item.path("last").asText();
                                if (!instId.isEmpty() && !lastPrice.isEmpty()) {
                                    String symbol = fromOkxInstId(instId);
                                    BigDecimal price = new BigDecimal(lastPrice);
                                    marketDataService.updatePrice(symbol, price);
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
                sb.append("{\"channel\":\"tickers\",\"instId\":\"").append(instId).append("\"}");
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
                            if (isInitialSync) {
                                marketDataService.resetSymbolWithRealPrice(symbol, price);
                            } else {
                                marketDataService.updatePrice(symbol, price);
                            }
                            log.info("OKX REST 同步最新价格成功: symbol={}, price={}", symbol, price);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX REST 获取价格失败: symbol={}, err={}", symbol, e.getMessage());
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
