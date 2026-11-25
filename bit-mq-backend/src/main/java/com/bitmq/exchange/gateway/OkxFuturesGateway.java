package com.bitmq.exchange.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service("okxFuturesGateway")
@RequiredArgsConstructor
public class OkxFuturesGateway implements ExchangeGateway {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ObjectMapper objectMapper;

    private static final String REST_BASE_URL = "https://www.okx.com";

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    @Override
    public String getExchangeType() {
        return "OKX";
    }

    @Override
    public BigDecimal getAccountBalanceUsdt() {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return BigDecimal.ZERO;
        }
        try {
            String path = "/api/v5/account/balance?ccy=USDT";
            String timestamp = Instant.now().toString();
            String sign = sign(timestamp, "GET", path, "", aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(REST_BASE_URL + path)
                    .addHeader("OK-ACCESS-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("OK-ACCESS-SIGN", sign)
                    .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                    .addHeader("OK-ACCESS-PASSPHRASE", aesCryptoUtil.decrypt(acc.getPassphrase()))
                    .addHeader("x-simulated-trading", Integer.valueOf(1).equals(acc.getIsTestnet()) ? "1" : "0")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        JsonNode details = node.path("data").get(0).path("details");
                        if (details.isArray() && details.size() > 0) {
                            return new BigDecimal(details.get(0).path("eq").asText("0"));
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX 获取资产余额失败: {}", e.getMessage());
        }
        return BigDecimal.ZERO;
    }

    @Override
    public BigDecimal getAvailableBalanceUsdt() {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return BigDecimal.ZERO;
        }
        try {
            String path = "/api/v5/account/balance?ccy=USDT";
            String timestamp = Instant.now().toString();
            String sign = sign(timestamp, "GET", path, "", aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(REST_BASE_URL + path)
                    .addHeader("OK-ACCESS-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("OK-ACCESS-SIGN", sign)
                    .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                    .addHeader("OK-ACCESS-PASSPHRASE", aesCryptoUtil.decrypt(acc.getPassphrase()))
                    .addHeader("x-simulated-trading", Integer.valueOf(1).equals(acc.getIsTestnet()) ? "1" : "0")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        JsonNode details = node.path("data").get(0).path("details");
                        if (details.isArray() && details.size() > 0) {
                            String avail = details.get(0).path("availBal").asText("");
                            if (avail.isEmpty()) {
                                avail = details.get(0).path("availEq").asText("0");
                            }
                            return new BigDecimal(avail);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX 获取可用余额失败: {}", e.getMessage());
        }
        return BigDecimal.ZERO;
    }

    @Override
    public ExchangePositionInfo getPosition(String symbol) {
        List<ExchangePositionInfo> list = getAllPositions();
        String okxInstId = toOkxInstId(symbol);
        for (ExchangePositionInfo pos : list) {
            if (okxInstId.equalsIgnoreCase(pos.getSymbol()) || symbol.equalsIgnoreCase(pos.getSymbol())) {
                return pos;
            }
        }
        return null;
    }

    @Override
    public List<ExchangePositionInfo> getAllPositions() {
        List<ExchangePositionInfo> result = new ArrayList<>();
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return result;
        }
        try {
            String path = "/api/v5/account/positions?instType=SWAP";
            String timestamp = Instant.now().toString();
            String sign = sign(timestamp, "GET", path, "", aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(REST_BASE_URL + path)
                    .addHeader("OK-ACCESS-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("OK-ACCESS-SIGN", sign)
                    .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                    .addHeader("OK-ACCESS-PASSPHRASE", aesCryptoUtil.decrypt(acc.getPassphrase()))
                    .addHeader("x-simulated-trading", Integer.valueOf(1).equals(acc.getIsTestnet()) ? "1" : "0")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        JsonNode data = node.path("data");
                        for (JsonNode item : data) {
                            BigDecimal posAmt = new BigDecimal(item.path("pos").asText("0"));
                            if (posAmt.compareTo(BigDecimal.ZERO) != 0) {
                                String side = "long".equalsIgnoreCase(item.path("posSide").asText()) ? "LONG" : "SHORT";
                                result.add(ExchangePositionInfo.builder()
                                        .exchangeType("OKX")
                                        .symbol(item.path("instId").asText())
                                        .side(side)
                                        .entryPrice(new BigDecimal(item.path("avgPx").asText("0")))
                                        .markPrice(new BigDecimal(item.path("markPx").asText("0")))
                                        .quantity(posAmt)
                                        .marginAmount(new BigDecimal(item.path("margin").asText("0")))
                                        .leverage(item.path("lever").asInt(5))
                                        .liquidationPrice(new BigDecimal(item.path("liqPx").asText("0")))
                                        .unrealizedPnl(new BigDecimal(item.path("upl").asText("0")))
                                        .unrealizedPnlPct(BigDecimal.ZERO)
                                        .build());
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("OKX 获取持仓异常: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("OKX 账户凭证未配置").build();
        }
        try {
            String path = "/api/v5/trade/order";
            String timestamp = Instant.now().toString();

            String instId = toOkxInstId(param.getSymbol());
            String side = param.getSide().toLowerCase();
            String posSide = "net"; // 统一买卖模式

            String jsonBody = String.format(
                    "{\"instId\":\"%s\",\"tdMode\":\"isolated\",\"side\":\"%s\",\"ordType\":\"market\",\"sz\":\"%s\"}",
                    instId, side, param.getQuantity().toPlainString()
            );

            String sign = sign(timestamp, "POST", path, jsonBody, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create(jsonBody, MediaType.parse("application/json; charset=utf-8"));
            Request request = new Request.Builder()
                    .url(REST_BASE_URL + path)
                    .addHeader("OK-ACCESS-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("OK-ACCESS-SIGN", sign)
                    .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                    .addHeader("OK-ACCESS-PASSPHRASE", aesCryptoUtil.decrypt(acc.getPassphrase()))
                    .addHeader("x-simulated-trading", Integer.valueOf(1).equals(acc.getIsTestnet()) ? "1" : "0")
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        JsonNode dataItem = node.path("data").get(0);
                        return ExchangeOrderResult.builder()
                                .orderId(dataItem.path("ordId").asText())
                                .clientOrderId(dataItem.path("clOrdId").asText())
                                .symbol(param.getSymbol())
                                .status("FILLED")
                                .success(true)
                                .build();
                    } else {
                        return ExchangeOrderResult.builder().success(false).errorMessage(node.path("msg").asText()).build();
                    }
                }
            }
        } catch (Exception e) {
            log.error("OKX 下单异常: {}", e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
        return ExchangeOrderResult.builder().success(false).errorMessage("下单未成功").build();
    }

    @Override
    public boolean cancelOrder(String symbol, String orderId) {
        return true;
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        return true;
    }

    @Override
    public boolean setMarginMode(String symbol, String marginMode) {
        return true;
    }

    @Override
    public BigDecimal getLatestPrice(String symbol) {
        try {
            String instId = toOkxInstId(symbol);
            Request request = new Request.Builder()
                    .url(REST_BASE_URL + "/api/v5/market/ticker?instId=" + instId)
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        return new BigDecimal(node.path("data").get(0).path("last").asText("0"));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private String toOkxInstId(String symbol) {
        // e.g. BTCUSDT -> BTC-USDT-SWAP
        if (symbol.endsWith("USDT")) {
            String base = symbol.substring(0, symbol.length() - 4);
            return base + "-USDT-SWAP";
        }
        return symbol;
    }

    private ExchangeAccount getAccount() {
        return exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, "OKX")
        );
    }

    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }

    private String sign(String timestamp, String method, String requestPath, String body, String secret) {
        try {
            String preHash = timestamp + method.toUpperCase() + requestPath + (body != null ? body : "");
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(preHash.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new RuntimeException("OKX 签名异常", e);
        }
    }
}
