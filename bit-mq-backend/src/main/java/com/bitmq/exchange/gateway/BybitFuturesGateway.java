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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service("bybitFuturesGateway")
@RequiredArgsConstructor
public class BybitFuturesGateway implements ExchangeGateway {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ObjectMapper objectMapper;

    private static final String MAINNET_URL = "https://api.bybit.com";
    private static final String TESTNET_URL = "https://api-testnet.bybit.com";

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    @Override
    public String getExchangeType() {
        return "BYBIT";
    }

    @Override
    public BigDecimal getAccountBalanceUsdt() {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return BigDecimal.ZERO;
        }
        try {
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String path = "/v5/account/wallet-balance?accountType=UNIFIED&coin=USDT";
            String query = "accountType=UNIFIED&coin=USDT";
            String sign = sign(timestamp, aesCryptoUtil.decrypt(acc.getApiKey()), query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + path)
                    .addHeader("X-BAPI-API-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                    .addHeader("X-BAPI-SIGN", sign)
                    .addHeader("X-BAPI-RECV-WINDOW", "5000")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if (node.path("retCode").asInt() == 0) {
                        JsonNode coins = node.path("result").path("list").get(0).path("coin");
                        for (JsonNode coin : coins) {
                            if ("USDT".equalsIgnoreCase(coin.path("coin").asText())) {
                                String eq = coin.path("equity").asText("");
                                if (!eq.isEmpty()) {
                                    return new BigDecimal(eq);
                                }
                                return new BigDecimal(coin.path("walletBalance").asText("0"));
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Bybit 获取资产异常: {}", e.getMessage());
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
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String path = "/v5/account/wallet-balance?accountType=UNIFIED&coin=USDT";
            String query = "accountType=UNIFIED&coin=USDT";
            String sign = sign(timestamp, aesCryptoUtil.decrypt(acc.getApiKey()), query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + path)
                    .addHeader("X-BAPI-API-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                    .addHeader("X-BAPI-SIGN", sign)
                    .addHeader("X-BAPI-RECV-WINDOW", "5000")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if (node.path("retCode").asInt() == 0) {
                        JsonNode coins = node.path("result").path("list").get(0).path("coin");
                        for (JsonNode coin : coins) {
                            if ("USDT".equalsIgnoreCase(coin.path("coin").asText())) {
                                String avail = coin.path("availableToWithdraw").asText("");
                                if (!avail.isEmpty()) {
                                    return new BigDecimal(avail);
                                }
                                return new BigDecimal(coin.path("walletBalance").asText("0"));
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Bybit 获取可用余额异常: {}", e.getMessage());
        }
        return BigDecimal.ZERO;
    }

    @Override
    public ExchangePositionInfo getPosition(String symbol) {
        List<ExchangePositionInfo> list = getAllPositions();
        for (ExchangePositionInfo pos : list) {
            if (symbol.equalsIgnoreCase(pos.getSymbol())) {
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
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String path = "/v5/position/list?category=linear&settleCoin=USDT";
            String query = "category=linear&settleCoin=USDT";
            String sign = sign(timestamp, aesCryptoUtil.decrypt(acc.getApiKey()), query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + path)
                    .addHeader("X-BAPI-API-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                    .addHeader("X-BAPI-SIGN", sign)
                    .addHeader("X-BAPI-RECV-WINDOW", "5000")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if (node.path("retCode").asInt() == 0) {
                        JsonNode list = node.path("result").path("list");
                        for (JsonNode item : list) {
                            BigDecimal size = new BigDecimal(item.path("size").asText("0"));
                            if (size.compareTo(BigDecimal.ZERO) > 0) {
                                String side = "Buy".equalsIgnoreCase(item.path("side").asText()) ? "LONG" : "SHORT";
                                result.add(ExchangePositionInfo.builder()
                                        .exchangeType("BYBIT")
                                        .symbol(item.path("symbol").asText())
                                        .side(side)
                                        .entryPrice(new BigDecimal(item.path("avgPrice").asText("0")))
                                        .markPrice(new BigDecimal(item.path("markPrice").asText("0")))
                                        .quantity(size)
                                        .marginAmount(new BigDecimal(item.path("positionIM").asText("0")))
                                        .leverage(item.path("leverage").asInt(5))
                                        .liquidationPrice(new BigDecimal(item.path("liqPrice").asText("0")))
                                        .unrealizedPnl(new BigDecimal(item.path("unrealisedPnl").asText("0")))
                                        .unrealizedPnlPct(BigDecimal.ZERO)
                                        .build());
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Bybit 获取持仓异常: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 账户凭证未配置").build();
        }
        try {
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String path = "/v5/order/create";
            String side = "BUY".equalsIgnoreCase(param.getSide()) ? "Buy" : "Sell";

            String jsonBody = String.format(
                    "{\"category\":\"linear\",\"symbol\":\"%s\",\"side\":\"%s\",\"orderType\":\"Market\",\"qty\":\"%s\"}",
                    param.getSymbol(), side, param.getQuantity().toPlainString()
            );

            String sign = sign(timestamp, aesCryptoUtil.decrypt(acc.getApiKey()), jsonBody, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create(jsonBody, MediaType.parse("application/json"));
            Request request = new Request.Builder()
                    .url(baseUrl + path)
                    .addHeader("X-BAPI-API-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                    .addHeader("X-BAPI-SIGN", sign)
                    .addHeader("X-BAPI-RECV-WINDOW", "5000")
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if (node.path("retCode").asInt() == 0) {
                        return ExchangeOrderResult.builder()
                                .orderId(node.path("result").path("orderId").asText())
                                .symbol(param.getSymbol())
                                .status("FILLED")
                                .success(true)
                                .build();
                    } else {
                        return ExchangeOrderResult.builder().success(false).errorMessage(node.path("retMsg").asText()).build();
                    }
                }
            }
        } catch (Exception e) {
            log.error("Bybit 下单异常: {}", e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
        return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 下单失败").build();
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
            Request request = new Request.Builder()
                    .url(MAINNET_URL + "/v5/market/tickers?category=linear&symbol=" + symbol)
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if (node.path("retCode").asInt() == 0) {
                        return new BigDecimal(node.path("result").path("list").get(0).path("lastPrice").asText("0"));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private ExchangeAccount getAccount() {
        return exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, "BYBIT")
        );
    }

    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }

    private String sign(long timestamp, String apiKey, String paramStr, String secret) {
        try {
            String origin = timestamp + apiKey + "5000" + paramStr;
            Mac sha256_HMAC = Mac.getInstance("HmacSHA256");
            SecretKeySpec secret_key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            sha256_HMAC.init(secret_key);
            byte[] hash = sha256_HMAC.doFinal(origin.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("Bybit 签名失败", e);
        }
    }
}
