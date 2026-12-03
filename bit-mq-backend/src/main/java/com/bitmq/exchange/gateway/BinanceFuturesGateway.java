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
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final long TICK_SIZE_TTL_MS = 5 * 60_000L;
    private static final long DUAL_SIDE_TTL_MS = 60_000L;

    String mainnetUrl = MAINNET_URL;
    String testnetUrl = TESTNET_URL;

    private record TickSizeEntry(BigDecimal tickSize, long fetchedAtMs) {
    }

    private final LiveBalanceCache balanceCache = new LiveBalanceCache();
    private final ConcurrentHashMap<String, TickSizeEntry> tickSizeCache = new ConcurrentHashMap<>();
    private volatile Boolean cachedDualSideMode;
    private volatile String cachedDualSideKey;
    private volatile long cachedDualSideTimeMs;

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
            String query = "timestamp=" + timestamp + "&recvWindow=10000";
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v2/account?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("币安获取账户余额 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return null;
                }
                JsonNode node = objectMapper.readTree(respBody);
                BigDecimal totalMargin = parseDecimal(node.path("totalMarginBalance").asText("0"));
                BigDecimal totalWallet = parseDecimal(node.path("totalWalletBalance").asText("0"));
                BigDecimal totalUpl = parseDecimal(node.path("totalUnrealizedProfit").asText("0"));
                BigDecimal equity = totalMargin.compareTo(BigDecimal.ZERO) > 0 ? totalMargin : totalWallet.add(totalUpl);
                BigDecimal available = parseDecimal(node.path("availableBalance").asText("0"));
                return new LiveBalanceCache.BalancePair(equity, available);
            }
        } catch (Exception e) {
            log.warn("币安获取资产余额失败: {}", e.getMessage());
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
            String query = "timestamp=" + timestamp + "&recvWindow=10000";
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v2/positionRisk?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("币安查询持仓 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return Optional.empty();
                }
                JsonNode array = objectMapper.readTree(respBody);
                if (array == null || !array.isArray()) {
                    log.warn("币安查询持仓响应格式异常: body={}", respBody);
                    return Optional.empty();
                }
                for (JsonNode item : array) {
                    BigDecimal amt = parseDecimal(item.path("positionAmt").asText("0"));
                    if (amt.compareTo(BigDecimal.ZERO) != 0) {
                        String side = amt.compareTo(BigDecimal.ZERO) > 0 ? "LONG" : "SHORT";
                        result.add(ExchangePositionInfo.builder()
                                .exchangeType("BINANCE")
                                .symbol(item.path("symbol").asText())
                                .side(side)
                                .entryPrice(parseDecimal(item.path("entryPrice").asText("0")))
                                .markPrice(parseDecimal(item.path("markPrice").asText("0")))
                                .quantity(amt.abs())
                                .marginAmount(parseDecimal(item.path("isolatedMargin").asText("0")))
                                .leverage(item.path("leverage").asInt(5))
                                .liquidationPrice(parseDecimal(item.path("liquidationPrice").asText("0")))
                                .unrealizedPnl(parseDecimal(item.path("unRealizedProfit").asText("0")))
                                .unrealizedPnlPct(BigDecimal.ZERO)
                                .build());
                    }
                }
                return Optional.of(result);
            }
        } catch (Exception e) {
            log.warn("币安查询持仓失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("币安账户凭证未配置").build();
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String side = param.getSide().toUpperCase();
            String type = param.getOrderType().toUpperCase();

            StringBuilder sb = new StringBuilder();
            sb.append("symbol=").append(param.getSymbol())
                    .append("&side=").append(side)
                    .append("&type=").append(type)
                    .append("&quantity=").append(param.getQuantity().toPlainString())
                    .append("&newOrderRespType=RESULT");

            if ("CLOSE".equalsIgnoreCase(param.getAction())) {
                sb.append("&reduceOnly=true");
            }
            if ("LIMIT".equalsIgnoreCase(type) && param.getPrice() != null) {
                sb.append("&price=").append(param.getPrice().toPlainString()).append("&timeInForce=GTC");
            }
            sb.append("&recvWindow=10000&timestamp=").append(timestamp);

            String query = sb.toString();
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/order?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (response.isSuccessful() && !respBody.isEmpty()) {
                    JsonNode node = objectMapper.readTree(respBody);
                    BigDecimal avgPrice = parseDecimal(node.path("avgPrice").asText("0"));
                    BigDecimal executedQty = parseDecimal(node.path("executedQty").asText("0"));
                    BigDecimal cumQuote = parseDecimal(node.path("cumQuote").asText("0"));
                    if (avgPrice.compareTo(BigDecimal.ZERO) <= 0
                            && executedQty.compareTo(BigDecimal.ZERO) > 0
                            && cumQuote.compareTo(BigDecimal.ZERO) > 0) {
                        avgPrice = cumQuote.divide(executedQty, 6, RoundingMode.HALF_UP);
                    }
                    BigDecimal effectiveAvgPrice = avgPrice.compareTo(BigDecimal.ZERO) > 0 ? avgPrice : null;
                    String ordId = node.path("orderId").asText();
                    String clOrdId = node.path("clientOrderId").asText();

                    BigDecimal syncedSlPrice = null;
                    String syncedSlOrderId = null;
                    boolean slSynced = false;

                    if ("OPEN".equalsIgnoreCase(param.getAction()) && hasStopLossConfig(param)) {
                        StopLossSyncResult slResult = syncStopLossAfterOpen(acc, param, effectiveAvgPrice);
                        slSynced = slResult.synced();
                        syncedSlPrice = slResult.stopLossPrice();
                        syncedSlOrderId = slResult.algoOrderId();
                    } else if ("CLOSE".equalsIgnoreCase(param.getAction())) {
                        cancelOpenAlgoOrders(acc, param.getSymbol());
                    }

                    return ExchangeOrderResult.builder()
                            .orderId(ordId)
                            .clientOrderId(clOrdId)
                            .symbol(param.getSymbol())
                            .avgPrice(effectiveAvgPrice)
                            .executedQty(executedQty)
                            .cumQuote(cumQuote)
                            .stopLossPrice(syncedSlPrice)
                            .stopLossOrderId(syncedSlOrderId)
                            .stopLossSynced(slSynced)
                            .status(node.path("status").asText())
                            .success(true)
                            .build();
                } else {
                    String err = !respBody.isEmpty() ? respBody : "HTTP " + response.code();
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
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey()) || isEmpty(orderId)) {
            return false;
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String query = "symbol=" + symbol + "&orderId=" + orderId + "&recvWindow=10000&timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/order?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .delete()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    return true;
                }
                String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                log.warn("【币安实盘】撤单失败: symbol={}, orderId={}, err={}", symbol, orderId, err);
            }
        } catch (Exception e) {
            log.warn("【币安实盘】撤单异常: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return false;
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String query = "symbol=" + symbol + "&leverage=" + leverage + "&recvWindow=10000&timestamp=" + timestamp;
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
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String type = "ISOLATED".equalsIgnoreCase(marginMode) ? "ISOLATED" : "CROSSED";
            String query = "symbol=" + symbol + "&marginType=" + type + "&recvWindow=10000&timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/marginType?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (response.isSuccessful()) {
                    log.info("【币安实盘】成功设置交易对 {} 保证金模式为 {}", symbol, type);
                    return true;
                }
                // -4046: No need to change margin type，已是目标模式
                if (respBody.contains("-4046")) {
                    return true;
                }
                log.warn("【币安实盘】设置保证金模式失败: symbol={}, type={}, err={}", symbol, type, respBody);
            }
        } catch (Exception e) {
            log.error("【币安实盘】设置保证金模式异常: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public boolean cancelStopLossOrders(String symbol) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey()) || isEmpty(symbol)) {
            return false;
        }
        return cancelOpenAlgoOrders(acc, symbol);
    }

    /**
     * 重挂币安止损条件单（策略停止后重新启动时恢复托管）
     */
    @Override
    public ExchangeOrderResult replaceStopLossOrder(String symbol, String positionSide, BigDecimal quantity, BigDecimal stopLossPrice) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("币安账户凭证未配置").build();
        }
        if (isEmpty(symbol) || stopLossPrice == null || stopLossPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损触发价格无效").build();
        }
        // 先清理旧条件单，避免同一仓位存在多笔止损触发
        cancelOpenAlgoOrders(acc, symbol);
        ExchangeOrderParam param = ExchangeOrderParam.builder()
                .symbol(symbol)
                .positionSide(positionSide)
                .side("LONG".equalsIgnoreCase(positionSide) ? "SELL" : "BUY")
                .stopLossPrice(stopLossPrice)
                .build();
        StopLossSyncResult syncResult = syncStopLossAfterOpen(acc, param, null);
        if (syncResult.synced()) {
            log.info("【币安实盘】重挂止损条件单成功: symbol={}, triggerPrice={}",
                    symbol, syncResult.stopLossPrice());
            return ExchangeOrderResult.builder()
                    .symbol(symbol)
                    .stopLossPrice(syncResult.stopLossPrice())
                    .stopLossOrderId(syncResult.algoOrderId())
                    .stopLossSynced(true)
                    .success(true)
                    .build();
        }
        return ExchangeOrderResult.builder().success(false).errorMessage("币安止损条件单重挂失败").build();
    }

    private record StopLossSyncResult(boolean synced, BigDecimal stopLossPrice, String algoOrderId) {
    }

    private boolean hasStopLossConfig(ExchangeOrderParam param) {
        return (param.getStopLossPrice() != null && param.getStopLossPrice().compareTo(BigDecimal.ZERO) > 0)
                || (param.getStopLossPct() != null && param.getStopLossPct().compareTo(BigDecimal.ZERO) > 0);
    }

    private StopLossSyncResult syncStopLossAfterOpen(ExchangeAccount acc, ExchangeOrderParam param, BigDecimal fillPrice) {
        try {
            String symbol = param.getSymbol().toUpperCase();
            String posSide = !isEmpty(param.getPositionSide())
                    ? param.getPositionSide().toUpperCase()
                    : ("BUY".equalsIgnoreCase(param.getSide()) ? "LONG" : "SHORT");
            int leverage = (param.getLeverage() != null && param.getLeverage() > 0) ? param.getLeverage() : 5;

            BigDecimal rawSlPrice = param.getStopLossPrice();
            if (fillPrice != null && fillPrice.compareTo(BigDecimal.ZERO) > 0
                    && param.getStopLossPct() != null && param.getStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal recalculated = ExchangePriceUtils.calculateStopLossPrice(posSide, fillPrice, leverage, param.getStopLossPct());
                if (recalculated != null && recalculated.compareTo(BigDecimal.ZERO) > 0) {
                    rawSlPrice = recalculated;
                }
            }
            if (rawSlPrice == null || rawSlPrice.compareTo(BigDecimal.ZERO) <= 0) {
                return new StopLossSyncResult(false, null, null);
            }

            BigDecimal tickSize = resolveTickSize(acc, symbol);
            BigDecimal alignedSl = ExchangePriceUtils.alignStopLossPrice(rawSlPrice, tickSize, posSide);
            if (alignedSl == null || alignedSl.compareTo(BigDecimal.ZERO) <= 0) {
                return new StopLossSyncResult(false, null, null);
            }

            String closeSide = "LONG".equals(posSide) ? "SELL" : "BUY";
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();

            StringBuilder sb = new StringBuilder();
            sb.append("symbol=").append(symbol)
                    .append("&side=").append(closeSide)
                    .append("&algoType=CONDITIONAL")
                    .append("&type=STOP_MARKET")
                    .append("&triggerPrice=").append(alignedSl.toPlainString())
                    .append("&closePosition=true")
                    .append("&workingType=MARK_PRICE");

            if (isDualSidePosition(acc)) {
                sb.append("&positionSide=").append(posSide);
            }
            sb.append("&recvWindow=10000&timestamp=").append(timestamp);

            String query = sb.toString();
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            RequestBody body = RequestBody.create("", MediaType.parse("application/x-www-form-urlencoded"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/algoOrder?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (response.isSuccessful() && !respBody.isEmpty()) {
                    JsonNode node = objectMapper.readTree(respBody);
                    String algoId = node.path("algoId").asText("");
                    if (algoId.isEmpty()) {
                        algoId = node.path("clientAlgoId").asText("");
                    }
                    log.info("【币安实盘】开仓已同步下发交易所止损条件单: symbol={}, side={}, triggerPrice={}, algoId={}",
                            symbol, closeSide, alignedSl.toPlainString(), algoId);
                    return new StopLossSyncResult(true, alignedSl, !algoId.isEmpty() ? algoId : null);
                }
                log.error("【币安实盘】开仓已成交但同步止损条件单失败 (将降级为系统代码止损保护): symbol={}, triggerPrice={}, err={}",
                        symbol, alignedSl.toPlainString(), !respBody.isEmpty() ? respBody : "HTTP " + response.code());
            }
        } catch (Exception e) {
            log.error("【币安实盘】开仓后下发止损条件单异常 (将降级为系统代码止损保护): symbol={}, err={}",
                    param.getSymbol(), e.getMessage());
        }
        return new StopLossSyncResult(false, null, null);
    }

    private boolean cancelOpenAlgoOrders(ExchangeAccount acc, String symbol) {
        try {
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String query = "symbol=" + symbol.toUpperCase() + "&recvWindow=10000&timestamp=" + timestamp;
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/algoOpenOrders?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .delete()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    log.debug("【币安实盘】已清理交易对 {} 遗留止损条件单", symbol);
                    return true;
                }
                String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                log.debug("【币安实盘】清理条件单返回提示: symbol={}, resp={}", symbol, err);
            }
        } catch (Exception e) {
            log.debug("【币安实盘】清理条件单异常: symbol={}, err={}", symbol, e.getMessage());
        }
        return false;
    }

    private boolean isDualSidePosition(ExchangeAccount acc) {
        String key = acc.getApiKey() + "|" + acc.getIsTestnet();
        long now = System.currentTimeMillis();
        if (cachedDualSideMode != null && Objects.equals(cachedDualSideKey, key) && (now - cachedDualSideTimeMs) < DUAL_SIDE_TTL_MS) {
            return cachedDualSideMode;
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            long timestamp = System.currentTimeMillis();
            String query = "timestamp=" + timestamp + "&recvWindow=10000";
            String signature = sign(query, aesCryptoUtil.decrypt(acc.getSecretKey()));

            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/positionSide/dual?" + query + "&signature=" + signature)
                    .addHeader("X-MBX-APIKEY", aesCryptoUtil.decrypt(acc.getApiKey()))
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    boolean dual = node.path("dualSidePosition").asBoolean(false);
                    cachedDualSideMode = dual;
                    cachedDualSideKey = key;
                    cachedDualSideTimeMs = now;
                    return dual;
                }
            }
        } catch (Exception e) {
            log.debug("币安查询双向持仓模式失败，默认单向持仓: {}", e.getMessage());
        }
        return cachedDualSideMode != null && cachedDualSideMode;
    }

    private BigDecimal resolveTickSize(ExchangeAccount acc, String symbol) {
        String envPrefix = Integer.valueOf(1).equals(acc.getIsTestnet()) ? "SIM" : "LIVE";
        String upperSym = symbol.toUpperCase();
        String cacheKey = envPrefix + ":" + upperSym;
        long now = System.currentTimeMillis();
        TickSizeEntry cached = tickSizeCache.get(cacheKey);
        if (cached != null && (now - cached.fetchedAtMs()) < TICK_SIZE_TTL_MS) {
            return cached.tickSize();
        }
        try {
            String baseUrl = resolveBaseUrl(acc);
            Request request = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/exchangeInfo")
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    JsonNode symbols = root.path("symbols");
                    if (symbols.isArray()) {
                        for (JsonNode item : symbols) {
                            String itemSym = item.path("symbol").asText("");
                            if (itemSym.isEmpty()) {
                                continue;
                            }
                            JsonNode filters = item.path("filters");
                            if (filters.isArray()) {
                                for (JsonNode filter : filters) {
                                    if ("PRICE_FILTER".equalsIgnoreCase(filter.path("filterType").asText(""))) {
                                        BigDecimal ts = parseDecimal(filter.path("tickSize").asText("0"));
                                        if (ts.compareTo(BigDecimal.ZERO) > 0) {
                                            tickSizeCache.put(envPrefix + ":" + itemSym.toUpperCase(), new TickSizeEntry(ts, now));
                                        }
                                        break;
                                    }
                                }
                            }
                        }
                        TickSizeEntry refreshed = tickSizeCache.get(cacheKey);
                        if (refreshed != null) {
                            return refreshed.tickSize();
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("币安获取 exchangeInfo tickSize 失败 {}: {}", upperSym, e.getMessage());
        }
        return cached != null ? cached.tickSize() : null;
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

    private String resolveBaseUrl(ExchangeAccount acc) {
        return Integer.valueOf(1).equals(acc.getIsTestnet()) ? testnetUrl : mainnetUrl;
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
