package com.bitmq.exchange.gateway;

import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

public class OkxFuturesGatewayTest {

    private ExchangeAccountMapper exchangeAccountMapper;
    private AesCryptoUtil aesCryptoUtil;
    private OkxFuturesGateway gateway;
    private HttpServer server;

    @BeforeEach
    public void setup() throws IOException {
        exchangeAccountMapper = Mockito.mock(ExchangeAccountMapper.class);
        aesCryptoUtil = Mockito.mock(AesCryptoUtil.class);
        when(aesCryptoUtil.decrypt(any())).thenAnswer(invocation -> invocation.getArgument(0));

        gateway = new OkxFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        gateway.restBaseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private ExchangeAccount createTestnetAccount() {
        ExchangeAccount acc = new ExchangeAccount();
        acc.setExchangeType("OKX");
        acc.setApiKey("test-api-key");
        acc.setSecretKey("test-secret-key");
        acc.setPassphrase("test-passphrase");
        acc.setIsTestnet(1);
        acc.setBalanceUsdt(new BigDecimal("50000.0000"));
        acc.setAvailableBalanceUsdt(new BigDecimal("48000.0000"));
        return acc;
    }

    @Test
    @DisplayName("OKX 模拟盘余额查询：验证毫秒级时间戳、模拟盘请求头及 2s 缓存复用")
    public void testGetBalanceUsesMillisTimestampAndCachesResponse() {
        ExchangeAccount acc = createTestnetAccount();
        when(exchangeAccountMapper.selectOne(any())).thenReturn(acc);

        AtomicInteger requestCount = new AtomicInteger(0);
        AtomicReference<String> timestampHeader = new AtomicReference<>();
        AtomicReference<String> simulatedHeader = new AtomicReference<>();

        String okxJson = """
                {
                  "code": "0",
                  "msg": "",
                  "data": [{
                    "totalEq": "73869.4124",
                    "details": [{
                      "ccy": "USDT",
                      "eq": "73869.4124",
                      "availBal": "73869.4124",
                      "availEq": "73869.4124"
                    }]
                  }]
                }
                """;

        server.createContext("/api/v5/account/balance", (HttpExchange exchange) -> {
            requestCount.incrementAndGet();
            timestampHeader.set(exchange.getRequestHeaders().getFirst("OK-ACCESS-TIMESTAMP"));
            simulatedHeader.set(exchange.getRequestHeaders().getFirst("x-simulated-trading"));
            byte[] bytes = okxJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        BigDecimal total = gateway.getAccountBalanceUsdt();
        BigDecimal available = gateway.getAvailableBalanceUsdt();

        Assertions.assertEquals(new BigDecimal("73869.4124"), total);
        Assertions.assertEquals(new BigDecimal("73869.4124"), available);
        Assertions.assertEquals("1", simulatedHeader.get());
        Assertions.assertNotNull(timestampHeader.get());
        // 验证时间戳为 ISO-8601 毫秒精度（最多 3 位小数），不包含微秒/纳秒
        Assertions.assertTrue(
                timestampHeader.get().matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,3})?Z$"),
                "Unexpected OK-ACCESS-TIMESTAMP format: " + timestampHeader.get()
        );
        // 验证同一 2s 窗口内总权益与可用余额合并复用同一请求
        Assertions.assertEquals(1, requestCount.get());
    }

    @Test
    @DisplayName("OKX 接口异常时降级回退数据库缓存余额，而非返回 0")
    public void testFallbackToDbBalanceOnHttpFailure() {
        ExchangeAccount acc = createTestnetAccount();
        when(exchangeAccountMapper.selectOne(any())).thenReturn(acc);

        server.createContext("/api/v5/account/balance", (HttpExchange exchange) -> {
            byte[] bytes = "{\"code\":\"50112\",\"msg\":\"Invalid OK-ACCESS-TIMESTAMP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        BigDecimal total = gateway.getAccountBalanceUsdt();
        BigDecimal available = gateway.getAvailableBalanceUsdt();

        Assertions.assertEquals(new BigDecimal("50000.0000"), total);
        Assertions.assertEquals(new BigDecimal("48000.0000"), available);
    }
}
