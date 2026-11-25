package com.bitmq.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.dto.CheckExchangeConfigParamDto;
import com.bitmq.domain.dto.ExchangeAccountInfoDto;
import com.bitmq.domain.dto.ExchangeCheckResultResponseDto;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExchangeHealthCheckService {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ObjectMapper objectMapper;

    private static final String BINANCE_MAINNET = "https://fapi.binance.com";
    private static final String BINANCE_TESTNET = "https://testnet.binancefuture.com";
    private static final String OKX_BASE_URL = "https://www.okx.com";
    private static final String BYBIT_MAINNET = "https://api.bybit.com";
    private static final String BYBIT_TESTNET = "https://api-testnet.bybit.com";

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build();

    private record ResolvedCredentials(
            String exchangeType,
            String apiKey,
            String secretKey,
            String passphrase,
            int isTestnet,
            String accountLabel,
            ExchangeAccount savedAccount,
            boolean usingSavedKeys
    ) {
    }

    /**
     * 执行交易所 API 连通性握手测试，并同步拉取实时账户余额与用户信息
     */
    public ExchangeCheckResultResponseDto checkExchangeHealth(CheckExchangeConfigParamDto param) {
        String type = normalizeExchangeType(param.getExchangeType());
        if (!isSupportedExchange(type)) {
            return ExchangeCheckResultResponseDto.builder()
                    .available(false)
                    .exchangeType(type)
                    .environment("MAINNET")
                    .endpointUrl("")
                    .responseTimeMs(0L)
                    .message("不支持的交易所类型: " + type + "，目前仅支持 BINANCE、OKX、BYBIT")
                    .build();
        }

        ResolvedCredentials creds = resolveCredentials(type, param);
        String env = creds.isTestnet() == 1 ? "TESTNET" : "MAINNET";
        String endpointUrl = resolveEndpointUrl(type, creds.isTestnet());

        String missingMsg = validateCredentials(creds);
        if (missingMsg != null) {
            return ExchangeCheckResultResponseDto.builder()
                    .available(false)
                    .exchangeType(type)
                    .environment(env)
                    .endpointUrl(endpointUrl)
                    .responseTimeMs(0L)
                    .message(missingMsg)
                    .build();
        }

        long startMs = System.currentTimeMillis();
        try {
            ExchangeAccountInfoDto accountInfo = switch (type) {
                case "BINANCE" -> probeBinanceAccount(creds);
                case "OKX" -> probeOkxAccount(creds);
                case "BYBIT" -> probeBybitAccount(creds);
                default -> throw new IllegalArgumentException("Unsupported exchange: " + type);
            };
            long elapsed = System.currentTimeMillis() - startMs;

            // 若当前使用已落库凭证查询成功，同步刷新数据库中的最新缓存余额
            syncSavedBalanceIfApplicable(creds, accountInfo);

            String successMsg = String.format(
                    "%s (%s) API 连通性测试通过！往返耗时 %dms，总权益 %s USDT / 可用 %s USDT。",
                    type,
                    creds.isTestnet() == 1 ? "测试网" : "主网",
                    elapsed,
                    formatAmount(accountInfo.getTotalEquityUsdt()),
                    formatAmount(accountInfo.getAvailableBalanceUsdt())
            );

            return ExchangeCheckResultResponseDto.builder()
                    .available(true)
                    .exchangeType(type)
                    .environment(env)
                    .endpointUrl(endpointUrl)
                    .responseTimeMs(elapsed)
                    .message(successMsg)
                    .accountInfo(accountInfo)
                    .build();
        } catch (SocketTimeoutException e) {
            long elapsed = System.currentTimeMillis() - startMs;
            return buildFailureResult(type, env, endpointUrl, elapsed,
                    "请求 " + endpointUrl + " 超时 (12s)，请检查本地网络代理或交易所连通性");
        } catch (UnknownHostException | ConnectException e) {
            long elapsed = System.currentTimeMillis() - startMs;
            return buildFailureResult(type, env, endpointUrl, elapsed,
                    "无法连接至交易所服务器 (" + endpointUrl + "): " + e.getMessage());
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - startMs;
            log.warn("交易所连通性检测失败: exchange={}, env={}, error={}", type, env, e.getMessage());
            return buildFailureResult(type, env, endpointUrl, elapsed, e.getMessage());
        }
    }

    /**
     * 单独查询实时账户余额与用户信息 (对齐大模型 check-quota 语义)
     */
    public ExchangeAccountInfoDto queryExchangeAccountInfo(CheckExchangeConfigParamDto param) {
        String type = normalizeExchangeType(param.getExchangeType());
        if (!isSupportedExchange(type)) {
            return ExchangeAccountInfoDto.builder()
                    .querySuccess(false)
                    .exchangeType(type)
                    .message("不支持的交易所类型: " + type)
                    .build();
        }

        ResolvedCredentials creds = resolveCredentials(type, param);
        String env = creds.isTestnet() == 1 ? "TESTNET" : "MAINNET";
        String missingMsg = validateCredentials(creds);
        if (missingMsg != null) {
            return ExchangeAccountInfoDto.builder()
                    .querySuccess(false)
                    .exchangeType(type)
                    .environment(env)
                    .message(missingMsg)
                    .build();
        }

        try {
            ExchangeAccountInfoDto info = switch (type) {
                case "BINANCE" -> probeBinanceAccount(creds);
                case "OKX" -> probeOkxAccount(creds);
                case "BYBIT" -> probeBybitAccount(creds);
                default -> throw new IllegalArgumentException("Unsupported exchange: " + type);
            };
            syncSavedBalanceIfApplicable(creds, info);
            return info;
        } catch (Exception e) {
            return ExchangeAccountInfoDto.builder()
                    .querySuccess(false)
                    .exchangeType(type)
                    .environment(env)
                    .message("账户信息查询失败: " + e.getMessage())
                    .build();
        }
    }

    private ExchangeAccountInfoDto probeBinanceAccount(ResolvedCredentials creds) throws Exception {
        String baseUrl = creds.isTestnet() == 1 ? BINANCE_TESTNET : BINANCE_MAINNET;
        long timestamp = System.currentTimeMillis();
        String query = "timestamp=" + timestamp + "&recvWindow=10000";
        String signature = hmacSha256Hex(query, creds.secretKey());

        Request accountReq = new Request.Builder()
                .url(baseUrl + "/fapi/v2/account?" + query + "&signature=" + signature)
                .addHeader("X-MBX-APIKEY", creds.apiKey())
                .get()
                .build();

        JsonNode root;
        try (Response resp = httpClient.newCall(accountReq).execute()) {
            String body = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) {
                throw new IllegalStateException(parseBinanceError(resp.code(), body));
            }
            root = objectMapper.readTree(body);
        }

        BigDecimal totalMargin = parseDecimal(root.path("totalMarginBalance").asText("0"));
        BigDecimal totalWallet = parseDecimal(root.path("totalWalletBalance").asText("0"));
        BigDecimal totalUpl = parseDecimal(root.path("totalUnrealizedProfit").asText("0"));
        BigDecimal available = parseDecimal(root.path("availableBalance").asText("0"));
        BigDecimal equity = totalMargin.compareTo(BigDecimal.ZERO) > 0 ? totalMargin : totalWallet.add(totalUpl);

        boolean canTrade = root.path("canTrade").asBoolean(false);
        boolean canWithdraw = root.path("canWithdraw").asBoolean(false);
        boolean multiAssets = root.path("multiAssetsMargin").asBoolean(false);
        int feeTier = root.path("feeTier").asInt(0);

        List<String> perms = new ArrayList<>();
        perms.add("只读查询");
        if (canTrade) {
            perms.add("合约交易");
        }
        if (canWithdraw) {
            perms.add("提现");
        }

        int openPositions = 0;
        JsonNode positionsNode = root.path("positions");
        if (positionsNode.isArray()) {
            for (JsonNode pos : positionsNode) {
                BigDecimal amt = parseDecimal(pos.path("positionAmt").asText("0"));
                if (amt.compareTo(BigDecimal.ZERO) != 0) {
                    openPositions++;
                }
            }
        }

        List<String> assetItems = new ArrayList<>();
        JsonNode assetsNode = root.path("assets");
        if (assetsNode.isArray()) {
            for (JsonNode asset : assetsNode) {
                BigDecimal wb = parseDecimal(asset.path("walletBalance").asText("0"));
                if (wb.compareTo(BigDecimal.ZERO) > 0) {
                    assetItems.add(asset.path("asset").asText() + ": " + wb.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
                }
            }
        }
        String assetSummary = assetItems.isEmpty() ? "USDT: " + formatAmount(totalWallet) : String.join(" | ", assetItems);

        String positionMode = queryBinancePositionMode(baseUrl, creds);

        return ExchangeAccountInfoDto.builder()
                .querySuccess(true)
                .exchangeType("BINANCE")
                .environment(creds.isTestnet() == 1 ? "TESTNET" : "MAINNET")
                .uid("Binance Futures (FeeTier " + feeTier + ")")
                .accountLabel(creds.accountLabel())
                .vipLevel("FeeTier " + feeTier)
                .accountMode(multiAssets ? "联合保证金 (Multi-Assets)" : "单资产保证金 (Single-Asset)")
                .positionMode(positionMode)
                .canTrade(canTrade)
                .permissions(String.join(", ", perms))
                .ipBound("见 Binance API 管理后台")
                .totalEquityUsdt(equity.setScale(4, RoundingMode.HALF_UP))
                .availableBalanceUsdt(available.setScale(4, RoundingMode.HALF_UP))
                .walletBalanceUsdt(totalWallet.setScale(4, RoundingMode.HALF_UP))
                .unrealizedPnlUsdt(totalUpl.setScale(4, RoundingMode.HALF_UP))
                .openPositionsCount(openPositions)
                .assetSummary(assetSummary)
                .message("Binance 合约账户资产与权限信息实时同步成功")
                .build();
    }

    private String queryBinancePositionMode(String baseUrl, ResolvedCredentials creds) {
        try {
            long ts = System.currentTimeMillis();
            String query = "timestamp=" + ts + "&recvWindow=10000";
            String sig = hmacSha256Hex(query, creds.secretKey());
            Request req = new Request.Builder()
                    .url(baseUrl + "/fapi/v1/positionSide/dual?" + query + "&signature=" + sig)
                    .addHeader("X-MBX-APIKEY", creds.apiKey())
                    .get()
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JsonNode node = objectMapper.readTree(resp.body().string());
                    boolean dual = node.path("dualSidePosition").asBoolean(false);
                    return dual ? "双向持仓 (Hedge)" : "单向持仓 (One-Way)";
                }
            }
        } catch (Exception ignored) {
        }
        return "合约标准持仓模式";
    }

    private ExchangeAccountInfoDto probeOkxAccount(ResolvedCredentials creds) throws Exception {
        String simulatedFlag = creds.isTestnet() == 1 ? "1" : "0";

        // 1. 查询账户资金余额
        String balPath = "/api/v5/account/balance";
        JsonNode balRoot = executeOkxGet(balPath, simulatedFlag, creds);
        JsonNode balData = balRoot.path("data").isArray() && !balRoot.path("data").isEmpty()
                ? balRoot.path("data").get(0)
                : objectMapper.createObjectNode();

        BigDecimal totalEqUsd = parseDecimal(balData.path("totalEq").asText("0"));
        BigDecimal totalUpl = parseDecimal(balData.path("upl").asText("0"));
        BigDecimal usdtEq = BigDecimal.ZERO;
        BigDecimal usdtAvail = BigDecimal.ZERO;
        BigDecimal usdtCash = BigDecimal.ZERO;

        List<String> assetItems = new ArrayList<>();
        JsonNode details = balData.path("details");
        if (details.isArray()) {
            for (JsonNode item : details) {
                String ccy = item.path("ccy").asText("");
                BigDecimal eq = parseDecimal(item.path("eq").asText("0"));
                if ("USDT".equalsIgnoreCase(ccy)) {
                    usdtEq = eq;
                    usdtCash = parseDecimal(item.path("cashBal").asText("0"));
                    String availStr = item.path("availBal").asText("");
                    if (availStr.isEmpty()) {
                        availStr = item.path("availEq").asText("0");
                    }
                    usdtAvail = parseDecimal(availStr);
                    String itemUpl = item.path("upl").asText("");
                    if (!itemUpl.isEmpty()) {
                        totalUpl = parseDecimal(itemUpl);
                    }
                }
                if (eq.compareTo(BigDecimal.ZERO) > 0) {
                    assetItems.add(ccy + ": " + eq.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
                }
            }
        }
        BigDecimal effectiveEquity = usdtEq.compareTo(BigDecimal.ZERO) > 0 ? usdtEq : totalEqUsd;
        BigDecimal effectiveWallet = usdtCash.compareTo(BigDecimal.ZERO) > 0 ? usdtCash : effectiveEquity.subtract(totalUpl);
        String assetSummary = assetItems.isEmpty() ? "USDT: " + formatAmount(effectiveEquity) : String.join(" | ", assetItems);

        // 2. 查询账户配置与用户信息 (UID, VIP等级, 持仓模式, 权限, IP绑定)
        String uid = "-";
        String label = creds.accountLabel();
        String vipLevel = "Lv1";
        String acctMode = "OKX 统一账户";
        String posMode = "单向买卖模式";
        boolean canTrade = false;
        String permText = "只读";
        String ipBound = "未限制";

        try {
            JsonNode cfgRoot = executeOkxGet("/api/v5/account/config", simulatedFlag, creds);
            if (cfgRoot.path("data").isArray() && !cfgRoot.path("data").isEmpty()) {
                JsonNode cfg = cfgRoot.path("data").get(0);
                uid = cfg.path("uid").asText("-");
                String apiLabel = cfg.path("label").asText("");
                if (!apiLabel.isEmpty()) {
                    label = apiLabel;
                }
                String level = cfg.path("level").asText("");
                if (!level.isEmpty()) {
                    vipLevel = level;
                }
                acctMode = mapOkxAccountLevel(cfg.path("acctLv").asText(""));
                posMode = "long_short_mode".equalsIgnoreCase(cfg.path("posMode").asText(""))
                        ? "双向持仓 (long_short)"
                        : "买卖/单向模式 (net)";
                String perm = cfg.path("perm").asText("");
                if (!perm.isEmpty()) {
                    permText = perm;
                    canTrade = perm.toLowerCase().contains("trade");
                }
                String ip = cfg.path("ip").asText("");
                if (!ip.isEmpty()) {
                    ipBound = ip;
                }
            }
        } catch (Exception e) {
            log.debug("OKX 账户配置详情读取降级: {}", e.getMessage());
        }

        // 3. 查询活动 SWAP 持仓数量 (非阻塞兜底)
        int openPositions = 0;
        try {
            JsonNode posRoot = executeOkxGet("/api/v5/account/positions?instType=SWAP", simulatedFlag, creds);
            if (posRoot.path("data").isArray()) {
                for (JsonNode p : posRoot.path("data")) {
                    BigDecimal posSz = parseDecimal(p.path("pos").asText("0"));
                    if (posSz.compareTo(BigDecimal.ZERO) != 0) {
                        openPositions++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return ExchangeAccountInfoDto.builder()
                .querySuccess(true)
                .exchangeType("OKX")
                .environment(creds.isTestnet() == 1 ? "TESTNET" : "MAINNET")
                .uid(uid)
                .accountLabel(label)
                .vipLevel(vipLevel)
                .accountMode(acctMode)
                .positionMode(posMode)
                .canTrade(canTrade)
                .permissions(permText)
                .ipBound(ipBound)
                .totalEquityUsdt(effectiveEquity.setScale(4, RoundingMode.HALF_UP))
                .availableBalanceUsdt(usdtAvail.setScale(4, RoundingMode.HALF_UP))
                .walletBalanceUsdt(effectiveWallet.setScale(4, RoundingMode.HALF_UP))
                .unrealizedPnlUsdt(totalUpl.setScale(4, RoundingMode.HALF_UP))
                .openPositionsCount(openPositions)
                .assetSummary(assetSummary)
                .message("OKX V5 账户资产与用户信息实时同步成功")
                .build();
    }

    private JsonNode executeOkxGet(String path, String simulatedFlag, ResolvedCredentials creds) throws Exception {
        String timestamp = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
        String sign = okxSign(timestamp, "GET", path, "", creds.secretKey());
        Request request = new Request.Builder()
                .url(OKX_BASE_URL + path)
                .addHeader("OK-ACCESS-KEY", creds.apiKey())
                .addHeader("OK-ACCESS-SIGN", sign)
                .addHeader("OK-ACCESS-TIMESTAMP", timestamp)
                .addHeader("OK-ACCESS-PASSPHRASE", creds.passphrase())
                .addHeader("x-simulated-trading", simulatedFlag)
                .get()
                .build();

        try (Response resp = httpClient.newCall(request).execute()) {
            String body = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) {
                throw new IllegalStateException(parseOkxError(resp.code(), body));
            }
            JsonNode root = objectMapper.readTree(body);
            if (!"0".equals(root.path("code").asText())) {
                throw new IllegalStateException(parseOkxError(resp.code(), body));
            }
            return root;
        }
    }

    private ExchangeAccountInfoDto probeBybitAccount(ResolvedCredentials creds) throws Exception {
        String baseUrl = creds.isTestnet() == 1 ? BYBIT_TESTNET : BYBIT_MAINNET;

        // 1. 查询统一账户余额
        JsonNode balRoot = executeBybitGet(baseUrl, "/v5/account/wallet-balance", "accountType=UNIFIED", creds);
        JsonNode accountList = balRoot.path("result").path("list");
        JsonNode accountItem = accountList.isArray() && !accountList.isEmpty()
                ? accountList.get(0)
                : objectMapper.createObjectNode();

        BigDecimal totalEquity = parseDecimal(accountItem.path("totalEquity").asText("0"));
        BigDecimal totalWallet = parseDecimal(accountItem.path("totalWalletBalance").asText("0"));
        BigDecimal totalAvail = parseDecimal(accountItem.path("totalAvailableBalance").asText("0"));
        BigDecimal totalUpl = parseDecimal(accountItem.path("totalPerpUPL").asText("0"));

        List<String> assetItems = new ArrayList<>();
        JsonNode coins = accountItem.path("coin");
        if (coins.isArray()) {
            for (JsonNode coin : coins) {
                String coinName = coin.path("coin").asText("");
                BigDecimal eq = parseDecimal(coin.path("equity").asText("0"));
                if ("USDT".equalsIgnoreCase(coinName)) {
                    if (totalEquity.compareTo(BigDecimal.ZERO) == 0 && eq.compareTo(BigDecimal.ZERO) > 0) {
                        totalEquity = eq;
                    }
                    if (totalWallet.compareTo(BigDecimal.ZERO) == 0) {
                        totalWallet = parseDecimal(coin.path("walletBalance").asText("0"));
                    }
                    if (totalAvail.compareTo(BigDecimal.ZERO) == 0) {
                        String availStr = coin.path("availableToWithdraw").asText("");
                        if (!availStr.isEmpty()) {
                            totalAvail = parseDecimal(availStr);
                        }
                    }
                }
                if (eq.compareTo(BigDecimal.ZERO) > 0) {
                    assetItems.add(coinName + ": " + eq.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
                }
            }
        }
        String assetSummary = assetItems.isEmpty() ? "USDT: " + formatAmount(totalWallet) : String.join(" | ", assetItems);

        // 2. 查询用户信息与 API 权限 (/v5/user/query-api)
        String uid = "-";
        String label = creds.accountLabel();
        String vipLevel = "No VIP";
        String accountMode = "统一交易账户 (UTA)";
        boolean canTrade = false;
        String permText = "只读";
        String ipBound = "未限制";

        try {
            JsonNode apiInfoRoot = executeBybitGet(baseUrl, "/v5/user/query-api", "", creds);
            JsonNode info = apiInfoRoot.path("result");
            if (!info.isMissingNode()) {
                uid = info.path("userID").asText("-");
                String note = info.path("note").asText("");
                if (!note.isEmpty()) {
                    label = note;
                }
                String vip = info.path("vipLevel").asText("");
                if (!vip.isEmpty()) {
                    vipLevel = vip;
                }
                int uta = info.path("uta").asInt(1);
                accountMode = uta == 1 ? "统一交易账户 (UTA)" : "经典合约账户";
                boolean readOnly = info.path("readOnly").asInt(0) == 1;
                JsonNode permsNode = info.path("permissions");
                List<String> permParts = new ArrayList<>();
                boolean hasContractTrade = false;
                if (permsNode.path("ContractTrade").isArray() && !permsNode.path("ContractTrade").isEmpty()) {
                    hasContractTrade = true;
                    permParts.add("合约交易");
                }
                if (permsNode.path("Spot").isArray() && !permsNode.path("Spot").isEmpty()) {
                    permParts.add("现货");
                }
                if (permsNode.path("Wallet").isArray() && !permsNode.path("Wallet").isEmpty()) {
                    permParts.add("钱包");
                }
                canTrade = !readOnly && hasContractTrade;
                permText = readOnly ? "只读权限" : (permParts.isEmpty() ? "读写权限" : String.join(", ", permParts));

                JsonNode ipsNode = info.path("ips");
                if (ipsNode.isArray() && !ipsNode.isEmpty()) {
                    List<String> ips = new ArrayList<>();
                    for (JsonNode ipNode : ipsNode) {
                        ips.add(ipNode.asText());
                    }
                    ipBound = String.join(", ", ips);
                }
            }
        } catch (Exception e) {
            log.debug("Bybit API 用户信息读取降级: {}", e.getMessage());
        }

        // 3. 查询活动线性合约持仓数 (非阻塞兜底)
        int openPositions = 0;
        try {
            JsonNode posRoot = executeBybitGet(baseUrl, "/v5/position/list", "category=linear&settleCoin=USDT", creds);
            JsonNode posList = posRoot.path("result").path("list");
            if (posList.isArray()) {
                for (JsonNode item : posList) {
                    BigDecimal sz = parseDecimal(item.path("size").asText("0"));
                    if (sz.compareTo(BigDecimal.ZERO) > 0) {
                        openPositions++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return ExchangeAccountInfoDto.builder()
                .querySuccess(true)
                .exchangeType("BYBIT")
                .environment(creds.isTestnet() == 1 ? "TESTNET" : "MAINNET")
                .uid(uid)
                .accountLabel(label)
                .vipLevel(vipLevel)
                .accountMode(accountMode)
                .positionMode("线性合约持仓 (Linear)")
                .canTrade(canTrade)
                .permissions(permText)
                .ipBound(ipBound)
                .totalEquityUsdt(totalEquity.setScale(4, RoundingMode.HALF_UP))
                .availableBalanceUsdt(totalAvail.setScale(4, RoundingMode.HALF_UP))
                .walletBalanceUsdt(totalWallet.setScale(4, RoundingMode.HALF_UP))
                .unrealizedPnlUsdt(totalUpl.setScale(4, RoundingMode.HALF_UP))
                .openPositionsCount(openPositions)
                .assetSummary(assetSummary)
                .message("Bybit V5 账户资产与用户信息实时同步成功")
                .build();
    }

    private JsonNode executeBybitGet(String baseUrl, String path, String query, ResolvedCredentials creds) throws Exception {
        long timestamp = System.currentTimeMillis();
        String recvWindow = "5000";
        String origin = timestamp + creds.apiKey() + recvWindow + (query != null ? query : "");
        String sign = hmacSha256Hex(origin, creds.secretKey());
        String fullUrl = (query != null && !query.isEmpty()) ? baseUrl + path + "?" + query : baseUrl + path;

        Request request = new Request.Builder()
                .url(fullUrl)
                .addHeader("X-BAPI-API-KEY", creds.apiKey())
                .addHeader("X-BAPI-TIMESTAMP", String.valueOf(timestamp))
                .addHeader("X-BAPI-SIGN", sign)
                .addHeader("X-BAPI-RECV-WINDOW", recvWindow)
                .get()
                .build();

        try (Response resp = httpClient.newCall(request).execute()) {
            String body = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) {
                throw new IllegalStateException(parseBybitError(resp.code(), body));
            }
            JsonNode root = objectMapper.readTree(body);
            if (root.path("retCode").asInt(-1) != 0) {
                throw new IllegalStateException(parseBybitError(resp.code(), body));
            }
            return root;
        }
    }

    private ResolvedCredentials resolveCredentials(String type, CheckExchangeConfigParamDto param) {
        ExchangeAccount saved = exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, type)
        );

        boolean formHasKey = isRealCredential(param.getApiKey());
        boolean formHasSecret = isRealCredential(param.getSecretKey());
        boolean formHasPass = isRealCredential(param.getPassphrase());

        String apiKey = formHasKey
                ? param.getApiKey().trim()
                : (saved != null ? aesCryptoUtil.decrypt(saved.getApiKey()) : "");
        String secretKey = formHasSecret
                ? param.getSecretKey().trim()
                : (saved != null ? aesCryptoUtil.decrypt(saved.getSecretKey()) : "");
        String passphrase = formHasPass
                ? param.getPassphrase().trim()
                : (saved != null ? aesCryptoUtil.decrypt(saved.getPassphrase()) : "");

        int isTestnet = param.getIsTestnet() != null
                ? param.getIsTestnet()
                : (saved != null && saved.getIsTestnet() != null ? saved.getIsTestnet() : 0);

        String label = saved != null && saved.getAccountName() != null
                ? saved.getAccountName()
                : type + " 合约账户";

        boolean usingSaved = !formHasKey && !formHasSecret && saved != null;

        return new ResolvedCredentials(type, apiKey, secretKey, passphrase, isTestnet, label, saved, usingSaved);
    }

    private void syncSavedBalanceIfApplicable(ResolvedCredentials creds, ExchangeAccountInfoDto info) {
        if (!creds.usingSavedKeys() || creds.savedAccount() == null || !Boolean.TRUE.equals(info.getQuerySuccess())) {
            return;
        }
        try {
            ExchangeAccount acc = creds.savedAccount();
            if (info.getTotalEquityUsdt() != null) {
                acc.setBalanceUsdt(info.getTotalEquityUsdt());
            }
            if (info.getAvailableBalanceUsdt() != null) {
                acc.setAvailableBalanceUsdt(info.getAvailableBalanceUsdt());
            }
            exchangeAccountMapper.updateById(acc);
        } catch (Exception e) {
            log.debug("同步交易所缓存余额跳过: {}", e.getMessage());
        }
    }

    private String validateCredentials(ResolvedCredentials creds) {
        if (isBlank(creds.apiKey())) {
            return "未检测到有效的 API Key，请先填入或保存 " + creds.exchangeType() + " 的 API Key";
        }
        if (isBlank(creds.secretKey())) {
            return "未检测到有效的 Secret Key，请先填入或保存 " + creds.exchangeType() + " 的 Secret Key";
        }
        if ("OKX".equals(creds.exchangeType()) && isBlank(creds.passphrase())) {
            return "OKX 必须配置 Passphrase 口令密码，请先填入后再测试";
        }
        return null;
    }

    private ExchangeCheckResultResponseDto buildFailureResult(
            String type, String env, String endpointUrl, long elapsed, String message) {
        return ExchangeCheckResultResponseDto.builder()
                .available(false)
                .exchangeType(type)
                .environment(env)
                .endpointUrl(endpointUrl)
                .responseTimeMs(elapsed)
                .message(message != null ? message : "交易所连通性校验失败")
                .build();
    }

    private String parseBinanceError(int httpCode, String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            int code = node.path("code").asInt(httpCode);
            String msg = node.path("msg").asText(body);
            if (code == -2015) {
                return "Binance 鉴权被拒 (-2015)：API Key 无效、未开通合约权限、IP 白名单限制，或主网/测试网环境勾选不匹配 (" + msg + ")";
            }
            if (code == -1022) {
                return "Binance 签名验证失败 (-1022)：Secret Key 不正确 (" + msg + ")";
            }
            if (code == -1021) {
                return "Binance 时间戳偏差过大 (-1021)：请检查本机系统时间同步 (" + msg + ")";
            }
            return "Binance API 返回错误 (" + code + "): " + msg;
        } catch (Exception ignored) {
            return "Binance HTTP " + httpCode + ": " + truncate(body);
        }
    }

    private String parseOkxError(int httpCode, String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            String code = node.path("code").asText(String.valueOf(httpCode));
            String msg = node.path("msg").asText(body);
            if ("50111".equals(code)) {
                return "OKX API Key 无效 (50111)：请检查 API Key 或模拟盘/主网开关 (" + msg + ")";
            }
            if ("50113".equals(code)) {
                return "OKX 签名校验失败 (50113)：Secret Key 错误 (" + msg + ")";
            }
            if ("50114".equals(code)) {
                return "OKX Passphrase 错误 (50114)：请检查欧易 API 口令密码 (" + msg + ")";
            }
            if ("50101".equals(code)) {
                return "OKX 环境不匹配 (50101)：当前 API Key 与主网/模拟盘环境不一致 (" + msg + ")";
            }
            if ("50110".equals(code)) {
                return "OKX IP 访问受限 (50110)：当前服务器 IP 不在 API 白名单内 (" + msg + ")";
            }
            return "OKX API 返回错误 (" + code + "): " + msg;
        } catch (Exception ignored) {
            return "OKX HTTP " + httpCode + ": " + truncate(body);
        }
    }

    private String parseBybitError(int httpCode, String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            int code = node.path("retCode").asInt(httpCode);
            String msg = node.path("retMsg").asText(body);
            if (code == 10003) {
                return "Bybit API Key 无效 (10003)：请检查 Key 或主网/测试网环境 (" + msg + ")";
            }
            if (code == 10004) {
                return "Bybit 签名失败 (10004)：Secret Key 不正确 (" + msg + ")";
            }
            if (code == 10005) {
                return "Bybit 权限不足 (10005)：请确认已开启合约/统一账户读写权限 (" + msg + ")";
            }
            if (code == 10010) {
                return "Bybit IP 受限 (10010)：当前 IP 不在 API 白名单中 (" + msg + ")";
            }
            return "Bybit API 返回错误 (" + code + "): " + msg;
        } catch (Exception ignored) {
            return "Bybit HTTP " + httpCode + ": " + truncate(body);
        }
    }

    private String mapOkxAccountLevel(String acctLv) {
        return switch (acctLv) {
            case "1" -> "简单交易模式";
            case "2" -> "单币种保证金模式";
            case "3" -> "跨币种保证金模式";
            case "4" -> "组合保证金模式";
            default -> "统一账户 (OKX V5)";
        };
    }

    private String resolveEndpointUrl(String type, int isTestnet) {
        return switch (type) {
            case "BINANCE" -> isTestnet == 1 ? BINANCE_TESTNET : BINANCE_MAINNET;
            case "OKX" -> OKX_BASE_URL + (isTestnet == 1 ? " (x-simulated-trading=1)" : "");
            case "BYBIT" -> isTestnet == 1 ? BYBIT_TESTNET : BYBIT_MAINNET;
            default -> "";
        };
    }

    private String normalizeExchangeType(String type) {
        return type != null ? type.trim().toUpperCase() : "";
    }

    private boolean isSupportedExchange(String type) {
        return "BINANCE".equals(type) || "OKX".equals(type) || "BYBIT".equals(type);
    }

    private boolean isRealCredential(String val) {
        return val != null && !val.trim().isEmpty() && !val.contains("***");
    }

    private boolean isBlank(String val) {
        return val == null || val.trim().isEmpty();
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

    private String formatAmount(BigDecimal val) {
        if (val == null) {
            return "0.00";
        }
        return val.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String truncate(String str) {
        if (str == null) {
            return "";
        }
        return str.length() > 180 ? str.substring(0, 180) + "..." : str;
    }

    private String hmacSha256Hex(String data, String secret) throws Exception {
        Mac sha256 = Mac.getInstance("HmacSHA256");
        sha256.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = sha256.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                sb.append('0');
            }
            sb.append(hex);
        }
        return sb.toString();
    }

    private String okxSign(String timestamp, String method, String requestPath, String body, String secret) throws Exception {
        String preHash = timestamp + method.toUpperCase() + requestPath + (body != null ? body : "");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = mac.doFinal(preHash.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(hash);
    }
}
