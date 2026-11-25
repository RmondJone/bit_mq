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
import java.time.temporal.ChronoUnit;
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

    String restBaseUrl = REST_BASE_URL;

    private final LiveBalanceCache balanceCache = new LiveBalanceCache();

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
        return balanceCache.getOrFetch(acc, () -> fetchBalancePair(acc)).totalEquity();
    }

    @Override
    public BigDecimal getAvailableBalanceUsdt() {
        ExchangeAccount acc = getAccount();
        return balanceCache.getOrFetch(acc, () -> fetchBalancePair(acc)).availableBalance();
    }

    private LiveBalanceCache.BalancePair fetchBalancePair(ExchangeAccount acc) {
        if (acc == null || isEmpty(acc.getApiKey())) {
            return new LiveBalanceCache.BalancePair(BigDecimal.ZERO, BigDecimal.ZERO);
        }
        try {
            String path = "/api/v5/account/balance";
            Request request = buildSignedRequest(acc, "GET", path, null);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 获取账户余额 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return null;
                }
                JsonNode node = objectMapper.readTree(respBody);
                if (!"0".equals(node.path("code").asText())) {
                    log.warn("OKX 获取账户余额业务错误: code={}, msg={}", node.path("code").asText(), node.path("msg").asText());
                    return null;
                }
                JsonNode dataArr = node.path("data");
                if (!dataArr.isArray() || dataArr.isEmpty()) {
                    return new LiveBalanceCache.BalancePair(BigDecimal.ZERO, BigDecimal.ZERO);
                }
                JsonNode balData = dataArr.get(0);
                BigDecimal totalEqUsd = parseDecimal(balData.path("totalEq").asText("0"));
                BigDecimal usdtEq = BigDecimal.ZERO;
                BigDecimal usdtAvail = BigDecimal.ZERO;

                JsonNode details = balData.path("details");
                if (details.isArray()) {
                    for (JsonNode item : details) {
                        if ("USDT".equalsIgnoreCase(item.path("ccy").asText(""))) {
                            usdtEq = parseDecimal(item.path("eq").asText("0"));
                            String availStr = item.path("availBal").asText("");
                            if (availStr.isEmpty()) {
                                availStr = item.path("availEq").asText("0");
                            }
                            usdtAvail = parseDecimal(availStr);
                            break;
                        }
                    }
                }
                BigDecimal effectiveEquity = usdtEq.compareTo(BigDecimal.ZERO) > 0 ? usdtEq : totalEqUsd;
                return new LiveBalanceCache.BalancePair(effectiveEquity, usdtAvail);
            }
        } catch (Exception e) {
            log.warn("OKX 获取资产余额失败: {}", e.getMessage());
            return null;
        }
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
            Request request = buildSignedRequest(acc, "GET", path, null);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 获取持仓 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return result;
                }
                JsonNode node = objectMapper.readTree(respBody);
                if (!"0".equals(node.path("code").asText())) {
                    log.warn("OKX 获取持仓业务错误: code={}, msg={}", node.path("code").asText(), node.path("msg").asText());
                    return result;
                }
                JsonNode data = node.path("data");
                for (JsonNode item : data) {
                    BigDecimal posAmt = parseDecimal(item.path("pos").asText("0"));
                    if (posAmt.compareTo(BigDecimal.ZERO) != 0) {
                        String side = "long".equalsIgnoreCase(item.path("posSide").asText()) ? "LONG" : "SHORT";
                        result.add(ExchangePositionInfo.builder()
                                .exchangeType("OKX")
                                .symbol(item.path("instId").asText())
                                .side(side)
                                .entryPrice(parseDecimal(item.path("avgPx").asText("0")))
                                .markPrice(parseDecimal(item.path("markPx").asText("0")))
                                .quantity(posAmt.abs())
                                .marginAmount(parseDecimal(item.path("margin").asText("0")))
                                .leverage(item.path("lever").asInt(5))
                                .liquidationPrice(parseDecimal(item.path("liqPx").asText("0")))
                                .unrealizedPnl(parseDecimal(item.path("upl").asText("0")))
                                .unrealizedPnlPct(BigDecimal.ZERO)
                                .build());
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
            String instId = toOkxInstId(param.getSymbol());
            String side = param.getSide().toLowerCase();

            String jsonBody = String.format(
                    "{\"instId\":\"%s\",\"tdMode\":\"isolated\",\"side\":\"%s\",\"ordType\":\"market\",\"sz\":\"%s\"}",
                    instId, side, param.getQuantity().toPlainString()
            );

            Request request = buildSignedRequest(acc, "POST", path, jsonBody);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 下单 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return ExchangeOrderResult.builder().success(false).errorMessage("HTTP " + response.code() + ": " + respBody).build();
                }
                JsonNode node = objectMapper.readTree(respBody);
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
        } catch (Exception e) {
            log.error("OKX 下单异常: {}", e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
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

    private Request buildSignedRequest(ExchangeAccount acc, String method, String path, String jsonBody) {
        // OKX V5 要求 ISO-8601 时间戳严格精确到毫秒，截断微秒/纳秒避免 401 鉴权失败
        String timestamp = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
        String bodyStr = jsonBody != null ? jsonBody : "";
        String sign = sign(timestamp, method, path, bodyStr, aesCryptoUtil.decrypt(acc.getSecretKey()));

        Request.Builder builder = new Request.Builder()
                .url(restBaseUrl + path)
                .addHeader("OK-ACCESS-KEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                .addHeader("OK-ACCESS-SIGN", sign)
                .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                .addHeader("OK-ACCESS-PASSPHRASE", aesCryptoUtil.decrypt(acc.getPassphrase()))
                .addHeader("x-simulated-trading", Integer.valueOf(1).equals(acc.getIsTestnet()) ? "1" : "0");

        if ("POST".equalsIgnoreCase(method)) {
            RequestBody body = RequestBody.create(bodyStr, MediaType.parse("application/json; charset=utf-8"));
            builder.post(body);
        } else {
            builder.get();
        }
        return builder.build();
    }

    private BigDecimal parseDecimal(String val) {
        if (val == null || val.trim().isEmpty()) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(val.trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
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
