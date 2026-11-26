package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.engine.LocalQuantBrainEngine;
import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.market.model.MarketSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

class MinimaxLlmClientTest {

    private HttpServer server;
    private DynamicConfigService configService;
    private MinimaxLlmClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        configService = Mockito.mock(DynamicConfigService.class);
        client = new MinimaxLlmClient(configService, new ObjectMapper(), new LocalQuantBrainEngine());
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldIncludeLowEffortAndFallbackIfRejectedWithHttp400() throws Exception {
        List<String> capturedBodies = new ArrayList<>();
        AtomicInteger callCount = new AtomicInteger(0);

        server.createContext("/anthropic/v1/messages", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBodies.add(reqBody);

            int idx = callCount.incrementAndGet();
            String respJson;
            int status;
            if (idx == 1) {
                status = 400;
                respJson = "{\"error\":{\"message\":\"unsupported field output_config\"}}";
            } else {
                status = 200;
                respJson = """
                        {
                          "id": "msg_ok",
                          "type": "message",
                          "content": [
                            {"type": "text", "text": "{\\"decision\\":\\"BUY_LONG\\",\\"targetSymbol\\":\\"SOLUSDT\\",\\"confidence\\":78,\\"suggestedLeverage\\":3,\\"marketRegime\\":\\"TRENDING_UP\\",\\"reasoning\\":\\"ok\\",\\"riskWarning\\":\\"rw\\"}"}
                          ],
                          "stop_reason": "end_turn"
                        }
                        """;
            }
            byte[] bytes = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/anthropic";
        when(configService.getConfig("MINIMAX_API_KEY", "")).thenReturn("test-key");
        when(configService.getConfig("MINIMAX_BASE_URL", "https://api.minimax.cn/anthropic")).thenReturn(baseUrl);
        when(configService.getConfig("MINIMAX_MODEL_NAME", "MiniMax-M3")).thenReturn("MiniMax-M3.1-Flash");

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("SOLUSDT")
                .currentPrice(new BigDecimal("70.96"))
                .build();

        LlmDecisionDto result = client.generateDecision("sys", "usr", snapshot, "SOLUSDT");

        assertEquals(2, capturedBodies.size());
        assertTrue(capturedBodies.get(0).contains("\"output_config\""));
        assertTrue(capturedBodies.get(0).contains("\"effort\": \"low\""));
        assertFalse(capturedBodies.get(1).contains("\"output_config\""));
        assertEquals("BUY_LONG", result.getDecision());
        assertEquals(78, result.getConfidence());
    }
}
