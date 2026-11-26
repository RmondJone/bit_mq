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

class GlmLlmClientTest {

    private HttpServer server;
    private DynamicConfigService configService;
    private GlmLlmClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        configService = Mockito.mock(DynamicConfigService.class);
        client = new GlmLlmClient(configService, new ObjectMapper(), new LocalQuantBrainEngine());
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldUseLowEffortForGlm5AnthropicAndFallbackOnHttp400() throws Exception {
        List<String> capturedBodies = new ArrayList<>();
        AtomicInteger callCount = new AtomicInteger(0);

        server.createContext("/api/anthropic/v1/messages", exchange -> {
            capturedBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int idx = callCount.incrementAndGet();
            int status = idx == 1 ? 400 : 200;
            String respJson = idx == 1
                    ? "{\"error\":{\"message\":\"unsupported output_config\"}}"
                    : """
                      {
                        "id": "msg_glm",
                        "type": "message",
                        "content": [
                          {"type": "text", "text": "{\\"decision\\":\\"BUY_LONG\\",\\"targetSymbol\\":\\"BTCUSDT\\",\\"confidence\\":79,\\"suggestedLeverage\\":3,\\"marketRegime\\":\\"TRENDING_UP\\",\\"reasoning\\":\\"ok\\",\\"riskWarning\\":\\"rw\\"}"}
                        ],
                        "stop_reason": "end_turn"
                      }
                      """;
            byte[] bytes = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/anthropic";
        when(configService.getConfig("GLM_API_KEY", "")).thenReturn("glm-key");
        when(configService.getConfig("GLM_BASE_URL", "https://open.bigmodel.cn/api/anthropic")).thenReturn(baseUrl);
        when(configService.getConfig("GLM_MODEL_NAME", "glm-5.3")).thenReturn("glm-5.3");

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("60600"))
                .build();

        LlmDecisionDto result = client.generateDecision("sys", "usr", snapshot, "BTCUSDT");

        assertEquals(2, capturedBodies.size());
        assertTrue(capturedBodies.get(0).contains("\"output_config\""));
        assertTrue(capturedBodies.get(0).contains("\"effort\": \"low\""));
        assertFalse(capturedBodies.get(1).contains("\"output_config\""));
        assertEquals("BUY_LONG", result.getDecision());
        assertEquals(79, result.getConfidence());
    }

    @Test
    void shouldUseReasoningEffortForGlm5AndDisableThinkingForGlm47OpenAi() throws Exception {
        List<String> capturedBodies = new ArrayList<>();
        server.createContext("/api/paas/v4/chat/completions", exchange -> {
            capturedBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String respJson = """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "{\\"decision\\":\\"SELL_SHORT\\",\\"targetSymbol\\":\\"ETHUSDT\\",\\"confidence\\":77,\\"suggestedLeverage\\":3,\\"marketRegime\\":\\"TRENDING_DOWN\\",\\"reasoning\\":\\"ok\\",\\"riskWarning\\":\\"rw\\"}"
                          }
                        }
                      ]
                    }
                    """;
            byte[] bytes = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/paas/v4";
        when(configService.getConfig("GLM_API_KEY", "")).thenReturn("glm-key");
        when(configService.getConfig("GLM_BASE_URL", "https://open.bigmodel.cn/api/anthropic")).thenReturn(baseUrl);

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("ETHUSDT")
                .currentPrice(new BigDecimal("1700"))
                .build();

        when(configService.getConfig("GLM_MODEL_NAME", "glm-5.3")).thenReturn("glm-5.3-flash");
        client.generateDecision("sys", "usr", snapshot, "ETHUSDT");

        when(configService.getConfig("GLM_MODEL_NAME", "glm-5.3")).thenReturn("glm-4.7");
        client.generateDecision("sys", "usr", snapshot, "ETHUSDT");

        assertEquals(2, capturedBodies.size());
        assertTrue(capturedBodies.get(0).contains("\"reasoning_effort\": \"low\""));
        assertFalse(capturedBodies.get(0).contains("\"disabled\""));
        assertTrue(capturedBodies.get(1).contains("\"thinking\": {\"type\": \"disabled\"}"));
    }
}
