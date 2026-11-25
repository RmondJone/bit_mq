package com.bitmq.exchange.gateway;

import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;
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
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

public class LiveExchangeGatewaysTest {

    private ExchangeAccountMapper exchangeAccountMapper;
    private AesCryptoUtil aesCryptoUtil;
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    public void setup() throws IOException {
        exchangeAccountMapper = Mockito.mock(ExchangeAccountMapper.class);
        aesCryptoUtil = Mockito.mock(AesCryptoUtil.class);
        when(aesCryptoUtil.decrypt(any())).thenAnswer(invocation -> invocation.getArgument(0));

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Binance: recvWindow=10000、-4046 保证金模式已设置兼容、空字段安全解析")
    public void testBinanceGatewayFixes() {
        ExchangeAccount acc = new ExchangeAccount();
        acc.setExchangeType("BINANCE");
        acc.setApiKey("bn-key");
        acc.setSecretKey("bn-secret");
        acc.setIsTestnet(1);
        when(exchangeAccountMapper.selectOne(any())).thenReturn(acc);

        BinanceFuturesGateway gateway = new BinanceFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        gateway.testnetUrl = baseUrl;

        AtomicReference<String> posQuery = new AtomicReference<>();
        server.createContext("/fapi/v2/positionRisk", (HttpExchange ex) -> {
            posQuery.set(ex.getRequestURI().getQuery());
            String json = """
                    [{"symbol":"BTCUSDT","positionAmt":"0.05","entryPrice":"60000","markPrice":"60500","isolatedMargin":"600","leverage":"5","liquidationPrice":"","unRealizedProfit":"25"}]
                    """;
            reply(ex, 200, json);
        });

        server.createContext("/fapi/v1/marginType", (HttpExchange ex) ->
                reply(ex, 400, "{\"code\":-4046,\"msg\":\"No need to change margin type.\"}")
        );

        List<ExchangePositionInfo> positions = gateway.getAllPositions();
        Assertions.assertEquals(1, positions.size());
        Assertions.assertEquals("LONG", positions.get(0).getSide());
        Assertions.assertEquals(BigDecimal.ZERO, positions.get(0).getLiquidationPrice());
        Assertions.assertTrue(posQuery.get().contains("recvWindow=10000"));
        Assertions.assertTrue(gateway.setMarginMode("BTCUSDT", "ISOLATED"));
    }

    @Test
    @DisplayName("Bybit: liqPrice 空字符串安全解析、杠杆 110043 兼容及平仓 reduceOnly 下单")
    public void testBybitGatewayFixes() {
        ExchangeAccount acc = new ExchangeAccount();
        acc.setExchangeType("BYBIT");
        acc.setApiKey("by-key");
        acc.setSecretKey("by-secret");
        acc.setIsTestnet(1);
        when(exchangeAccountMapper.selectOne(any())).thenReturn(acc);

        BybitFuturesGateway gateway = new BybitFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        gateway.testnetUrl = baseUrl;

        server.createContext("/v5/position/list", (HttpExchange ex) -> {
            String json = """
                    {"retCode":0,"result":{"list":[{"symbol":"ETHUSDT","side":"Buy","size":"0.5","avgPrice":"2000","markPrice":"2050","positionIM":"200","leverage":"5","liqPrice":"","unrealisedPnl":"25"}]}}
                    """;
            reply(ex, 200, json);
        });
        server.createContext("/v5/position/set-leverage", (HttpExchange ex) ->
                reply(ex, 200, "{\"retCode\":110043,\"retMsg\":\"leverage not modified\"}")
        );

        AtomicReference<String> orderBody = new AtomicReference<>();
        server.createContext("/v5/order/create", (HttpExchange ex) -> {
            orderBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 200, "{\"retCode\":0,\"result\":{\"orderId\":\"by-ord-1\",\"orderLinkId\":\"c1\"}}");
        });

        List<ExchangePositionInfo> positions = gateway.getAllPositions();
        Assertions.assertEquals(1, positions.size());
        Assertions.assertEquals(BigDecimal.ZERO, positions.get(0).getLiquidationPrice());
        Assertions.assertTrue(gateway.setLeverage("ETHUSDT", 5));

        ExchangeOrderResult res = gateway.placeOrder(ExchangeOrderParam.builder()
                .symbol("ETHUSDT")
                .side("SELL")
                .action("CLOSE")
                .orderType("MARKET")
                .quantity(new BigDecimal("0.5"))
                .clientOrderId("c1")
                .build());
        Assertions.assertTrue(res.isSuccess());
        Assertions.assertTrue(orderBody.get().contains("\"reduceOnly\":true"));
    }

