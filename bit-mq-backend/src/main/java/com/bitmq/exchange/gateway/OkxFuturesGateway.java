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
import java.util.List;
import java.util.Objects;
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

    String restBaseUrl = REST_BASE_URL;

    private record InstrumentMeta(BigDecimal ctVal, BigDecimal lotSz, BigDecimal minSz) {
    }

    private final LiveBalanceCache balanceCache = new LiveBalanceCache();
    private final ConcurrentHashMap<String, String> symbolMarginMode = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, InstrumentMeta> instrumentCache = new ConcurrentHashMap<>();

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
                        InstrumentMeta meta = resolveInstrumentMeta(instId);
                        BigDecimal coinQty = (meta != null && meta.ctVal().compareTo(BigDecimal.ZERO) > 0)
                                ? posAmt.abs().multiply(meta.ctVal())
                                : posAmt.abs();

                        result.add(ExchangePositionInfo.builder()
                                .exchangeType("OKX")
                                .symbol(instId)
                                .side(side)
                                .entryPrice(parseDecimal(item.path("avgPx").asText("0")))
                                .markPrice(parseDecimal(item.path("markPx").asText("0")))
                                .quantity(coinQty)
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
            String tdMode = symbolMarginMode.getOrDefault(instId, "isolated");
            BigDecimal contractSz = convertCoinQtyToContracts(instId, param.getQuantity());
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

            String jsonBody = objectMapper.writeValueAsString(payload);
            Request request = buildSignedRequest(acc, "POST", path, jsonBody);

            try (Response response = httpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("OKX 下单 HTTP 失败: status={}, body={}", response.code(), respBody);
                    return ExchangeOrderResult.builder().success(false).errorMessage("HTTP " + response.code() + ": " + respBody).build();
                }
                JsonNode node = objectMapper.readTree(respBody);
                if ("0".equals(node.path("code").asText())) {
                    JsonNode dataArr = node.path("data");
                    JsonNode dataItem = dataArr.isArray() && !dataArr.isEmpty() ? dataArr.get(0) : objectMapper.createObjectNode();
                    String sCode = dataItem.path("sCode").asText("0");
                    if (!"0".equals(sCode)) {
                        String sMsg = dataItem.path("sMsg").asText("OKX 委托被拒");
                        log.warn("OKX 下单明细被拒: sCode={}, sMsg={}", sCode, sMsg);
                        return ExchangeOrderResult.builder().success(false).errorMessage(sMsg).build();
                    }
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

    private InstrumentMeta resolveInstrumentMeta(String instId) {
        InstrumentMeta cached = instrumentCache.get(instId);
        if (cached != null) {
            return cached;
        }
        try {
            Request request = new Request.Builder()
                    .url(restBaseUrl + "/api/v5/public/instruments?instType=SWAP&instId=" + instId)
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
                        if (ctVal.compareTo(BigDecimal.ZERO) > 0 && lotSz.compareTo(BigDecimal.ZERO) > 0) {
                            InstrumentMeta meta = new InstrumentMeta(ctVal, lotSz, minSz.compareTo(BigDecimal.ZERO) > 0 ? minSz : lotSz);
                            instrumentCache.put(instId, meta);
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
        if (coinQty == null || coinQty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        InstrumentMeta meta = resolveInstrumentMeta(instId);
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
