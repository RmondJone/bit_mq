package com.bitmq.exchange.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.model.ExchangeAlgoOrderInfo;
import com.bitmq.exchange.model.ExchangeOrderHistoryItem;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionHistoryItem;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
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
    private static final ZoneId CHINA_ZONE = ZoneId.of("Asia/Shanghai");
    private static final long POS_MODE_TTL_MS = 60_000L;
    private static final long SUPPORTED_INSTRUMENTS_TTL_MS = 5 * 60_000L;
    private static final int ORDER_EXECUTION_POLL_MAX_ATTEMPTS = 8;
    private static final long ORDER_EXECUTION_POLL_INTERVAL_MS = 250L;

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
                                .openTime(parseOkxMillis(item.path("cTime").asText("")))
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
                    OrderExecutionDetail detail = fetchOrderExecutionAndEnsureFilled(acc, instId, param.getSymbol(), ordId, isSimulated);
                    if (!detail.filled()) {
                        log.warn("OKX 订单未成交并已清理: instId={}, ordId={}, state={}, msg={}",
                                instId, ordId, detail.state(), detail.errorMessage());
                        return ExchangeOrderResult.builder()
                                .orderId(ordId)
                                .clientOrderId(clOrdId)
                                .symbol(param.getSymbol())
                                .status(detail.state() != null ? detail.state().toUpperCase() : "CANCELED")
                                .success(false)
                                .errorMessage(detail.errorMessage() != null ? detail.errorMessage() : "OKX 订单未能及时成交")
                                .build();
                    }
                    boolean slSynced = "OPEN".equalsIgnoreCase(param.getAction())
                            && alignedSlPrice != null && alignedSlPrice.compareTo(BigDecimal.ZERO) > 0;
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

    @Override
    public boolean cancelStopLossOrders(String symbol) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey()) || isEmpty(symbol)) {
            return false;
        }
        String instId = toOkxInstId(symbol);
        List<ExchangeAlgoOrderInfo> activeOrders = new ArrayList<>();
        fetchAlgoOrdersByType(acc, "conditional", instId).ifPresent(activeOrders::addAll);
        fetchAlgoOrdersByType(acc, "oco", instId).ifPresent(activeOrders::addAll);
        if (activeOrders.isEmpty()) {
            return true;
        }
        try {
            ArrayNode cancelItems = objectMapper.createArrayNode();
            for (ExchangeAlgoOrderInfo info : activeOrders) {
                if (!isEmpty(info.getAlgoId())) {
                    ObjectNode item = objectMapper.createObjectNode();
                    item.put("algoId", info.getAlgoId());
                    item.put("instId", instId);
                    cancelItems.add(item);
                }
            }
            if (cancelItems.isEmpty()) {
                return true;
            }
            Request req = buildSignedRequest(acc, "POST", "/api/v5/trade/cancel-algos", objectMapper.writeValueAsString(cancelItems));
            try (Response resp = httpClient.newCall(req).execute()) {
                String respBody = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    log.warn("OKX 撤销止损条件单 HTTP 失败: instId={}, status={}, body={}", instId, resp.code(), respBody);
                    return false;
                }
                JsonNode root = objectMapper.readTree(respBody);
                boolean ok = "0".equals(root.path("code").asText());
                if (ok) {
                    log.info("【OKX 实盘】清理 {} 止损条件单完成 (共 {} 笔)", instId, cancelItems.size());
                }
                return ok;
            }
        } catch (Exception e) {
            log.warn("OKX 撤销止损条件单异常: instId={}, err={}", instId, e.getMessage());
            return false;
        }
    }

    @Override
    public ExchangeOrderResult replaceStopLossOrder(String symbol, String positionSide, BigDecimal quantity, BigDecimal stopLossPrice) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return ExchangeOrderResult.builder().success(false).errorMessage("OKX 账户凭证未配置").build();
        }
        if (isEmpty(symbol) || stopLossPrice == null || stopLossPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损触发价格无效").build();
        }
        boolean isSimulated = isSimulatedTrading(acc);
        String instId = toOkxInstId(symbol);
        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
        BigDecimal tickSz = meta != null ? meta.tickSz() : null;
        BigDecimal alignedSlPrice = ExchangePriceUtils.alignStopLossPrice(stopLossPrice, tickSz, positionSide);
        if (alignedSlPrice == null || alignedSlPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损价精度对齐失败").build();
        }

        BigDecimal contractSz = convertCoinQtyToContracts(instId, quantity, isSimulated);
        if (contractSz.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("止损换算合约张数无效").build();
        }

        cancelStopLossOrders(symbol);

        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("instId", instId);
            payload.put("tdMode", resolveOrderTdMode(instId, null));
            payload.put("side", "LONG".equalsIgnoreCase(positionSide) ? "sell" : "buy");
            payload.put("ordType", "conditional");
            payload.put("sz", contractSz.toPlainString());
            payload.put("slTriggerPx", alignedSlPrice.toPlainString());
            payload.put("slOrdPx", "-1");
            payload.put("slTriggerPxType", "mark");
            String posMode = resolvePosMode(acc);
            if ("long_short_mode".equalsIgnoreCase(posMode)) {
                payload.put("posSide", "LONG".equalsIgnoreCase(positionSide) ? "long" : "short");
            } else {
                payload.put("reduceOnly", true);
            }

            Request req = buildSignedRequest(acc, "POST", "/api/v5/trade/order-algo", objectMapper.writeValueAsString(payload));
            try (Response resp = httpClient.newCall(req).execute()) {
                String respBody = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return ExchangeOrderResult.builder().success(false).errorMessage("HTTP " + resp.code() + ": " + respBody).build();
                }
                JsonNode root = objectMapper.readTree(respBody);
                JsonNode dataArr = root.path("data");
                JsonNode dataItem = dataArr.isArray() && !dataArr.isEmpty() ? dataArr.get(0) : objectMapper.createObjectNode();
                if ("0".equals(root.path("code").asText()) && "0".equals(dataItem.path("sCode").asText("0"))) {
                    String algoId = dataItem.path("algoId").asText();
                    log.info("【OKX 实盘】重挂止损条件单成功: instId={}, slTriggerPx={}, algoId={}",
                            instId, alignedSlPrice.toPlainString(), algoId);
                    return ExchangeOrderResult.builder()
                            .symbol(symbol)
                            .stopLossPrice(alignedSlPrice)
                            .stopLossOrderId(algoId)
                            .stopLossSynced(true)
                            .success(true)
                            .build();
                }
                String err = dataItem.path("sMsg").asText(root.path("msg").asText("OKX 条件单设置被拒"));
                log.warn("【OKX 实盘】重挂止损条件单被拒: instId={}, slTriggerPx={}, err={}", instId, alignedSlPrice, err);
                return ExchangeOrderResult.builder().success(false).errorMessage(err).build();
            }
        } catch (Exception e) {
            log.warn("OKX 重挂止损条件单异常: instId={}, err={}", instId, e.getMessage());
            return ExchangeOrderResult.builder().success(false).errorMessage(e.getMessage()).build();
        }
    }

    @Override
    public Optional<List<ExchangeAlgoOrderInfo>> fetchActiveStopLossOrders() {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return Optional.empty();
        }
        List<ExchangeAlgoOrderInfo> result = new ArrayList<>();
        Optional<List<ExchangeAlgoOrderInfo>> condOpt = fetchAlgoOrdersByType(acc, "conditional", null);
        if (condOpt.isEmpty()) {
            return Optional.empty();
        }
        result.addAll(condOpt.get());
        fetchAlgoOrdersByType(acc, "oco", null).ifPresent(result::addAll);
        return Optional.of(result);
    }

    @Override
    public Optional<List<ExchangeOrderHistoryItem>> fetchPendingOrders() {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return Optional.empty();
        }
        return fetchOrdersFromPath(acc, "/api/v5/trade/orders-pending?instType=SWAP");
    }

    @Override
    public Optional<List<ExchangeOrderHistoryItem>> fetchRecentOrderHistory(int limit) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return Optional.empty();
        }
        int safeLimit = Math.max(1, Math.min(100, limit));
        return fetchOrdersFromPath(acc, "/api/v5/trade/orders-history?instType=SWAP&limit=" + safeLimit);
    }

    @Override
    public Optional<List<ExchangePositionHistoryItem>> fetchRecentPositionHistory(int limit) {
        ExchangeAccount acc = getAccount();
        if (acc == null || isEmpty(acc.getApiKey())) {
            return Optional.empty();
        }
        boolean isSimulated = isSimulatedTrading(acc);
        int safeLimit = Math.max(1, Math.min(100, limit));
        String path = "/api/v5/account/positions-history?instType=SWAP&limit=" + safeLimit;
        try {
            Request req = buildSignedRequest(acc, "GET", path, null);
            try (Response resp = httpClient.newCall(req).execute()) {
                String respBody = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    log.warn("OKX 获取历史仓位 HTTP 失败: status={}, body={}", resp.code(), respBody);
                    return Optional.empty();
                }
                JsonNode root = objectMapper.readTree(respBody);
                if (!"0".equals(root.path("code").asText())) {
                    log.warn("OKX 获取历史仓位业务错误: code={}, msg={}", root.path("code").asText(), root.path("msg").asText());
                    return Optional.empty();
                }
                List<ExchangePositionHistoryItem> list = new ArrayList<>();
                for (JsonNode item : root.path("data")) {
                    String instId = item.path("instId").asText("");
                    if (instId.isEmpty()) {
                        continue;
                    }
                    InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
                    BigDecimal closeContracts = parseDecimal(item.path("closeTotalPos").asText("0"));
                    BigDecimal closeCoinQty = contractsToCoinQty(meta, closeContracts);
                    BigDecimal okxFee = parseDecimal(item.path("fee").asText("0")).abs();
                    // OKX positions-history 中 fundingFee 正数表示补贴收入、负数表示资金费支出；本系统约定正数为支出
                    BigDecimal okxFunding = parseDecimal(item.path("fundingFee").asText("0")).negate();
                    BigDecimal grossPnl = parseDecimal(item.path("pnl").asText("0"));
                    BigDecimal netRealized = parseDecimal(item.path("realizedPnl").asText("0"));
                    BigDecimal pnlRatio = parseDecimal(item.path("pnlRatio").asText("0"));
                    String dir = item.path("direction").asText("");
                    String side = "short".equalsIgnoreCase(dir) ? "SHORT" : "LONG";

                    list.add(ExchangePositionHistoryItem.builder()
                            .exchangeType("OKX")
                            .symbol(normalizeInstIdToSymbol(instId))
                            .side(side)
                            .openAvgPrice(parseDecimal(item.path("openAvgPx").asText("0")))
                            .closeAvgPrice(parseDecimal(item.path("closeAvgPx").asText("0")))
                            .closeQuantity(closeCoinQty)
                            .leverage(parseDecimal(item.path("lever").asText("5")).intValue())
                            .totalFee(okxFee)
                            .fundingFee(okxFunding)
                            .grossPnl(grossPnl)
                            .pnlRatio(pnlRatio)
                            .netRealizedPnl(netRealized)
                            .openTime(parseOkxMillis(item.path("cTime").asText("")))
                            .closeTime(parseOkxMillis(item.path("uTime").asText("")))
                            .build());
                }
                return Optional.of(list);
            }
        } catch (Exception e) {
            log.warn("OKX 获取历史仓位异常: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<List<ExchangeAlgoOrderInfo>> fetchAlgoOrdersByType(ExchangeAccount acc, String ordType, String instIdFilter) {
        boolean isSimulated = isSimulatedTrading(acc);
        StringBuilder path = new StringBuilder("/api/v5/trade/orders-algo-pending?instType=SWAP&ordType=").append(ordType);
        if (!isEmpty(instIdFilter)) {
            path.append("&instId=").append(instIdFilter);
        }
        try {
            Request req = buildSignedRequest(acc, "GET", path.toString(), null);
            try (Response resp = httpClient.newCall(req).execute()) {
                String respBody = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return Optional.empty();
                }
                JsonNode root = objectMapper.readTree(respBody);
                if (!"0".equals(root.path("code").asText())) {
                    return Optional.empty();
                }
                List<ExchangeAlgoOrderInfo> list = new ArrayList<>();
                for (JsonNode item : root.path("data")) {
                    String instId = item.path("instId").asText("");
                    if (instId.isEmpty()) {
                        continue;
                    }
                    BigDecimal slPx = parseDecimal(item.path("slTriggerPx").asText("0"));
                    if (slPx.compareTo(BigDecimal.ZERO) <= 0) {
                        continue;
                    }
                    String rawPosSide = item.path("posSide").asText("");
                    String side = item.path("side").asText("");
                    String posSide = "long".equalsIgnoreCase(rawPosSide) || "short".equalsIgnoreCase(rawPosSide)
                            ? rawPosSide.toUpperCase()
                            : ("sell".equalsIgnoreCase(side) ? "LONG" : "SHORT");
                    InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
                    BigDecimal sz = contractsToCoinQty(meta, parseDecimal(item.path("sz").asText("0")));

                    list.add(ExchangeAlgoOrderInfo.builder()
                            .exchangeType("OKX")
                            .symbol(normalizeInstIdToSymbol(instId))
                            .algoId(item.path("algoId").asText(""))
                            .positionSide(posSide)
                            .quantity(sz)
                            .stopLossPrice(slPx)
                            .state(item.path("state").asText("live"))
                            .build());
                }
                return Optional.of(list);
            }
        } catch (Exception e) {
            log.warn("OKX 获取策略委托单异常: ordType={}, err={}", ordType, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<List<ExchangeOrderHistoryItem>> fetchOrdersFromPath(ExchangeAccount acc, String path) {
        boolean isSimulated = isSimulatedTrading(acc);
        try {
            Request req = buildSignedRequest(acc, "GET", path, null);
            try (Response resp = httpClient.newCall(req).execute()) {
                String respBody = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    log.warn("OKX 获取订单列表 HTTP 失败: path={}, status={}, body={}", path, resp.code(), respBody);
                    return Optional.empty();
                }
                JsonNode root = objectMapper.readTree(respBody);
                if (!"0".equals(root.path("code").asText())) {
                    log.warn("OKX 获取订单列表业务错误: path={}, code={}, msg={}", path, root.path("code").asText(), root.path("msg").asText());
                    return Optional.empty();
                }
                List<ExchangeOrderHistoryItem> list = new ArrayList<>();
                for (JsonNode item : root.path("data")) {
                    String instId = item.path("instId").asText("");
                    if (instId.isEmpty()) {
                        continue;
                    }
                    InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
                    BigDecimal rawSz = parseDecimal(item.path("sz").asText("0"));
                    BigDecimal rawAccFillSz = parseDecimal(item.path("accFillSz").asText("0"));
                    String stateRaw = item.path("state").asText("").toUpperCase();
                    String mappedStatus = switch (stateRaw) {
                        case "FILLED" -> "FILLED";
                        case "PARTIALLY_FILLED" -> "PARTIALLY_FILLED";
                        case "CANCELED", "MMP_CANCELED" -> "CANCELED";
                        default -> "LIVE";
                    };
                    list.add(ExchangeOrderHistoryItem.builder()
                            .exchangeType("OKX")
                            .symbol(normalizeInstIdToSymbol(instId))
                            .orderId(item.path("ordId").asText(""))
                            .clientOrderId(item.path("clOrdId").asText(""))
                            .side(item.path("side").asText("").toUpperCase())
                            .positionSide(item.path("posSide").asText("").toUpperCase())
                            .orderType(item.path("ordType").asText("").toUpperCase())
                            .reduceOnly("true".equalsIgnoreCase(item.path("reduceOnly").asText("")))
                            .avgPrice(parseDecimal(item.path("avgPx").asText("0")))
                            .quantity(contractsToCoinQty(meta, rawSz))
                            .filledQuantity(contractsToCoinQty(meta, rawAccFillSz))
                            .fee(parseDecimal(item.path("fee").asText("0")).abs())
                            .realizedPnl(parseDecimal(item.path("pnl").asText("0")))
                            .status(mappedStatus)
                            .updateTime(parseOkxMillis(item.path("uTime").asText("")))
                            .build());
                }
                return Optional.of(list);
            }
        } catch (Exception e) {
            log.warn("OKX 获取订单列表异常: path={}, err={}", path, e.getMessage());
            return Optional.empty();
        }
    }

    private String normalizeInstIdToSymbol(String instId) {
        if (instId == null) {
            return "";
        }
        String upper = instId.trim().toUpperCase();
        if (upper.endsWith("-USDT-SWAP")) {
            return upper.substring(0, upper.length() - "-USDT-SWAP".length()) + "USDT";
        }
        if (upper.endsWith("-USDT")) {
            return upper.substring(0, upper.length() - "-USDT".length()) + "USDT";
        }
        return upper.replace("-", "");
    }

    private LocalDateTime parseOkxMillis(String millisStr) {
        if (isEmpty(millisStr)) {
            return null;
        }
        try {
            long ms = Long.parseLong(millisStr.trim());
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), CHINA_ZONE);
        } catch (Exception e) {
            return null;
        }
    }

    private record OrderExecutionDetail(
            boolean filled,
            String state,
            BigDecimal avgPrice,
            BigDecimal executedQty,
            BigDecimal cumQuote,
            BigDecimal fee,
            BigDecimal realizedPnl,
            String attachAlgoId,
            String errorMessage
    ) {
    }

    private OrderExecutionDetail fetchOrderExecutionAndEnsureFilled(
            ExchangeAccount acc,
            String instId,
            String symbol,
            String ordId,
            boolean isSimulated
    ) {
        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
        if (isEmpty(ordId)) {
            return new OrderExecutionDetail(false, "REJECTED", null, BigDecimal.ZERO, null, null, null, null, "订单ID为空");
        }
        JsonNode latestItem = null;
        for (int attempt = 0; attempt < ORDER_EXECUTION_POLL_MAX_ATTEMPTS; attempt++) {
            latestItem = querySingleOrderNode(acc, instId, ordId);
            if (latestItem != null) {
                String state = latestItem.path("state").asText("");
                BigDecimal accFillSz = parseDecimal(latestItem.path("accFillSz").asText("0"));
                BigDecimal avgPx = parseDecimal(latestItem.path("avgPx").asText("0"));
                if ("filled".equalsIgnoreCase(state) && accFillSz.compareTo(BigDecimal.ZERO) > 0 && avgPx.compareTo(BigDecimal.ZERO) > 0) {
                    return buildFilledDetail(meta, latestItem);
                }
                if ("canceled".equalsIgnoreCase(state) || "mmp_canceled".equalsIgnoreCase(state)) {
                    break;
                }
            }
            if (attempt < ORDER_EXECUTION_POLL_MAX_ATTEMPTS - 1) {
                try {
                    Thread.sleep(ORDER_EXECUTION_POLL_INTERVAL_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        // 单笔订单查询全程失败（API 超时/限流/网络异常）：绝不能据此判定未成交，也不能贸然撤单，
        // 必须改用历史订单与成交流水做交叉确认，避免交易所已成交而本地误判失败形成孤儿仓
        if (latestItem == null) {
            OrderExecutionDetail crossConfirmed = crossConfirmOrderFilled(acc, instId, ordId, isSimulated);
            if (crossConfirmed != null) {
                return crossConfirmed;
            }
            log.warn("OKX 订单状态持续查询失败，判定为状态未知并交由对账确认: instId={}, ordId={}", instId, ordId);
            return new OrderExecutionDetail(false, "UNKNOWN", null, BigDecimal.ZERO, null, null, null, null,
                    "订单状态查询失败，暂无法确认是否成交");
        }

        // 若 2 秒轮询结束仍处于 live / partially_filled，先撤单再做最终成交确认，避免卡单长期挂起冻结资金或延后成交
        String currentState = latestItem.path("state").asText("");
        if ("live".equalsIgnoreCase(currentState) || "partially_filled".equalsIgnoreCase(currentState)) {
            cancelOrder(symbol, ordId);
            try {
                Thread.sleep(150L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            JsonNode afterCancel = querySingleOrderNode(acc, instId, ordId);
            if (afterCancel != null) {
                latestItem = afterCancel;
            }
        }

        BigDecimal accFillSz = parseDecimal(latestItem.path("accFillSz").asText("0"));
        BigDecimal avgPx = parseDecimal(latestItem.path("avgPx").asText("0"));
        if (accFillSz.compareTo(BigDecimal.ZERO) > 0 && avgPx.compareTo(BigDecimal.ZERO) > 0) {
            return buildFilledDetail(meta, latestItem);
        }

        // 撤单/判定未成交前再做一次交叉确认，覆盖「撤单瞬间已成交」与「查询结果滞后」两种竞态
        OrderExecutionDetail crossConfirmed = crossConfirmOrderFilled(acc, instId, ordId, isSimulated);
        if (crossConfirmed != null) {
            return crossConfirmed;
        }

        String finalState = latestItem.path("state").asText("canceled");
        return new OrderExecutionDetail(false, finalState, null, BigDecimal.ZERO, null, null, null, null,
                "市价单在等待窗口内未成交，已自动撤单 (state=" + finalState + ")");
    }

    /**
     * 单笔订单查询不可用时，通过历史订单与成交流水交叉确认是否已成交。
     * 返回 null 表示仍无法确认，调用方必须按「状态未知」处理，绝不能按「未成交」处理。
     */
    private OrderExecutionDetail crossConfirmOrderFilled(
            ExchangeAccount acc,
            String instId,
            String ordId,
            boolean isSimulated
    ) {
        InstrumentMeta meta = resolveInstrumentMeta(instId, isSimulated);
        JsonNode historyItem = queryOrderNodeFromPath(acc,
                "/api/v5/trade/orders-history?instType=SWAP&instId=" + instId + "&ordId=" + ordId);
        if (historyItem != null) {
            BigDecimal accFillSz = parseDecimal(historyItem.path("accFillSz").asText("0"));
            BigDecimal avgPx = parseDecimal(historyItem.path("avgPx").asText("0"));
            if (accFillSz.compareTo(BigDecimal.ZERO) > 0 && avgPx.compareTo(BigDecimal.ZERO) > 0) {
                log.info("OKX 订单经历史订单交叉确认已成交: instId={}, ordId={}, avgPx={}", instId, ordId, avgPx);
                return buildFilledDetail(meta, historyItem);
            }
        }
        return buildDetailFromFills(acc, instId, ordId, meta);
    }

    private JsonNode queryOrderNodeFromPath(ExchangeAccount acc, String path) {
        try {
            Request req = buildSignedRequest(acc, "GET", path, null);
            try (Response resp = httpClient.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JsonNode root = objectMapper.readTree(resp.body().string());
                    if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                        return root.path("data").get(0);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("OKX 交叉确认订单查询失败: path={}, err={}", path, e.getMessage());
        }
        return null;
    }

    /**
     * 以成交流水（/trade/fills）汇总成交均价、数量与手续费，作为订单状态查询失败时的兜底确认
     */
    private OrderExecutionDetail buildDetailFromFills(
            ExchangeAccount acc,
            String instId,
            String ordId,
            InstrumentMeta meta
    ) {
        String path = "/api/v5/trade/fills?instType=SWAP&instId=" + instId + "&ordId=" + ordId;
        try {
            Request req = buildSignedRequest(acc, "GET", path, null);
            try (Response resp = httpClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    return null;
                }
                JsonNode root = objectMapper.readTree(resp.body().string());
                if (!"0".equals(root.path("code").asText()) || !root.path("data").isArray()) {
                    return null;
                }
                BigDecimal totalContracts = BigDecimal.ZERO;
                BigDecimal notional = BigDecimal.ZERO;
                BigDecimal totalFee = BigDecimal.ZERO;
                for (JsonNode fill : root.path("data")) {
                    BigDecimal fillSz = parseDecimal(fill.path("fillSz").asText("0"));
                    BigDecimal fillPx = parseDecimal(fill.path("fillPx").asText("0"));
                    if (fillSz.compareTo(BigDecimal.ZERO) <= 0 || fillPx.compareTo(BigDecimal.ZERO) <= 0) {
                        continue;
                    }
                    totalContracts = totalContracts.add(fillSz);
                    notional = notional.add(fillSz.multiply(fillPx));
                    totalFee = totalFee.add(parseDecimal(fill.path("fee").asText("0")).abs());
                }
                if (totalContracts.compareTo(BigDecimal.ZERO) <= 0) {
                    return null;
                }
                BigDecimal avgPx = notional.divide(totalContracts, 8, RoundingMode.HALF_UP);
                BigDecimal executedQty = contractsToCoinQty(meta, totalContracts);
                BigDecimal cumQuote = avgPx.multiply(executedQty).setScale(4, RoundingMode.HALF_UP);
                BigDecimal validFee = totalFee.compareTo(BigDecimal.ZERO) > 0 ? totalFee : null;
                log.info("OKX 订单经成交流水交叉确认已成交: instId={}, ordId={}, avgPx={}, qty={}",
                        instId, ordId, avgPx, executedQty);
                return new OrderExecutionDetail(true, "filled", avgPx, executedQty, cumQuote, validFee, null, null, null);
            }
        } catch (Exception e) {
            log.debug("OKX 成交流水交叉确认失败: instId={}, ordId={}, err={}", instId, ordId, e.getMessage());
            return null;
        }
    }

    private JsonNode querySingleOrderNode(ExchangeAccount acc, String instId, String ordId) {
        String queryPath = "/api/v5/trade/order?instId=" + instId + "&ordId=" + ordId;
        try {
            Request req = buildSignedRequest(acc, "GET", queryPath, null);
            try (Response resp = httpClient.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JsonNode root = objectMapper.readTree(resp.body().string());
                    if ("0".equals(root.path("code").asText()) && root.path("data").isArray() && !root.path("data").isEmpty()) {
                        return root.path("data").get(0);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("OKX 查询单笔订单详情失败: instId={}, ordId={}, err={}", instId, ordId, e.getMessage());
        }
        return null;
    }

    private OrderExecutionDetail buildFilledDetail(InstrumentMeta meta, JsonNode item) {
        BigDecimal accFillSz = parseDecimal(item.path("accFillSz").asText("0"));
        BigDecimal avgPx = parseDecimal(item.path("avgPx").asText("0"));
        BigDecimal executedQty = contractsToCoinQty(meta, accFillSz);
        BigDecimal validAvgPx = avgPx.compareTo(BigDecimal.ZERO) > 0 ? avgPx : null;
        BigDecimal cumQuote = (validAvgPx != null && executedQty != null && executedQty.compareTo(BigDecimal.ZERO) > 0)
                ? validAvgPx.multiply(executedQty).setScale(4, RoundingMode.HALF_UP)
                : null;
        BigDecimal rawFee = parseDecimal(item.path("fee").asText("0"));
        BigDecimal validFee = rawFee.compareTo(BigDecimal.ZERO) != 0 ? rawFee.abs() : null;
        String pnlStr = item.path("pnl").asText("");
        BigDecimal parsedPnl = !pnlStr.isEmpty() ? parseDecimal(pnlStr) : null;
        // OKX 若返回 pnl="0" (如开仓或尚未清算)，交由上层按开平价差兜底计算，避免误把亏损单记为 0
        BigDecimal realizedPnl = (parsedPnl != null && parsedPnl.compareTo(BigDecimal.ZERO) != 0) ? parsedPnl : null;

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
        return new OrderExecutionDetail(true, item.path("state").asText("filled"),
                validAvgPx, executedQty, cumQuote, validFee, realizedPnl, attachAlgoId, null);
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
