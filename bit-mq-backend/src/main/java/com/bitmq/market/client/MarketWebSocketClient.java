package com.bitmq.market.client;

import com.bitmq.market.service.MarketDataService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
public class MarketWebSocketClient {

    private final MarketDataService marketDataService;
    private final ObjectMapper objectMapper;

    private static final String BINANCE_WS_URL = "wss://fstream.binance.com/ws/btcusdt@markPrice@1s/ethusdt@markPrice@1s/solusdt@markPrice@1s";

    private final OkHttpClient client = new OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build();

    private WebSocket webSocket;
    private final AtomicBoolean isConnected = new AtomicBoolean(false);

    @PostConstruct
    public void start() {
        connect();
    }

    private synchronized void connect() {
        if (isConnected.get()) {
            return;
        }
        try {
            Request request = new Request.Builder().url(BINANCE_WS_URL).build();
            webSocket = client.newWebSocket(request, new WebSocketListener() {
                @Override
                public void onOpen(WebSocket ws, Response response) {
                    isConnected.set(true);
                    log.info("币安期货 WebSocket 行情订阅连接成功!");
                }

                @Override
                public void onMessage(WebSocket ws, String text) {
                    try {
                        JsonNode node = objectMapper.readTree(text);
                        String symbol = node.path("s").asText();
                        String priceStr = node.path("p").asText();
                        if (symbol != null && !symbol.isEmpty() && priceStr != null && !priceStr.isEmpty()) {
                            marketDataService.updatePrice(symbol, new BigDecimal(priceStr));
                        }
                    } catch (Exception e) {
                        log.trace("行情消息解析忽略: {}", e.getMessage());
                    }
                }

                @Override
                public void onClosing(WebSocket ws, int code, String reason) {
                    isConnected.set(false);
                    log.warn("币安 WebSocket 正在关闭: code={}, reason={}", code, reason);
                }

                @Override
                public void onFailure(WebSocket ws, Throwable t, Response response) {
                    isConnected.set(false);
                    log.warn("币安 WebSocket 连接异常(将在心跳调度中重试): {}", t.getMessage());
                }
            });
        } catch (Exception e) {
            log.warn("发起 WebSocket 连接失败: {}", e.getMessage());
        }
    }

    @Scheduled(fixedRate = 10000)
    public void checkConnection() {
        if (!isConnected.get()) {
            log.info("检测到行情连接断开，正在尝试重新连接...");
            connect();
        }
    }

    @PreDestroy
    public void stop() {
        if (webSocket != null) {
            webSocket.close(1000, "App shutdown");
        }
    }
}
