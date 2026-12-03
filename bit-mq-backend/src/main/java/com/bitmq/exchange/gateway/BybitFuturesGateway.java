package com.bitmq.exchange.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.exchange.util.ExchangePriceUtils;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final long TICK_SIZE_TTL_MS = 5 * 60_000L;

    String mainnetUrl = MAINNET_URL;
    String testnetUrl = TESTNET_URL;

    private record TickSizeEntry(BigDecimal tickSize, long fetchedAtMs) {
    }

    private final LiveBalanceCache balanceCache = new LiveBalanceCache();
    private final ConcurrentHashMap<String, TickSizeEntry> tickSizeCache = new ConcurrentHashMap<>();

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
            String baseUrl = resolveBaseUrl(acc);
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
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("Bybit 获取账户余额 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return null;
                }
                JsonNode node = objectMapper.readTree(respBody);
                if (node.path("retCode").asInt(-1) != 0) {
                    log.warn("Bybit 获取账户余额业务错误: retCode={}, retMsg={}", node.path("retCode").asInt(), node.path("retMsg").asText());
                    return null;
                }
                JsonNode list = node.path("result").path("list");
                if (!list.isArray() || list.isEmpty()) {
                    return new LiveBalanceCache.BalancePair(BigDecimal.ZERO, BigDecimal.ZERO);
                }
                JsonNode accountItem = list.get(0);
                BigDecimal totalEquity = parseDecimal(accountItem.path("totalEquity").asText("0"));
                BigDecimal totalAvail = parseDecimal(accountItem.path("totalAvailableBalance").asText("0"));

                JsonNode coins = accountItem.path("coin");
                if (coins.isArray()) {
                    for (JsonNode coin : coins) {
                        if ("USDT".equalsIgnoreCase(coin.path("coin").asText())) {
                            BigDecimal eq = parseDecimal(coin.path("equity").asText("0"));
                            BigDecimal wallet = parseDecimal(coin.path("walletBalance").asText("0"));
                            if (eq.compareTo(BigDecimal.ZERO) > 0) {
                                totalEquity = eq;
                            } else if (totalEquity.compareTo(BigDecimal.ZERO) == 0) {
                                totalEquity = wallet;
                            }
                            if (totalAvail.compareTo(BigDecimal.ZERO) == 0) {
                                String avail = coin.path("availableToWithdraw").asText("");
                                totalAvail = !avail.isEmpty() ? parseDecimal(avail) : wallet;
                            }
                            break;
                        }
                    }
                }
                return new LiveBalanceCache.BalancePair(totalEquity, totalAvail);
            }
        } catch (Exception e) {
            log.warn("Bybit 获取资产异常: {}", e.getMessage());
            return null;
        }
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
        return fetchAllPositionsSafely().orElseGet(ArrayList::new);
    }

    @Override
    public Optional<List<ExchangePositionInfo>> fetchAllPositionsSafely() {
        List<ExchangePositionInfo> result = new ArrayList<>();
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return Optional.empty();
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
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
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("Bybit 获取持仓 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return Optional.empty();
                }
                JsonNode node = objectMapper.readTree(respBody);
                if (node.path("retCode").asInt(-1) != 0) {
                    log.warn("Bybit 获取持仓业务错误: retCode={}, retMsg={}", node.path("retCode").asInt(), node.path("retMsg").asText());
                    return Optional.empty();
                }
                JsonNode list = node.path("result").path("list");
                for (JsonNode item : list) {
                    BigDecimal size = parseDecimal(item.path("size").asText("0"));
                    if (size.compareTo(BigDecimal.ZERO) > 0) {
                        String side = "Buy".equalsIgnoreCase(item.path("side").asText()) ? "LONG" : "SHORT";
                        result.add(ExchangePositionInfo.builder()
                                .exchangeType("BYBIT")
                                .symbol(item.path("symbol").asText())
                                .side(side)
                                .entryPrice(parseDecimal(item.path("avgPrice").asText("0")))
                                .markPrice(parseDecimal(item.path("markPrice").asText("0")))
                                .quantity(size)
                                .marginAmount(parseDecimal(item.path("positionIM").asText("0")))
                                .leverage(item.path("leverage").asInt(5))
                                .liquidationPrice(parseDecimal(item.path("liqPrice").asText("0")))
                                .unrealizedPnl(parseDecimal(item.path("unrealisedPnl").asText("0")))
                                .unrealizedPnlPct(BigDecimal.ZERO)
                                .build());
                    }
                }
                return Optional.of(result);
            }
        } catch (Exception e) {
            log.warn("Bybit 获取持仓异常: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 账户凭证未配置").build();
        }
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("category", "linear");
            payload.put("symbol", param.getSymbol());
            payload.put("side", "BUY".equalsIgnoreCase(param.getSide()) ? "Buy" : "Sell");
            boolean isLimit = "LIMIT".equalsIgnoreCase(param.getOrderType()) && param.getPrice() != null;
            payload.put("orderType", isLimit ? "Limit" : "Market");
            payload.put("qty", param.getQuantity().toPlainString());
            if (isLimit) {
                payload.put("price", param.getPrice().toPlainString());
            }
            if ("CLOSE".equalsIgnoreCase(param.getAction())) {
                payload.put("reduceOnly", true);
            }
            if (!isEmpty(param.getClientOrderId())) {
                payload.put("orderLinkId", param.getClientOrderId());
            }

            BigDecimal alignedSlPrice = null;
            if ("OPEN".equalsIgnoreCase(param.getAction())
                    && param.getStopLossPrice() != null
                    && param.getStopLossPrice().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal tickSize = resolveTickSize(acc, param.getSymbol());
                String slPosSide = !isEmpty(param.getPositionSide())
                        ? param.getPositionSide()
                        : ("BUY".equalsIgnoreCase(param.getSide()) ? "LONG" : "SHORT");
                alignedSlPrice = ExchangePriceUtils.alignStopLossPrice(param.getStopLossPrice(), tickSize, slPosSide);
                if (alignedSlPrice != null && alignedSlPrice.compareTo(BigDecimal.ZERO) > 0) {
                    payload.put("stopLoss", alignedSlPrice.toPlainString());
                    payload.put("slTriggerBy", "MarkPrice");
                    payload.put("tpslMode", "Full");
                    payload.put("slOrderType", "Market");
                }
            }

            String jsonBody = objectMapper.writeValueAsString(payload);
            JsonNode node = executeBybitPost(acc, "/v5/order/create", jsonBody);
            if (node == null) {
                return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 下单请求失败").build();
            }
            if (node.path("retCode").asInt(-1) == 0) {
                boolean slSynced = alignedSlPrice != null && alignedSlPrice.compareTo(BigDecimal.ZERO) > 0;
                if (slSynced) {
                    log.info("【Bybit 实盘】开仓已附带止损设置: symbol={}, stopLoss={}",
                            param.getSymbol(), alignedSlPrice.toPlainString());
                }
                return ExchangeOrderResult.builder()
                        .orderId(node.path("result").path("orderId").asText())
                        .clientOrderId(node.path("result").path("orderLinkId").asText())
                        .symbol(param.getSymbol())
                        .stopLossPrice(slSynced ? alignedSlPrice : null)
                        .stopLossSynced(slSynced)
                        .status("FILLED")
                        .success(true)
                        .build();
            }
            return ExchangeOrderResult.builder().success(false).errorMessage(node.path("retMsg").asText()).build();
        } catch (Exception e) {
            log.error("Bybit 下单异常: {}", e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
    }

    @Override
    public boolean cancelOrder(String symbol, String orderId) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey()) || isEmpty(orderId)) {
            return false;
        }
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("category", "linear");
            payload.put("symbol", symbol);
            payload.put("orderId", orderId);
            JsonNode node = executeBybitPost(acc, "/v5/order/cancel", objectMapper.writeValueAsString(payload));
            return node != null && node.path("retCode").asInt(-1) == 0;
        } catch (Exception e) {
            log.warn("Bybit 撤单异常: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return false;
        }
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("category", "linear");
            payload.put("symbol", symbol);
            String levStr = String.valueOf(leverage);
            payload.put("buyLeverage", levStr);
            payload.put("sellLeverage", levStr);
            JsonNode node = executeBybitPost(acc, "/v5/position/set-leverage", objectMapper.writeValueAsString(payload));
            if (node == null) {
                return false;
            }
            int retCode = node.path("retCode").asInt(-1);
            // 110043: leverage not modified
            if (retCode == 0 || retCode == 110043) {
                log.info("【Bybit 实盘】交易对 {} 杠杆已同步为 {}x", symbol, leverage);
                return true;
            }
            log.warn("【Bybit 实盘】调整杠杆失败: symbol={}, retCode={}, msg={}", symbol, retCode, node.path("retMsg").asText());
        } catch (Exception e) {
            log.warn("【Bybit 实盘】调整杠杆异常: {}", e.getMessage());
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
            ObjectNode payload = objectMapper.createObjectNode();
            String targetMode = "ISOLATED".equalsIgnoreCase(marginMode) ? "ISOLATED_MARGIN" : "REGULAR_MARGIN";
            payload.put("setMarginMode", targetMode);
            JsonNode node = executeBybitPost(acc, "/v5/account/set-margin-mode", objectMapper.writeValueAsString(payload));
            if (node == null) {
                return false;
            }
            int retCode = node.path("retCode").asInt(-1);
            if (retCode == 0) {
                log.info("【Bybit 实盘】保证金模式已同步为 {}", targetMode);
                return true;
            }
            log.warn("【Bybit 实盘】设置保证金模式返回提示: mode={}, retCode={}, msg={}", targetMode, retCode, node.path("retMsg").asText());
        } catch (Exception e) {
            log.warn("【Bybit 实盘】设置保证金模式异常: {}", e.getMessage());
        }
        return false;
    }

    /**
     * 清除 Bybit 仓位自带的止损设置（策略停止时调用），"0" 表示取消止损
     */
    @Override
    public boolean cancelStopLossOrders(String symbol) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey()) || isEmpty(symbol)) {
            return false;
        }
        JsonNode node = executeTradingStop(acc, symbol, null);
        if (node == null) {
            return false;
        }
        int retCode = node.path("retCode").asInt(-1);
        if (retCode == 0) {
            log.info("【Bybit 实盘】已清除 {} 仓位止损设置", symbol);
            return true;
        }
        // 34040: 未修改（止损本就为空）；110017: 当前无持仓
        if (retCode == 34040 || retCode == 110017) {
            log.debug("【Bybit 实盘】{} 无需清除止损: retCode={}", symbol, retCode);
            return true;
        }
        log.warn("【Bybit 实盘】清除止损设置失败: symbol={}, retCode={}, retMsg={}",
                symbol, retCode, node.path("retMsg").asText());
        return false;
    }

    /**
     * 重挂 Bybit 仓位止损设置（策略启动时调用）
     */
    @Override
    public ExchangeOrderResult replaceStopLossOrder(String symbol, String positionSide, BigDecimal quantity, BigDecimal stopLossPrice) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 账户凭证未配置").build();
        }
        if (isEmpty(symbol) || stopLossPrice == null || stopLossPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损触发价格无效").build();
        }
        BigDecimal tickSize = resolveTickSize(acc, symbol);
        BigDecimal alignedSlPrice = ExchangePriceUtils.alignStopLossPrice(stopLossPrice, tickSize, positionSide);
        if (alignedSlPrice == null || alignedSlPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损价精度对齐失败").build();
        }
        JsonNode node = executeTradingStop(acc, symbol, alignedSlPrice);
        if (node == null) {
            return ExchangeOrderResult.builder().success(false).errorMessage("Bybit 止损重挂请求失败").build();
        }
        int retCode = node.path("retCode").asInt(-1);
        if (retCode == 0 || retCode == 34040) {
            log.info("【Bybit 实盘】重挂仓位止损设置成功: symbol={}, stopLoss={}",
                    symbol, alignedSlPrice.toPlainString());
            return ExchangeOrderResult.builder()
                    .symbol(symbol)
                    .stopLossPrice(alignedSlPrice)
                    .stopLossSynced(true)
                    .success(true)
                    .build();
        }
        String err = node.path("retMsg").asText("Bybit 止损重挂被拒");
        log.warn("【Bybit 实盘】重挂仓位止损设置失败: symbol={}, retCode={}, retMsg={}", symbol, retCode, err);
        return ExchangeOrderResult.builder().success(false).errorMessage(err).build();
    }

    /**
     * 调用 Bybit 统一持仓止盈止损接口；stopLossPrice 为空时传 "0" 表示清除止损
     */
    private JsonNode executeTradingStop(ExchangeAccount acc, String symbol, BigDecimal stopLossPrice) {
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("category", "linear");
            payload.put("symbol", symbol.toUpperCase());
            payload.put("tpslMode", "Full");
            boolean hasStopLoss = stopLossPrice != null && stopLossPrice.compareTo(BigDecimal.ZERO) > 0;
            payload.put("stopLoss", hasStopLoss ? stopLossPrice.toPlainString() : "0");
            if (hasStopLoss) {
                payload.put("slTriggerBy", "MarkPrice");
                payload.put("slOrderType", "Market");
            }
            return executeBybitPost(acc, "/v5/position/trading-stop", objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            log.warn("Bybit 更新持仓止损异常: symbol={}, err={}", symbol, e.getMessage());
            return null;
        }
    }

    private JsonNode executeBybitPost(ExchangeAccount acc, String path, String jsonBody) throws Exception {
        String baseUrl = resolveBaseUrl(acc);
        long timestamp = System.currentTimeMillis();
        String apiKey = aesCryptoUtil.decrypt(acc.getApiKey());
        String secret = aesCryptoUtil.decrypt(acc.getSecretKey());
        String sign = sign(timestamp, apiKey, jsonBody, secret);

        RequestBody body = RequestBody.create(jsonBody, MediaType.parse("application/json"));
        Request request = new Request.Builder()
                .url(baseUrl + path)
                .addHeader("X-BAPI-API-KEY", apiKey)
                .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                .addHeader("X-BAPI-SIGN", sign)
                .addHeader("X-BAPI-RECV-WINDOW", "5000")
                .post(body)
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            String respBody = response.body() != null ? response.body().string() : "";
            if (!response.isSuccessful()) {
                log.warn("Bybit POST HTTP 失败: path={}, status={}, body={}", path, response.code(), respBody);
                return null;
            }
            return objectMapper.readTree(respBody);
        }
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
                        return parseDecimal(node.path("result").path("list").get(0).path("lastPrice").asText("0"));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private BigDecimal resolveTickSize(ExchangeAccount acc, String symbol) {
        String envPrefix = Integer.valueOf(1).equals(acc.getIsTestnet()) ? "SIM" : "LIVE";
        String cacheKey = envPrefix + ":" + symbol.toUpperCase();
        long now = System.currentTimeMillis();
        TickSizeEntry cached = tickSizeCache.get(cacheKey);
        if (cached != null && (now - cached.fetchedAtMs()) < TICK_SIZE_TTL_MS) {
            return cached.tickSize();
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            Request request = new Request.Builder()
                    .url(baseUrl + "/v5/market/instruments-info?category=linear&symbol=" + symbol.toUpperCase())
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if (root.path("retCode").asInt(-1) == 0) {
                        JsonNode list = root.path("result").path("list");
                        if (list.isArray() && !list.isEmpty()) {
                            BigDecimal tickSize = parseDecimal(list.get(0).path("priceFilter").path("tickSize").asText("0"));
                            if (tickSize.compareTo(BigDecimal.ZERO) > 0) {
                                tickSizeCache.put(cacheKey, new TickSizeEntry(tickSize, now));
                                return tickSize;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Bybit 获取合约 tickSize 失败 {}: {}", symbol, e.getMessage());
        }
        return cached != null ? cached.tickSize() : null;
    }

    private String resolveBaseUrl(ExchangeAccount acc) {
        return Integer.valueOf(1).equals(acc.getIsTestnet()) ? testnetUrl : mainnetUrl;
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