    @Test
    @DisplayName("OKX: net 单向持仓方向识别、合约面值换算、杠杆设置与平仓 reduceOnly")
    public void testOkxNetModePositionsAndContractConversion() {
        ExchangeAccount acc = new ExchangeAccount();
        acc.setExchangeType("OKX");
        acc.setApiKey("okx-key");
        acc.setSecretKey("okx-secret");
        acc.setPassphrase("okx-pass");
        acc.setIsTestnet(1);
        when(exchangeAccountMapper.selectOne(any())).thenReturn(acc);

        OkxFuturesGateway gateway = new OkxFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        gateway.restBaseUrl = baseUrl;

        server.createContext("/api/v5/account/config", (HttpExchange ex) ->
                reply(ex, 200, "{\"code\":\"0\",\"data\":[{\"posMode\":\"net_mode\"}]}")
        );
        server.createContext("/api/v5/public/instruments", (HttpExchange ex) ->
                reply(ex, 200, "{\"code\":\"0\",\"data\":[{\"instId\":\"BTC-USDT-SWAP\",\"ctVal\":\"0.01\",\"lotSz\":\"0.01\",\"minSz\":\"0.01\"}]}")
        );
        server.createContext("/api/v5/account/positions", (HttpExchange ex) -> {
            String json = """
                    {"code":"0","data":[{"instId":"BTC-USDT-SWAP","posSide":"net","pos":"5","avgPx":"60000","markPx":"60100","margin":"60","lever":"5","liqPx":"","upl":"5"}]}
                    """;
            reply(ex, 200, json);
        });
        server.createContext("/api/v5/account/set-leverage", (HttpExchange ex) ->
                reply(ex, 200, "{\"code\":\"0\",\"data\":[{\"lever\":\"5\"}]}")
        );

        AtomicReference<String> okxOrderBody = new AtomicReference<>();
        server.createContext("/api/v5/trade/order", (HttpExchange ex) -> {
            okxOrderBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 200, "{\"code\":\"0\",\"data\":[{\"ordId\":\"okx-1\",\"clOrdId\":\"c1\",\"sCode\":\"0\",\"sMsg\":\"\"}]}");
        });

        List<ExchangePositionInfo> positions = gateway.getAllPositions();
        Assertions.assertEquals(1, positions.size());
        Assertions.assertEquals("LONG", positions.get(0).getSide());
        // 5 张 * 0.01 ctVal = 0.05 BTC
        Assertions.assertEquals(0, new BigDecimal("0.05").compareTo(positions.get(0).getQuantity()));
        Assertions.assertEquals(BigDecimal.ZERO, positions.get(0).getLiquidationPrice());

        Assertions.assertTrue(gateway.setMarginMode("BTCUSDT", "ISOLATED"));
        Assertions.assertTrue(gateway.setLeverage("BTCUSDT", 5));

        ExchangeOrderResult orderRes = gateway.placeOrder(ExchangeOrderParam.builder()
                .symbol("BTCUSDT")
                .side("SELL")
                .action("CLOSE")
                .orderType("MARKET")
                .quantity(new BigDecimal("0.05"))
                .clientOrderId("CLOSE_1")
                .build());
        Assertions.assertTrue(orderRes.isSuccess());
        // 0.05 BTC / 0.01 ctVal = 5 张
        Assertions.assertTrue(okxOrderBody.get().contains("\"sz\":\"5\""));
        Assertions.assertTrue(okxOrderBody.get().contains("\"reduceOnly\":true"));
    }

    @Test
    @DisplayName("Binance & Bybit: fetchAllPositionsSafely 在接口失败时返回 empty，正常空持仓返回 empty list")
    public void testBinanceAndBybitSafePositionFetch() {
        ExchangeAccount bnAcc = new ExchangeAccount();
        bnAcc.setExchangeType("BINANCE");
        bnAcc.setApiKey("bn-key");
        bnAcc.setSecretKey("bn-secret");
        bnAcc.setIsTestnet(1);

        ExchangeAccount byAcc = new ExchangeAccount();
        byAcc.setExchangeType("BYBIT");
        byAcc.setApiKey("by-key");
        byAcc.setSecretKey("by-secret");
        byAcc.setIsTestnet(1);

        BinanceFuturesGateway binance = new BinanceFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        binance.testnetUrl = baseUrl;
        BybitFuturesGateway bybit = new BybitFuturesGateway(exchangeAccountMapper, aesCryptoUtil, new ObjectMapper());
        bybit.testnetUrl = baseUrl;

        AtomicInteger bnCode = new AtomicInteger(429);
        AtomicReference<String> bnBody = new AtomicReference<>("{\"code\":-1003,\"msg\":\"Too many requests\"}");
        server.createContext("/fapi/v2/positionRisk", (HttpExchange ex) ->
                reply(ex, bnCode.get(), bnBody.get())
        );

        AtomicReference<String> byBody = new AtomicReference<>("{\"retCode\":10006,\"retMsg\":\"Too many visits\"}");
        server.createContext("/v5/position/list", (HttpExchange ex) ->
                reply(ex, 200, byBody.get())
        );

        when(exchangeAccountMapper.selectOne(any())).thenReturn(bnAcc);
        Assertions.assertTrue(binance.fetchAllPositionsSafely().isEmpty());

        bnCode.set(200);
        bnBody.set("[]");
        Optional<List<ExchangePositionInfo>> bnEmptyOk = binance.fetchAllPositionsSafely();
        Assertions.assertTrue(bnEmptyOk.isPresent());
        Assertions.assertTrue(bnEmptyOk.get().isEmpty());

        when(exchangeAccountMapper.selectOne(any())).thenReturn(byAcc);
        Assertions.assertTrue(bybit.fetchAllPositionsSafely().isEmpty());

        byBody.set("{\"retCode\":0,\"result\":{\"list\":[]}}");
        Optional<List<ExchangePositionInfo>> byEmptyOk = bybit.fetchAllPositionsSafely();
        Assertions.assertTrue(byEmptyOk.isPresent());
        Assertions.assertTrue(byEmptyOk.get().isEmpty());
    }

    private void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
