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
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service("binanceFuturesGateway")
@RequiredArgsConstructor
public class BinanceFuturesGateway implements ExchangeGateway {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ObjectMapper objectMapper;

    private static final String MAINNET_URL = "https://fapi.binance.com";
    private static final String TESTNET_URL = "https://testnet.binancefuture.com";

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    @Override
    public String getExchangeType() {
        return "BINANCE";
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
            String query = "timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v2/account?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    String marginBal = node.path("totalMarginBalance").asText("");
                    if (!marginBal.isEmpty()) {
                        return new BigDecimal(marginBal);
                    }
                    String walletBal = node.path("totalWalletBalance").asText("");
                    if (!walletBal.isEmpty()) {
                        return new BigDecimal(walletBal);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("币安获取资产余额失败: {}", e.getMessage());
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
            String query = "timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v2/account?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    return new BigDecimal(node.path("availableBalance").asText("0"));
                }
            }
        } catch (Exception e) {
            log.warn("币安获取可用余额失败: {}", e.getMessage());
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
            String query = "timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v2/positionRisk?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode array = objectMapper.readTree(response.body().string());
                    for (JsonNode item : array) {
                        BigDecimal amt = new BigDecimal(item.path("positionAmt").asText("0"));
                        if (amt.compareTo(BigDecimal.ZERO) != 0) {
                            String side = amt.compareTo(BigDecimal.ZERO) > 0 ? "LONG" : "SHORT";
                            result.add(ExchangePositionInfo.builder()
                                    .exchangeType("BINANCE")
                                    .symbol(item.path("symbol").asText())
                                    .side(side)
                                    .entryPrice(new BigDecimal(item.path("entryPrice").asText("0")))
                                    .markPrice(new BigDecimal(item.path("markPrice").asText("0")))
                                    .quantity(amt.abs())
                                    .marginAmount(new BigDecimal(item.path("isolatedMargin").asText("0")))
                                    .leverage(item.path("leverage").asInt(5))
                                    .liquidationPrice(new BigDecimal(item.path("liquidationPrice").asText("0")))
                                    .unrealizedPnl(new BigDecimal(item.path("unRealizedProfit").asText("0")))
                                    .unrealizedPnlPct(BigDecimal.ZERO)
                                    .build());
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("币安查询持仓失败: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("币安账户凭证未配置").build();
        }
        try {
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String side = param.getSide().toUpperCase();
            String type = param.getOrderType().toUpperCase();

            StringBuilder sb = new StringBuilder();
            sb.append("symbol=").append(param.getSymbol())
                    .append("&side=").append(side)
                    .append("&type=").append(type)
                    .append("&quantity=").append(param.getQuantity().toPlainString());

            if ("CLOSE".equalsIgnoreCase(param.getAction())) {
                sb.append("&reduceOnly=true");
            }
            if ("LIMIT".equalsIgnoreCase(type) && param.getPrice() != null) {
                sb.append("&price=").append(param.getPrice().toPlainString()).append("&timeInForce=GTC");
            }
            sb.append("&timestamp=").append(timestamp);

            String query = sb.toString();
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/order?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    return ExchangeOrderResult.builder()
                            .orderId(node.path("orderId").asText())
                            .clientOrderId(node.path("clientOrderId").asText())
                            .symbol(param.getSymbol())
                            .avgPrice(new BigDecimal(node.path("avgPrice").asText("0")))
                            .executedQty(new BigDecimal(node.path("executedQty").asText("0")))
                            .cumQuote(new BigDecimal(node.path("cumQuote").asText("0")))
                            .status(node.path("status").asText())
                            .success(true)
                            .build();
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.error("币安下单失败: {}", err);
                    return ExchangeOrderResult.builder().success(false).errorMessage(err).build();
                }
            }
        } catch (Exception e) {
            log.error("币安下单异常: {}", e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
    }

    @Override
    public boolean cancelOrder(String symbol, String orderId) {
        return true;
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return false;
        }
        try {
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String query = "symbol=" + symbol + "&leverage=" + leverage + "&timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/leverage?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    log.info("【币安实盘】成功调整交易对 {} 杠杆为 {}x", symbol, leverage);
                    return true;
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("【币安实盘】调整杠杆失败: {}", err);
                }
            }
        } catch (Exception e) {
            log.error("【币安实盘】调整杠杆异常: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public boolean setMarginMode(String symbol, String marginMode) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return false;
        }
        try {
            String baseUrl = Integer.valueOf(1).equals(acc.getIsTestnet()) ? TESTNET_URL : MAINNET_URL;
            long timestamp = System.currentTimeMillis();
            String type = "ISOLATED".equalsIgnoreCase(marginMode) ? "ISOLATED" : "CROSSED";
            String query = "symbol=" + symbol + "&marginType=" + type + "&timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/marginType?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    log.info("【币安实盘】成功设置交易对 {} 保证金模式为 {}", symbol, type);
                    return true;
                }
            }
        } catch (Exception e) {
            log.error("【币安实盘】设置保证金模式异常: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public BigDecimal getLatestPrice(String symbol) {
        try {
            Request request = new Request.Builder()
                    .url(MAINNET_URL + "/fapi/v1/premiumIndex?symbol=" + symbol)
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    return new BigDecimal(node.path("markPrice").asText("0"));
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private ExchangeAccount getAccount() {
        return exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, "BINANCE")
        );
    }

    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }

    private String sign(String data, String secret) {
        try {
            Mac sha256_HMAC = Mac.getInstance("HmacSHA256");
            SecretKeySpec secret_key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            sha256_HMAC.init(secret_key);
            byte[] hash = sha256_HMAC.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("HMAC 签名异常", e);
        }
    }
}
