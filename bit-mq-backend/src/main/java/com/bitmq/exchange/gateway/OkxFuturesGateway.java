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
import com.fasterxml.jackson.databind.node.ArrayNode;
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
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service("okxFuturesGateway")
@RequiredArgsConstructor
public class OkxFuturesGateway implements ExchangeGateway {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ObjectMapper objectMapper;

    private static final String REST_BASE_URL = "https://www.okx.com";
    private static final long POS_MODE_TTL_MS = 60_000L;
    private static final long SUPPORTED_INSTRUMENTS_TTL_MS = 5 * 60_000L;

    String restBaseUrl = REST_BASE_URL;

    private record InstrumentMeta(BigDecimal ctVal, BigDecimal lotSz, BigDecimal minSz, BigDecimal tickSz) {
    }

    private record SupportedInstrumentsEntry(Set<String> instIds, long fetchedAtMs) {
    }

    private final LiveBalanceCache balanceCache = new LiveBalanceCache();
    private final ConcurrentHashMap<String, String> symbolMarginMode = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, InstrumentMeta> instrumentCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SupportedInstrumentsEntry> supportedInstIdsCache = new ConcurrentHashMap<>();

    private volatile String cachedPosMode;
    private volatile String cachedPosModeKey;
    private volatile long cachedPosModeTimeMs;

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
            String path = "/api/v5/account/positions?instType=SWAP";
            Request request = buildSignedRequest(acc, "GET", path, null);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 获取持仓 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return Optional.empty();
                }
                JsonNode node = objectMapper.readTree(respBody);
                if (!"0".equals(node.path("code").asText())) {
                    log.warn("OKX 获取持仓业务错误: code={}, msg={}", node.path("code").asText(), node.path("msg").asText());
                    return Optional.empty();
                }
                JsonNode data = node.path("data");
                boolean isSimulated = isSimulatedTrading(acc);
                for (JsonNode item : data) {
                    BigDecimal posAmt = parseDecimal(item.path("pos").asText("0"));
                    if (posAmt.compareTo(BigDecimal.ZERO) != 0) {
                        String rawPosSide = item.path("posSide").asText("");
                        String side;
                        if ("long".equalsIgnoreCase(rawPosSide)) {
                            side = "LONG";
                        } else if ("short".equalsIgnoreCase(rawPosSide)) {
                            side = "SHORT";
                        } else {
                            // net 单向持仓模式下 pos > 0 为多单，pos < 0 为空单
                            side = posAmt.compareTo(BigDecimal.ZERO) > 0 ? "LONG" : "SHORT";
                        }
                        String instId = item.path("instId").asText();
                        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
                        BigDecimal coinQty = (meta != null && meta.ctVal().compareTo(BigDecimal.ZERO) > 0)
                                ? posAmt.abs().multiply(meta.ctVal())
                                : posAmt.abs();

                        String rawMgnMode = item.path("mgnMode").asText("");
                        if (!rawMgnMode.isEmpty()) {
                            symbolMarginMode.put(instId, rawMgnMode.toLowerCase());
                        }
                        String normalizedMarginMode = "cross".equalsIgnoreCase(rawMgnMode) ? "CROSS" : "ISOLATED";

                        // 逐仓模式占用保证金在 margin 字段；全仓模式 margin 为空，需读取初始保证金 imr 字段
                        BigDecimal marginAmount = parseDecimal(item.path("margin").asText("0"));
                        if (marginAmount.compareTo(BigDecimal.ZERO) <= 0) {
                            marginAmount = parseDecimal(item.path("imr").asText("0"));
                        }

                        int lever = parseDecimal(item.path("lever").asText("5")).intValue();
                        if (lever <= 0) {
                            lever = 5;
                        }

                        result.add(ExchangePositionInfo.builder()
                                .exchangeType("OKX")
                                .symbol(instId)
                                .side(side)
                                .entryPrice(parseDecimal(item.path("avgPx").asText("0")))
                                .markPrice(parseDecimal(item.path("markPx").asText("0")))
                                .quantity(coinQty)
                                .marginAmount(marginAmount)
                                .leverage(lever)
                                .marginMode(normalizedMarginMode)
                                .liquidationPrice(parseDecimal(item.path("liqPx").asText("0")))
                                .unrealizedPnl(parseDecimal(item.path("upl").asText("0")))
                                .unrealizedPnlPct(parseDecimal(item.path("uplRatio").asText("0")))
                                .build());
                    }
                }
                return Optional.of(result);
            }
        } catch (Exception e) {
            log.warn("OKX 获取持仓异常: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public boolean isSymbolSupported(String symbol) {
        if (isEmpty(symbol)) {
            return false;
        }
        String instId = toOkxInstId(symbol.trim().toUpperCase());
        boolean isSimulated = isSimulatedTrading(getAccount());
        Set<String> supported = resolveSupportedInstIds(isSimulated);
        if (supported != null && !supported.isEmpty()) {
            return supported.contains(instId);
        }
        return true;
    }

    @Override
    public ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("OKX 账户凭证未配置").build();
        }
        boolean isSimulated = isSimulatedTrading(acc);
        try {
            String path = "/api/v5/trade/order";
            String instId = toOkxInstId(param.getSymbol());
            if (!isSymbolSupported(param.getSymbol())) {
                String msg = "OKX " + (isSimulated ? "模拟盘" : "实盘") + "不支持永续合约交易对: " + instId;
                log.warn(msg);
                return ExchangeOrderResult.builder().success(false).errorMessage(msg).build();
            }

            String side = param.getSide().toLowerCase();
            String tdMode = resolveOrderTdMode(instId, param.getMarginMode());
            BigDecimal contractSz = convertCoinQtyToContracts(instId, param.getQuantity(), isSimulated);
            if (contractSz.compareTo(BigDecimal.ZERO) <= 0) {
                return ExchangeOrderResult.builder().success(false).errorMessage("OKX 换算合约张数无效").build();
            }

            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("instId", instId);
            payload.put("tdMode", tdMode);
            payload.put("side", side);

            boolean isLimit = "LIMIT".equalsIgnoreCase(param.getOrderType()) && param.getPrice() != null;
            payload.put("ordType", isLimit ? "limit" : "market");
            if (isLimit) {
                payload.put("px", param.getPrice().toPlainString());
            }
            payload.put("sz", contractSz.toPlainString());

            String posMode = resolvePosMode(acc);
            if ("long_short_mode".equalsIgnoreCase(posMode)) {
                String targetPosSide = resolveOkxPosSide(param);
                payload.put("posSide", targetPosSide);
            } else if ("CLOSE".equalsIgnoreCase(param.getAction())) {
                payload.put("reduceOnly", true);
            }
            if (!isEmpty(param.getClientOrderId())) {
                payload.put("clOrdId", sanitizeOkxClOrdId(param.getClientOrderId()));
            }

            BigDecimal alignedSlPrice = null;
            if ("OPEN".equalsIgnoreCase(param.getAction())
                    && param.getStopLossPrice() != null
                    && param.getStopLossPrice().compareTo(BigDecimal.ZERO) > 0) {
                InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
                BigDecimal tickSz = meta != null ? meta.tickSz() : null;
                String slPosSide = !isEmpty(param.getPositionSide())
                        ? param.getPositionSide()
                        : ("BUY".equalsIgnoreCase(param.getSide()) ? "LONG" : "SHORT");
                alignedSlPrice = ExchangePriceUtils.alignStopLossPrice(param.getStopLossPrice(), tickSz, slPosSide);
                if (alignedSlPrice != null && alignedSlPrice.compareTo(BigDecimal.ZERO) > 0) {
                    ObjectNode slAlgo = objectMapper.createObjectNode();
                    slAlgo.put("slTriggerPx", alignedSlPrice.toPlainString());
                    slAlgo.put("slOrdPx", "-1");
                    slAlgo.put("slTriggerPxType", "mark");
                    if (!isEmpty(param.getClientOrderId())) {
                        slAlgo.put("attachAlgoClOrdId", sanitizeOkxClOrdId("SL" + param.getClientOrderId()));
                    }
                    ArrayNode attachAlgoOrds = objectMapper.createArrayNode();
                    attachAlgoOrds.add(slAlgo);
                    payload.set("attachAlgoOrds", attachAlgoOrds);
                }
            }

            String jsonBody = objectMapper.writeValueAsString(payload);
            Request request = buildSignedRequest(acc, "POST", path, jsonBody);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 下单 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return ExchangeOrderResult.builder().success(false).errorMessage("HTTP " + response.code() + ": " + respBody).build();
                }
                JsonNode node = objectMapper.readTree(respBody);
                JsonNode dataArr = node.path("data");
                JsonNode dataItem = dataArr.isArray() && !dataArr.isEmpty() ? dataArr.get(0) : objectMapper.createObjectNode();
                if ("0".equals(node.path("code").asText())) {
                    String sCode = dataItem.path("sCode").asText("0");
                    if (!"0".equals(sCode)) {
                        String sMsg = dataItem.path("sMsg").asText("OKX 委托被拒");
                        log.warn("OKX 下单明细被拒: instId={}, sCode={}, sMsg={}", instId, sCode, sMsg);
                        return ExchangeOrderResult.builder().success(false).errorMessage("[" + sCode + "] " + sMsg).build();
                    }
                    String ordId = dataItem.path("ordId").asText();
                    String clOrdId = dataItem.path("clOrdId").asText();
                    OrderExecutionDetail detail = fetchOrderExecution(acc, instId, ordId, contractSz, isSimulated);
                    boolean slSynced = alignedSlPrice != null && alignedSlPrice.compareTo(BigDecimal.ZERO) > 0;
                    if (slSynced) {
                        log.info("【OKX 实盘】开仓已附带止损设置: instId={}, slTriggerPx={}, attachAlgoId={}",
                                instId, alignedSlPrice.toPlainString(), detail.attachAlgoId());
                    }
                    return ExchangeOrderResult.builder()
                            .orderId(ordId)
                            .clientOrderId(clOrdId)
                            .symbol(param.getSymbol())
                            .avgPrice(detail.avgPrice())
                            .executedQty(detail.executedQty())
                            .cumQuote(detail.cumQuote())
                            .fee(detail.fee())
                            .realizedPnl(detail.realizedPnl())
                            .stopLossPrice(slSynced ? alignedSlPrice : null)
                            .stopLossOrderId(detail.attachAlgoId())
                            .stopLossSynced(slSynced)
                            .status("FILLED")
                            .success(true)
                            .build();
                } else {
                    String sCode = dataItem.path("sCode").asText("");
                    String sMsg = dataItem.path("sMsg").asText("");
                    String topMsg = node.path("msg").asText("OKX 下单被拒");
                    String detailMsg = !sMsg.isEmpty()
                            ? (!sCode.isEmpty() ? "[" + sCode + "] " + sMsg : sMsg)
                            : "[" + node.path("code").asText() + "] " + topMsg;
                    log.warn("OKX 下单失败: instId={}, error={}", instId, detailMsg);
                    return ExchangeOrderResult.builder().success(false).errorMessage(detailMsg).build();
                }
            }
        } catch (Exception e) {
            log.error("OKX 下单异常: {}", e.getMessage());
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
            payload.put("instId", toOkxInstId(symbol));
            payload.put("ordId", orderId);
            Request request = buildSignedRequest(acc, "POST", "/api/v5/trade/cancel-order", objectMapper.writeValueAsString(payload));
            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 撤单 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return false;
                }
                JsonNode node = objectMapper.readTree(respBody);
                return "0".equals(node.path("code").asText());
            }
        } catch (Exception e) {
            log.warn("OKX 撤单异常: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return false;
        }
        String instId = toOkxInstId(symbol);
        String tdMode = symbolMarginMode.getOrDefault(instId, "isolated");
        String posMode = resolvePosMode(acc);

        // 逐仓 + 双向持仓模式下，OKX 要求分别指定 long 和 short 的杠杆
        if ("isolated".equals(tdMode) && "long_short_mode".equalsIgnoreCase(posMode)) {
            boolean okLong = sendSetLeverage(acc, instId, leverage, tdMode, "long");
            boolean okShort = sendSetLeverage(acc, instId, leverage, tdMode, "short");
            return okLong && okShort;
        }
        return sendSetLeverage(acc, instId, leverage, tdMode, null);
    }

    @Override
    public boolean setMarginMode(String symbol, String marginMode) {
        // OKX V5 的全仓/逐仓在下单时通过 tdMode 参数指定
        String instId = toOkxInstId(symbol);
        String tdMode = ("CROSSED".equalsIgnoreCase(marginMode) || "CROSS".equalsIgnoreCase(marginMode))
                ? "cross"
                : "isolated";
        symbolMarginMode.put(instId, tdMode);
        return true;
    }

    @Override
    public BigDecimal getLatestPrice(String symbol) {
        try {
            String instId = toOkxInstId(symbol);
            Request request = new Request.Builder()
                    .url(restBaseUrl + "/api/v5/market/ticker?instId=" + instId)
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode node = objectMapper.readTree(response.body().string());
                    if ("0".equals(node.path("code").asText())) {
                        return parseDecimal(node.path("data").get(0).path("last").asText("0"));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private boolean sendSetLeverage(ExchangeAccount acc, String instId, int leverage, String mgnMode, String posSide) {
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("instId", instId);
            payload.put("lever", String.valueOf(leverage));
            payload.put("mgnMode", mgnMode);
            if (posSide != null) {
                payload.put("posSide", posSide);
            }
            Request request = buildSignedRequest(acc, "POST", "/api/v5/account/set-leverage", objectMapper.writeValueAsString(payload));
            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("【OKX 实盘】设置杠杆 HTTP 失败: instId={}, status={}, body={}", instId, response.code(), respBody);
                    return false;
                }
                JsonNode node = objectMapper.readTree(respBody);
                if ("0".equals(node.path("code").asText())) {
                    log.info("【OKX 实盘】同步杠杆成功: instId={}, leverage={}x, mgnMode={}, posSide={}", instId, leverage, mgnMode, posSide);
                    return true;
                }
                log.warn("【OKX 实盘】设置杠杆失败: instId={}, code={}, msg={}", instId, node.path("code").asText(), node.path("msg").asText());
            }
        } catch (Exception e) {
            log.warn("【OKX 实盘】设置杠杆异常: {}", e.getMessage());
        }
        return false;
    }

    private String resolvePosMode(ExchangeAccount acc) {
        String key = acc.getApiKey() + "|" + acc.getIsTestnet();
        long now = System.currentTimeMillis();
        if (cachedPosMode != null && Objects.equals(cachedPosModeKey, key) && (now - cachedPosModeTimeMs) < POS_MODE_TTL_MS) {
            return cachedPosMode;
        }
        try {
            Request request = buildSignedRequest(acc, "GET", "/api/v5/account/config", null);
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                        String posMode = root.path("data").get(0).path("posMode").asText("net_mode");
                        cachedPosMode = posMode;
                        cachedPosModeKey = key;
                        cachedPosModeTimeMs = now;
                        return posMode;
                    }
                }
            }
        } catch (Exception e) {
            log.debug("OKX 获取持仓模式降级为 net_mode: {}", e.getMessage());
        }
        return cachedPosMode != null ? cachedPosMode : "net_mode";
    }

    private boolean isSimulatedTrading(ExchangeAccount acc) {
        return acc != null && Integer.valueOf(1).equals(acc.getIsTestnet());
    }

    private String envCachePrefix(boolean isSimulated) {
        return isSimulated ? "SIM" : "LIVE";
    }

    private Set<String> resolveSupportedInstIds(boolean isSimulated) {
        String envKey = envCachePrefix(isSimulated);
        long now = System.currentTimeMillis();
        SupportedInstrumentsEntry cached = supportedInstIdsCache.get(envKey);
        if (cached != null && (now - cached.fetchedAtMs()) < SUPPORTED_INSTRUMENTS_TTL_MS) {
            return cached.instIds();
        }
        try {
            Request request = new Request.Builder()
                    .url(restBaseUrl + "/api/v5/public/instruments?instType=SWAP")
                    .addHeader("x-simulated-trading", isSimulated ? "1" : "0")
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if ("0".equals(root.path("code").asText()) && root.path("data").isArray()) {
                        Set<String> instIds = new HashSet<>();
                        for (JsonNode item : root.path("data")) {
                            String instId = item.path("instId").asText("");
                            String state = item.path("state").asText("live");
                            if (!instId.isEmpty() && "live".equalsIgnoreCase(state)) {
                                instIds.add(instId);
                                BigDecimal ctVal = parseDecimal(item.path("ctVal").asText("1"));
                                BigDecimal lotSz = parseDecimal(item.path("lotSz").asText("1"));
                                BigDecimal minSz = parseDecimal(item.path("minSz").asText("1"));
                                BigDecimal tickSz = parseDecimal(item.path("tickSz").asText("0"));
                                if (ctVal.compareTo(BigDecimal.ZERO) > 0 && lotSz.compareTo(BigDecimal.ZERO) > 0) {
                                    instrumentCache.put(envKey + ":" + instId,
                                            new InstrumentMeta(ctVal, lotSz, minSz.compareTo(BigDecimal.ZERO) > 0 ? minSz : lotSz, tickSz));
                                }
                            }
                        }
                        if (!instIds.isEmpty()) {
                            Set<String> immutableSet = Collections.unmodifiableSet(instIds);
                            supportedInstIdsCache.put(envKey, new SupportedInstrumentsEntry(immutableSet, now));
                            return immutableSet;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("OKX 获取支持合约清单失败 ({}): {}", envKey, e.getMessage());
        }
        return cached != null ? cached.instIds() : Collections.emptySet();
    }

    private InstrumentMeta resolveInstrumentMeta(String instId, boolean isSimulated) {
        String cacheKey = envCachePrefix(isSimulated) + ":" + instId;
        InstrumentMeta cached = instrumentCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        try {
            Request request = new Request.Builder()
                    .url(restBaseUrl + "/api/v5/public/instruments?instType=SWAP&instId=" + instId)
                    .addHeader("x-simulated-trading", isSimulated ? "1" : "0")
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                        JsonNode item = root.path("data").get(0);
                        BigDecimal ctVal = parseDecimal(item.path("ctVal").asText("1"));
                        BigDecimal lotSz = parseDecimal(item.path("lotSz").asText("1"));
                        BigDecimal minSz = parseDecimal(item.path("minSz").asText("1"));
                        BigDecimal tickSz = parseDecimal(item.path("tickSz").asText("0"));
                        if (ctVal.compareTo(BigDecimal.ZERO) > 0 && lotSz.compareTo(BigDecimal.ZERO) > 0) {
                            InstrumentMeta meta = new InstrumentMeta(ctVal, lotSz, minSz.compareTo(BigDecimal.ZERO) > 0 ? minSz : lotSz, tickSz);
                            instrumentCache.put(cacheKey, meta);
                            return meta;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("OKX 获取合约面值参数失败 {}: {}", instId, e.getMessage());
        }
        return null;
    }

    BigDecimal convertCoinQtyToContracts(String instId, BigDecimal coinQty) {
        return convertCoinQtyToContracts(instId, coinQty, isSimulatedTrading(getAccount()));
    }

    BigDecimal convertCoinQtyToContracts(String instId, BigDecimal coinQty, boolean isSimulated) {
        if (coinQty == null || coinQty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
        if (meta == null) {
            return coinQty;
        }
        BigDecimal rawContracts = coinQty.divide(meta.ctVal(), 8, RoundingMode.DOWN);
        BigDecimal steps = rawContracts.divideToIntegralValue(meta.lotSz());
        BigDecimal aligned = steps.multiply(meta.lotSz());
        if (aligned.compareTo(meta.minSz()) < 0) {
            aligned = meta.minSz();
        }
        return aligned.stripTrailingZeros();
    }

    private String resolveOrderTdMode(String instId, String requestedMarginMode) {
        if (!isEmpty(requestedMarginMode)) {
            String tdMode = ("CROSSED".equalsIgnoreCase(requestedMarginMode) || "CROSS".equalsIgnoreCase(requestedMarginMode))
                    ? "cross"
                    : "isolated";
            symbolMarginMode.put(instId, tdMode);
            return tdMode;
        }
        return symbolMarginMode.getOrDefault(instId, "isolated");
    }

    private record OrderExecutionDetail(
            BigDecimal avgPrice,
            BigDecimal executedQty,
            BigDecimal cumQuote,
            BigDecimal fee,
            BigDecimal realizedPnl,
            String attachAlgoId
    ) {
    }

    private OrderExecutionDetail fetchOrderExecution(
            ExchangeAccount acc,
            String instId,
            String ordId,
            BigDecimal fallbackContracts,
            boolean isSimulated
    ) {
        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
        BigDecimal fallbackQty = contractsToCoinQty(meta, fallbackContracts);
        if (isEmpty(ordId)) {
            return new OrderExecutionDetail(null, fallbackQty, null, null, null, null);
        }
        String queryPath = "/api/v5/trade/order?instId=" + instId + "&ordId=" + ordId;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Request req = buildSignedRequest(acc, "GET", queryPath, null);
                try (Response resp = httpClient.newCall(req).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        JsonNode root = objectMapper.readTree(resp.body().string());
                        if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                            JsonNode item = root.path("data").get(0);
                            String state = item.path("state").asText("");
                            BigDecimal avgPx = parseDecimal(item.path("avgPx").asText("0"));
                            BigDecimal accFillSz = parseDecimal(item.path("accFillSz").asText("0"));
                            if (("live".equalsIgnoreCase(state) || "partially_filled".equalsIgnoreCase(state))
                                    && avgPx.compareTo(BigDecimal.ZERO) <= 0
                                    && attempt < 2) {
                                Thread.sleep(150L);
                                continue;
                            }
                            BigDecimal executedQty = accFillSz.compareTo(BigDecimal.ZERO) > 0
                                    ? contractsToCoinQty(meta, accFillSz)
                                    : fallbackQty;
                            BigDecimal validAvgPx = avgPx.compareTo(BigDecimal.ZERO) > 0 ? avgPx : null;
                            BigDecimal cumQuote = (validAvgPx != null && executedQty != null && executedQty.compareTo(BigDecimal.ZERO) > 0)
                                    ? validAvgPx.multiply(executedQty).setScale(4, RoundingMode.HALF_UP)
                                    : null;
                            BigDecimal rawFee = parseDecimal(item.path("fee").asText("0"));
                            BigDecimal validFee = rawFee.compareTo(BigDecimal.ZERO) != 0 ? rawFee.abs() : null;
                            String pnlStr = item.path("pnl").asText("");
                            BigDecimal realizedPnl = !pnlStr.isEmpty() ? parseDecimal(pnlStr) : null;
                            String attachAlgoId = null;
                            JsonNode attachArr = item.path("attachAlgoOrds");
                            if (attachArr.isArray() && !attachArr.isEmpty()) {
                                String rawAttachId = attachArr.get(0).path("attachAlgoId").asText("");
                                if (rawAttachId.isEmpty()) {
                                    rawAttachId = attachArr.get(0).path("algoId").asText("");
                                }
                                if (!rawAttachId.isEmpty()) {
                                    attachAlgoId = rawAttachId;
                                }
                            }
                            return new OrderExecutionDetail(validAvgPx, executedQty, cumQuote, validFee, realizedPnl, attachAlgoId);
                        }
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.debug("OKX 查询成交详情失败: instId={}, ordId={}, err={}", instId, ordId, e.getMessage());
                break;
            }
            break;
        }
        return new OrderExecutionDetail(null, fallbackQty, null, null, null, null);
    }

    private BigDecimal contractsToCoinQty(InstrumentMeta meta, BigDecimal contracts) {
        if (contracts == null || contracts.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return (meta != null && meta.ctVal().compareTo(BigDecimal.ZERO) > 0)
                ? contracts.multiply(meta.ctVal()).stripTrailingZeros()
                : contracts.stripTrailingZeros();
    }

    private String resolveOkxPosSide(ExchangeOrderParam param) {
        if (!isEmpty(param.getPositionSide())) {
            return param.getPositionSide().toLowerCase();
        }
        if ("CLOSE".equalsIgnoreCase(param.getAction())) {
            return "BUY".equalsIgnoreCase(param.getSide()) ? "short" : "long";
        }
        return "BUY".equalsIgnoreCase(param.getSide()) ? "long" : "short";
    }

    private String sanitizeOkxClOrdId(String raw) {
        String cleaned = raw.replaceAll("[^A-Za-z0-9]", "");
        return cleaned.length() > 32 ? cleaned.substring(0, 32) : cleaned;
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
