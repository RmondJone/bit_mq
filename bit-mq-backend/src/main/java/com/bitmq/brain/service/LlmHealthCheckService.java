package com.bitmq.brain.service;

import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.domain.dto.CheckLlmConfigParamDto;
import com.bitmq.domain.dto.CodePlanQuotaInfoDto;
import com.bitmq.domain.dto.LlmCheckResultResponseDto;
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

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class LlmHealthCheckService {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    /**
     * 检测大模型是否真实可用，全线以 Anthropic Messages API 格式发起握手验证，
     * 并参考 CCSwitch 源码逻辑探测与同步 Code Plan（如智谱 GLM / Kimi / MiniMax）额度与百分比。
     */
    public LlmCheckResultResponseDto checkLlmHealth(CheckLlmConfigParamDto param) {
        String provider = param.getProvider() != null ? param.getProvider().trim().toUpperCase() : "UNKNOWN";

        // 1. 解析实际生效的 apiKey, baseUrl, modelName
        String actualApiKey = resolveApiKey(provider, param.getApiKey());
        String actualBaseUrl = resolveBaseUrl(provider, param.getBaseUrl());
        String rawModelName = resolveModelName(provider, param.getModelName());
        // 自动剥离类似 [1m]、[128k] 等客户端上下文标记，确保上游大模型 API 100% 能够识别
        String actualModelName = sanitizeModelName(rawModelName);

        if (actualApiKey == null || actualApiKey.trim().isEmpty()) {
            return LlmCheckResultResponseDto.builder()
                    .available(false)
                    .provider(provider)
                    .modelName(actualModelName)
                    .baseUrl(actualBaseUrl)
                    .responseTimeMs(0L)
                    .isCodePlan(false)
                    .message("未检测到有效的 API Key，请先输入或配置 API Key 后再进行检测")
                    .build();
        }

        // 2. 依据 CCSwitch 源码机制，探测与同步 Coding Plan 套餐额度 (智谱 GLM / Kimi / MiniMax 等)
        CodePlanQuotaInfoDto codePlanInfo = probeCodingPlanQuota(provider, actualApiKey, actualBaseUrl);
        boolean isCodePlan = (codePlanInfo != null);

        // 3. 构建大模型握手请求 (区分 OpenAI Chat Completions 协议与 Anthropic Messages 协议)
        boolean isOpenAiProtocol = "DEEPSEEK".equalsIgnoreCase(provider) || "OPENAI".equalsIgnoreCase(provider);
        String targetUrl = "";
        Request request;
        long startMs = System.currentTimeMillis();

        try {
            if (isOpenAiProtocol) {
                String clean = actualBaseUrl.trim().replaceAll("/+$", "");
                clean = clean.replaceAll("/anthropic$", "");
                targetUrl = clean.endsWith("/chat/completions") ? clean : clean + "/chat/completions";

                String jsonBody = String.format("""
                    {
                      "model": "%s",
                      "messages": [
                        {"role": "user", "content": "Hi"}
                      ],
                      "max_tokens": 10
                    }
                    """, actualModelName);

                RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);
                request = new Request.Builder()
                        .url(targetUrl)
                        .addHeader("Authorization", "Bearer " + actualApiKey)
                        .addHeader("Content-Type", "application/json")
                        .post(body)
                        .build();
            } else {
                targetUrl = buildAnthropicMessagesUrl(actualBaseUrl);
                request = buildAnthropicMessagesRequest(targetUrl, actualApiKey, actualModelName);
            }

            try (Response response = httpClient.newCall(request).execute()) {
                long responseTimeMs = System.currentTimeMillis() - startMs;
                int statusCode = response.code();
                String bodyStr = response.body() != null ? response.body().string() : "";

                if (response.isSuccessful()) {
                    String msg = isCodePlan
                            ? (isOpenAiProtocol
                                ? "OpenAI 协议握手成功！模型连通正常，响应速度: " + responseTimeMs + "ms"
                                : "Anthropic 格式握手成功！模型连通正常，并已同步 Code Plan 专属套餐额度")
                            : (isOpenAiProtocol
                                ? "OpenAI 协议握手成功！大模型服务连通正常，响应速度: " + responseTimeMs + "ms"
                                : "Anthropic 协议握手成功！大模型服务连通正常，响应速度: " + responseTimeMs + "ms");

                    return LlmCheckResultResponseDto.builder()
                            .available(true)
                            .provider(provider)
                            .modelName(actualModelName)
                            .baseUrl(actualBaseUrl)
                            .responseTimeMs(responseTimeMs)
                            .isCodePlan(isCodePlan)
                            .codePlanInfo(codePlanInfo)
                            .message(msg)
                            .build();
                } else {
                    String errorDesc = resolveAnthropicErrorMessage(statusCode, bodyStr, isCodePlan);
                    // 若已成功同步到 Code Plan 配额但触发了 429，说明 Key 和套餐有效，仅是当前周期额度已耗尽
                    boolean partiallyAvailable = isCodePlan && (statusCode == 429);

                    return LlmCheckResultResponseDto.builder()
                            .available(partiallyAvailable)
                            .provider(provider)
                            .modelName(actualModelName)
                            .baseUrl(actualBaseUrl)
                            .responseTimeMs(responseTimeMs)
                            .isCodePlan(isCodePlan)
                            .codePlanInfo(codePlanInfo)
                            .message(errorDesc)
                            .build();
                }
            }
        } catch (SocketTimeoutException e) {
            long responseTimeMs = System.currentTimeMillis() - startMs;
            return LlmCheckResultResponseDto.builder()
                    .available(false)
                    .provider(provider)
                    .modelName(actualModelName)
                    .baseUrl(actualBaseUrl)
                    .responseTimeMs(responseTimeMs)
                    .isCodePlan(isCodePlan)
                    .codePlanInfo(codePlanInfo)
                    .message("网络请求超时 (20s)，请检查 Base URL 是否可访问或存在网络代理阻隔")
                    .build();
        } catch (UnknownHostException | ConnectException e) {
            long responseTimeMs = System.currentTimeMillis() - startMs;
            return LlmCheckResultResponseDto.builder()
                    .available(false)
                    .provider(provider)
                    .modelName(actualModelName)
                    .baseUrl(actualBaseUrl)
                    .responseTimeMs(responseTimeMs)
                    .isCodePlan(isCodePlan)
                    .codePlanInfo(codePlanInfo)
                    .message("网络连接失败: 无法解析或连通目标服务器地址 (" + e.getMessage() + ")")
                    .build();
        } catch (Exception e) {
            log.warn("大模型可用性检测异常: provider={}, targetUrl={}, error={}", provider, targetUrl, e.getMessage(), e);
            long responseTimeMs = System.currentTimeMillis() - startMs;
            return LlmCheckResultResponseDto.builder()
                    .available(false)
                    .provider(provider)
                    .modelName(actualModelName)
                    .baseUrl(actualBaseUrl)
                    .responseTimeMs(responseTimeMs)
                    .isCodePlan(isCodePlan)
                    .codePlanInfo(codePlanInfo)
                    .message("检测异常: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()))
                    .build();
        }
    }

    /**
     * 单独查询大模型套餐配额与账户余额 (不发起 LLM 对话请求，极速响应且零 token 消耗)
     */
    public CodePlanQuotaInfoDto checkLlmQuota(CheckLlmConfigParamDto param) {
        String provider = param.getProvider() != null ? param.getProvider().trim().toUpperCase() : "UNKNOWN";
        String actualApiKey = resolveApiKey(provider, param.getApiKey());
        String actualBaseUrl = resolveBaseUrl(provider, param.getBaseUrl());

        if (actualApiKey == null || actualApiKey.trim().isEmpty()) {
            return CodePlanQuotaInfoDto.builder()
                    .querySuccess(false)
                    .quotaType("UNSUPPORTED")
                    .message("未配置有效 API Key，请先填入 API Key 后再查询配额")
                    .fiveHourPercentage(0.0)
                    .weeklyPercentage(0.0)
                    .build();
        }

        CodePlanQuotaInfoDto quota = probeCodingPlanQuota(provider, actualApiKey, actualBaseUrl);
        if (quota != null) {
            return quota;
        }

        return CodePlanQuotaInfoDto.builder()
                .querySuccess(false)
                .quotaType("UNSUPPORTED")
                .planLevel("标准模式")
                .message("当前服务商 (" + provider + ") 暂未开放公网配额查询端点，或当前账号未开通 Coding Plan 专属套餐")
                .fiveHourPercentage(0.0)
                .weeklyPercentage(0.0)
                .build();
    }

    /**
     * 构建 Anthropic Messages API 的标准端点地址
     * 对齐 CCSwitch 的 build_url 算法：去除冗余斜杠、补充 /v1/messages、消除 /v1/v1
     */
    public String buildAnthropicMessagesUrl(String baseUrl) {
        return LlmModelUtil.buildAnthropicMessagesUrl(baseUrl);
    }

    /**
     * 构建标准的 Anthropic Messages API 请求
     * 同时携带 x-api-key 与 Authorization: Bearer，确保原生 Anthropic 与兼容网关双向通过
     */
    private Request buildAnthropicMessagesRequest(String targetUrl, String apiKey, String modelName) {
        String jsonBody = String.format("""
            {
              "model": "%s",
              "max_tokens": 10,
              "messages": [
                {
                  "role": "user",
                  "content": "Hi"
                }
              ]
            }
            """, modelName);

        RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);

        return new Request.Builder()
                .url(targetUrl)
                .addHeader("x-api-key", apiKey)
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .addHeader("User-Agent", "Claude-Code/1.0.0 (cc-switch-compatible)")
                .post(body)
                .build();
    }

    /**
     * 参照 CCSwitch 的 coding_plan.rs 机制探测并解析 Coding Plan 额度
     * 支持智谱 GLM、Kimi Coding、MiniMax 等
     */
    private CodePlanQuotaInfoDto probeCodingPlanQuota(String provider, String apiKey, String baseUrl) {
        String lowerUrl = baseUrl != null ? baseUrl.toLowerCase() : "";

        // 1. 智谱 GLM / Z.AI Coding Plan
        if ("GLM".equalsIgnoreCase(provider) || lowerUrl.contains("bigmodel.cn") || lowerUrl.contains("z.ai")) {
            CodePlanQuotaInfoDto zhipuQuota = queryZhipuCodingPlan(apiKey, lowerUrl);
            if (zhipuQuota != null) {
                return zhipuQuota;
            }
        }

        // 2. Kimi For Coding
        if ("KIMI".equalsIgnoreCase(provider) || lowerUrl.contains("kimi.com") || lowerUrl.contains("kimi.ai") || lowerUrl.contains("/coding")) {
            CodePlanQuotaInfoDto kimiQuota = queryKimiCodingPlan(apiKey);
            if (kimiQuota != null) {
                return kimiQuota;
            }
        }

        // 3. MiniMax Coding Plan
        if ("MINIMAX".equalsIgnoreCase(provider) || lowerUrl.contains("minimax")) {
            CodePlanQuotaInfoDto minimaxQuota = queryMiniMaxCodingPlan(apiKey, lowerUrl);
            if (minimaxQuota != null) {
                return minimaxQuota;
            }
        }

        // 4. DeepSeek 余额探测
        if ("DEEPSEEK".equalsIgnoreCase(provider) || lowerUrl.contains("deepseek")) {
            CodePlanQuotaInfoDto deepseekQuota = queryDeepSeekBalance(apiKey);
            if (deepseekQuota != null) {
                return deepseekQuota;
            }
        }

        // 5. 若厂商未显式命中，但可能是通过第三方中转配置了智谱 GLM Coding Plan，尝试兜底探测智谱
        if (apiKey.contains(".")) {
            // 智谱 API Key 通常是 id.secret 结构 (带点)
            CodePlanQuotaInfoDto fallbackZhipu = queryZhipuCodingPlan(apiKey, lowerUrl);
            if (fallbackZhipu != null) {
                return fallbackZhipu;
            }
        }

        return null;
    }

    /**
     * 智谱 Coding Plan 额度查询逻辑 (对齐 CCSwitch query_zhipu / parse_zhipu_token_tiers)
     * 端点：国内 https://open.bigmodel.cn/api/monitor/usage/quota/limit
     *       海外 https://api.z.ai/api/monitor/usage/quota/limit
     * Header: Authorization 传原始 apiKey，不加 Bearer 前缀！
     */
    private CodePlanQuotaInfoDto queryZhipuCodingPlan(String apiKey, String lowerUrl) {
        String quotaBase = lowerUrl.contains("z.ai") ? "https://api.z.ai" : "https://open.bigmodel.cn";
        String monitorUrl = quotaBase + "/api/monitor/usage/quota/limit";

        try {
            Request request = new Request.Builder()
                    .url(monitorUrl)
                    .addHeader("Authorization", apiKey) // 智谱官方规范：无 Bearer 前缀
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "application/json")
                    .addHeader("Accept-Language", "en-US,en")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String jsonStr = response.body().string();
                    JsonNode root = objectMapper.readTree(jsonStr);

                    // 检查是否为按量付费用户无套餐：{"code":500,"msg":"当前用户不存在coding plan","success":false}
                    if (root.path("success").asBoolean(true) == false) {
                        String msg = root.path("msg").asText("").toLowerCase();
                        if (msg.contains("coding") || msg.contains("不存在") || msg.contains("not exist")) {
                            log.debug("智谱返回当前账号未开通 Coding Plan");
                            return null;
                        }
                    }

                    JsonNode dataNode = root.path("data");
                    if (dataNode.has("limits") && dataNode.path("limits").isArray()) {
                        return parseZhipuTokenTiers(dataNode);
                    }
                } else if (response.code() == 401) {
                    // 兼容部分代理要求 Bearer 的场景
                    Request retryReq = new Request.Builder()
                            .url(monitorUrl)
                            .addHeader("Authorization", "Bearer " + apiKey)
                            .addHeader("Content-Type", "application/json")
                            .addHeader("Accept-Language", "en-US,en")
                            .get()
                            .build();
                    try (Response retryResp = httpClient.newCall(retryReq).execute()) {
                        if (retryResp.isSuccessful() && retryResp.body() != null) {
                            JsonNode root = objectMapper.readTree(retryResp.body().string());
                            JsonNode dataNode = root.path("data");
                            if (dataNode.has("limits") && dataNode.path("limits").isArray()) {
                                return parseZhipuTokenTiers(dataNode);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("智谱 Coding Plan 额度查询异常: {}", e.getMessage());
        }
        return null;
    }

    /**
     * 对齐 CCSwitch parse_zhipu_token_tiers 解析逻辑
     * unit: 3 -> 5小时滚动窗口 (FiveHour)
     * unit: 6 -> 每周窗口 (Weekly)
     */
    private CodePlanQuotaInfoDto parseZhipuTokenTiers(JsonNode dataNode) {
        String level = dataNode.path("level").asText("");
        if (level != null && !level.isEmpty()) {
            level = level.substring(0, 1).toUpperCase() + level.substring(1).toLowerCase();
        } else {
            level = "Pro";
        }

        Double fiveHourPct = null;
        Long fiveHourResetTime = null;
        Long fiveHourTotal = null;
        Long fiveHourUsed = null;

        Double weeklyPct = null;
        Long weeklyResetTime = null;
        Long weeklyTotal = null;
        Long weeklyUsed = null;

        List<JsonNode> unclassified = new ArrayList<>();
        JsonNode limitsArray = dataNode.path("limits");

        for (JsonNode item : limitsArray) {
            String type = item.path("type").asText("");
            if (!type.equalsIgnoreCase("TOKENS_LIMIT") && !type.equalsIgnoreCase("CREDIT_LIMIT")) {
                continue;
            }

            int unit = item.path("unit").asInt(-1);
            double percentage = item.path("percentage").asDouble(0.0);
            long nextResetTime = item.path("nextResetTime").asLong(0L);
            long total = item.path("total").asLong(0L);
            long currentValue = item.path("currentValue").asLong(0L);

            if (unit == 3) {
                // 5小时窗口
                fiveHourPct = roundPercentage(percentage);
                fiveHourResetTime = nextResetTime > 0 ? nextResetTime : null;
                fiveHourTotal = total > 0 ? total : null;
                fiveHourUsed = currentValue > 0 ? currentValue : null;
            } else if (unit == 6) {
                // 每周窗口
                weeklyPct = roundPercentage(percentage);
                weeklyResetTime = nextResetTime > 0 ? nextResetTime : null;
                weeklyTotal = total > 0 ? total : null;
                weeklyUsed = currentValue > 0 ? currentValue : null;
            } else {
                unclassified.add(item);
            }
        }

        // 兜底启发式：根据 resetTime 升序填入空缺槽位
        unclassified.sort(Comparator.comparingLong(node -> node.path("nextResetTime").asLong(Long.MAX_VALUE)));
        for (JsonNode item : unclassified) {
            double pct = roundPercentage(item.path("percentage").asDouble(0.0));
            long rTime = item.path("nextResetTime").asLong(0L);
            long total = item.path("total").asLong(0L);
            long current = item.path("currentValue").asLong(0L);

            if (fiveHourPct == null) {
                fiveHourPct = pct;
                fiveHourResetTime = rTime > 0 ? rTime : null;
                fiveHourTotal = total > 0 ? total : null;
                fiveHourUsed = current > 0 ? current : null;
            } else if (weeklyPct == null) {
                weeklyPct = pct;
                weeklyResetTime = rTime > 0 ? rTime : null;
                weeklyTotal = total > 0 ? total : null;
                weeklyUsed = current > 0 ? current : null;
            }
        }

        if (fiveHourPct == null && weeklyPct == null) {
            return null;
        }

        return CodePlanQuotaInfoDto.builder()
                .planLevel(level)
                .quotaType("CODE_PLAN")
                .querySuccess(true)
                .message("智谱 GLM Coding Plan 专属订阅配额已同步")
                .fiveHourPercentage(fiveHourPct != null ? fiveHourPct : 0.0)
                .fiveHourTotal(fiveHourTotal)
                .fiveHourUsed(fiveHourUsed)
                .fiveHourNextResetTime(fiveHourResetTime)
                .fiveHourResetCountdown(formatCountdown(fiveHourResetTime))
                .weeklyPercentage(weeklyPct != null ? weeklyPct : 0.0)
                .weeklyTotal(weeklyTotal)
                .weeklyUsed(weeklyUsed)
                .weeklyNextResetTime(weeklyResetTime)
                .weeklyResetCountdown(formatCountdown(weeklyResetTime))
                .build();
    }

    /**
     * Kimi For Coding 套餐额度查询 (对齐 CCSwitch query_kimi)
     * 端点：https://api.kimi.com/coding/v1/usages
     */
    private CodePlanQuotaInfoDto queryKimiCodingPlan(String apiKey) {
        String url = "https://api.kimi.com/coding/v1/usages";
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Accept", "application/json")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode body = objectMapper.readTree(response.body().string());
                    Double fiveHourPct = null;
                    Long fiveHourResetTime = null;
                    Double weeklyPct = null;
                    Long weeklyResetTime = null;

                    // 5小时限额
                    if (body.has("limits") && body.path("limits").isArray()) {
                        for (JsonNode item : body.path("limits")) {
                            JsonNode detail = item.path("detail");
                            if (!detail.isMissingNode()) {
                                double limit = detail.path("limit").asDouble(1.0);
                                double remaining = detail.path("remaining").asDouble(0.0);
                                long resetTime = detail.path("resetTime").asLong(0L);
                                double used = Math.max(0.0, limit - remaining);
                                fiveHourPct = limit > 0 ? roundPercentage((used / limit) * 100.0) : 0.0;
                                fiveHourResetTime = resetTime > 0 ? (resetTime < 1_000_000_000_000L ? resetTime * 1000 : resetTime) : null;
                                break;
                            }
                        }
                    }

                    // 周限额
                    if (body.has("usage")) {
                        JsonNode usage = body.path("usage");
                        double limit = usage.path("limit").asDouble(1.0);
                        double remaining = usage.path("remaining").asDouble(0.0);
                        long resetTime = usage.path("resetTime").asLong(0L);
                        double used = Math.max(0.0, limit - remaining);
                        weeklyPct = limit > 0 ? roundPercentage((used / limit) * 100.0) : 0.0;
                        weeklyResetTime = resetTime > 0 ? (resetTime < 1_000_000_000_000L ? resetTime * 1000 : resetTime) : null;
                    }

                    if (fiveHourPct != null || weeklyPct != null) {
                        return CodePlanQuotaInfoDto.builder()
                                .planLevel("Coding")
                                .quotaType("CODE_PLAN")
                                .querySuccess(true)
                                .message("Moonshot Kimi For Coding 专属订阅配额已同步")
                                .fiveHourPercentage(fiveHourPct != null ? fiveHourPct : 0.0)
                                .fiveHourNextResetTime(fiveHourResetTime)
                                .fiveHourResetCountdown(formatCountdown(fiveHourResetTime))
                                .weeklyPercentage(weeklyPct != null ? weeklyPct : 0.0)
                                .weeklyNextResetTime(weeklyResetTime)
                                .weeklyResetCountdown(formatCountdown(weeklyResetTime))
                                .build();
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Kimi Coding Plan 额度探测跳过: {}", e.getMessage());
        }
        return null;
    }

    /**
     * MiniMax Coding Plan (Token Plan) 额度查询
     * 100% 对齐 CCSwitch query_minimax 与 parse_minimax_tiers
     *
     * 国内端点：https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains
     * 海外端点：https://api.minimax.io/v1/api/openplatform/coding_plan/remains
     * (注：api.minimax.cn 为新推理网关，无配额接口文档，必须请求 api.minimaxi.com)
     */
    private CodePlanQuotaInfoDto queryMiniMaxCodingPlan(String apiKey, String lowerUrl) {
        boolean isEn = lowerUrl.contains("minimax.io");
        String primaryDomain = isEn ? "api.minimax.io" : "api.minimaxi.com";
        String backupDomain = isEn ? "api.minimaxi.com" : "api.minimax.io";

        List<String> domains = List.of(primaryDomain, backupDomain);
        String lastErrorMsg = null;

        for (String domain : domains) {
            String url = "https://" + domain + "/v1/api/openplatform/coding_plan/remains";
            try {
                Request request = new Request.Builder()
                        .url(url)
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Accept", "application/json")
                        .addHeader("User-Agent", "Claude-Code/1.0.0 (cc-switch-compatible)")
                        .get()
                        .build();

                try (Response response = httpClient.newCall(request).execute()) {
                    int httpCode = response.code();
                    if (httpCode == 401 || httpCode == 403) {
                        return CodePlanQuotaInfoDto.builder()
                                .querySuccess(false)
                                .quotaType("UNSUPPORTED")
                                .planLevel("鉴权未通过")
                                .message("MiniMax 鉴权失败 (HTTP " + httpCode + ")：API Key 无效或未开通 Coding Plan")
                                .fiveHourPercentage(0.0)
                                .weeklyPercentage(0.0)
                                .build();
                    }

                    if (response.isSuccessful() && response.body() != null) {
                        String bodyStr = response.body().string();
                        JsonNode root = objectMapper.readTree(bodyStr);

                        // 1. 检查业务错误 (base_resp.status_code != 0)
                        if (root.has("base_resp")) {
                            JsonNode baseResp = root.get("base_resp");
                            int statusCode = baseResp.path("status_code").asInt(0);
                            if (statusCode != 0) {
                                String statusMsg = baseResp.path("status_msg").asText("Unknown error");
                                lastErrorMsg = "MiniMax API 业务提示 (" + statusCode + "): " + statusMsg;
                                log.debug("MiniMax 配额业务错误: code={}, msg={}", statusCode, statusMsg);
                                continue;
                            }
                        }

                        // 2. 对齐 CCSwitch parse_minimax_tiers 解析 model_remains
                        CodePlanQuotaInfoDto quota = parseMinimaxTiers(root);
                        if (quota != null) {
                            return quota;
                        }
                    } else {
                        lastErrorMsg = "HTTP " + httpCode;
                    }
                }
            } catch (Exception e) {
                log.debug("MiniMax 域名 {} 额度请求异常: {}", domain, e.getMessage());
                lastErrorMsg = e.getMessage();
            }
        }

        if (lastErrorMsg != null) {
            return CodePlanQuotaInfoDto.builder()
                    .querySuccess(false)
                    .quotaType("UNSUPPORTED")
                    .planLevel("未获取到配额")
                    .message("MiniMax 配额查询未成功: " + lastErrorMsg)
                    .fiveHourPercentage(0.0)
                    .weeklyPercentage(0.0)
                    .build();
        }

        return null;
    }

    /**
     * 对齐 CCSwitch parse_minimax_tiers 算法：
     * 从 model_remains 列表中提取 general 编程模型，跳过 video 等非编程模型
     */
    public CodePlanQuotaInfoDto parseMinimaxTiers(JsonNode root) {
        if (!root.has("model_remains") || !root.path("model_remains").isArray()) {
            return null;
        }

        JsonNode targetItem = null;
        for (JsonNode item : root.path("model_remains")) {
            String modelName = item.path("model_name").asText("");
            if ("general".equalsIgnoreCase(modelName)) {
                targetItem = item;
                break;
            }
        }

        // 若没有叫 general 的模型，查找第一个非 video 的条目
        if (targetItem == null) {
            for (JsonNode item : root.path("model_remains")) {
                String modelName = item.path("model_name").asText("");
                if (!"video".equalsIgnoreCase(modelName)) {
                    targetItem = item;
                    break;
                }
            }
        }

        if (targetItem == null) {
            return null;
        }

        Double fiveHourUsedPct = null;
        Long fiveHourResetMs = null;

        Double weeklyUsedPct = null;
        Long weeklyResetMs = null;
        String weeklyCountdown = null;

        // 1. 5h 桶: current_interval_remaining_percent (剩余百分比 -> 已用百分比)
        if (targetItem.has("current_interval_remaining_percent") && !targetItem.get("current_interval_remaining_percent").isNull()) {
            double remainPct = targetItem.path("current_interval_remaining_percent").asDouble(100.0);
            if (remainPct <= 1.0 && remainPct > 0.0) {
                remainPct = remainPct * 100.0;
            }
            fiveHourUsedPct = roundPercentage(Math.max(0.0, 100.0 - remainPct));

            long endTime = targetItem.path("end_time").asLong(0L);
            if (endTime > 0) {
                fiveHourResetMs = (endTime < 1_000_000_000_000L) ? endTime * 1000L : endTime;
            } else {
                long remainsTime = targetItem.path("remains_time").asLong(0L);
                if (remainsTime > 0) {
                    fiveHourResetMs = System.currentTimeMillis() + remainsTime;
                }
            }
        }

        // 2. 周桶: status=1 正常计时; status=2 周额度已耗尽; status=3 无周限额套餐
        int weeklyStatus = targetItem.path("current_weekly_status").asInt(-1);
        if (weeklyStatus == 1 || weeklyStatus == 2) {
            if (targetItem.has("current_weekly_remaining_percent") && !targetItem.get("current_weekly_remaining_percent").isNull()) {
                double remainPct = targetItem.path("current_weekly_remaining_percent").asDouble(100.0);
                if (remainPct <= 1.0 && remainPct > 0.0) {
                    remainPct = remainPct * 100.0;
                }
                weeklyUsedPct = (weeklyStatus == 2) ? 100.0 : roundPercentage(Math.max(0.0, 100.0 - remainPct));

                long weeklyEndTime = targetItem.path("weekly_end_time").asLong(0L);
                if (weeklyEndTime > 0) {
                    weeklyResetMs = (weeklyEndTime < 1_000_000_000_000L) ? weeklyEndTime * 1000L : weeklyEndTime;
                    weeklyCountdown = formatCountdown(weeklyResetMs);
                } else {
                    long weeklyRemainsTime = targetItem.path("weekly_remains_time").asLong(0L);
                    if (weeklyRemainsTime > 0) {
                        weeklyResetMs = System.currentTimeMillis() + weeklyRemainsTime;
                        weeklyCountdown = formatCountdown(weeklyResetMs);
                    }
                }
            }
        } else if (weeklyStatus == 3) {
            // 无周限额套餐 (对齐 CCSwitch: status=3 说明该套餐无周限额)
            weeklyUsedPct = 0.0;
            weeklyCountdown = "无周限额限制 (不限额度)";
        }

        if (fiveHourUsedPct == null && weeklyUsedPct == null) {
            return null;
        }

        return CodePlanQuotaInfoDto.builder()
                .planLevel("MiniMax TokenPlan")
                .quotaType("CODE_PLAN")
                .querySuccess(true)
                .message("MiniMax Token Plan 套餐额度已成功同步")
                .fiveHourPercentage(fiveHourUsedPct != null ? fiveHourUsedPct : 0.0)
                .fiveHourNextResetTime(fiveHourResetMs)
                .fiveHourResetCountdown(formatCountdown(fiveHourResetMs))
                .weeklyPercentage(weeklyUsedPct != null ? weeklyUsedPct : 0.0)
                .weeklyNextResetTime(weeklyResetMs)
                .weeklyResetCountdown(weeklyCountdown != null ? weeklyCountdown : formatCountdown(weeklyResetMs))
                .build();
    }

    /**
     * DeepSeek 账户余额查询 (兼容按量付费场景)
     */
    private CodePlanQuotaInfoDto queryDeepSeekBalance(String apiKey) {
        String url = "https://api.deepseek.com/user/balance";
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Accept", "application/json")
                    .get()
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonNode root = objectMapper.readTree(response.body().string());
                    if (root.path("is_available").asBoolean(true) && root.has("balance_infos")) {
                        JsonNode first = root.path("balance_infos").get(0);
                        if (first != null) {
                            String currency = first.path("currency").asText("CNY");
                            String total = first.path("total_balance").asText("0.00");
                            String granted = first.path("granted_balance").asText("0.00");
                            String toppedUp = first.path("topped_up_balance").asText("0.00");

                            String desc = total + " " + currency + " (充值: " + toppedUp + " / 赠券: " + granted + ")";
                            return CodePlanQuotaInfoDto.builder()
                                    .planLevel("DeepSeek 按量账户")
                                    .quotaType("BALANCE")
                                    .balanceInfo(desc)
                                    .querySuccess(true)
                                    .message("DeepSeek 账户余额查询成功: " + desc)
                                    .fiveHourPercentage(0.0)
                                    .weeklyPercentage(0.0)
                                    .build();
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("DeepSeek 余额查询跳过: {}", e.getMessage());
        }
        return null;
    }

    /**
     * 智能解析重置时间：支持相对秒数 (如 10800s)、10位秒级时间戳以及13位毫秒级时间戳
     */
    private Long parseResetTimeToMs(JsonNode node, String... fieldNames) {
        for (String field : fieldNames) {
            if (node.has(field) && !node.get(field).isNull()) {
                long val = node.path(field).asLong(0L);
                if (val <= 0) continue;
                if (val < 10_000_000L) {
                    return System.currentTimeMillis() + (val * 1000L);
                }
                if (val < 1_000_000_000_000L) {
                    return val * 1000L;
                }
                return val;
            }
        }
        return null;
    }

    private String resolveAnthropicErrorMessage(int statusCode, String bodyStr, boolean isCodePlan) {
        String detailSnippet = extractSnippet(bodyStr);
        return switch (statusCode) {
            case 400 -> "请求格式错误 (HTTP 400 Bad Request)：" + detailSnippet;
            case 401 -> "认证失败 (HTTP 401 Unauthorized)：API Key 无效或未授权，请检查凭据是否正确";
            case 403 -> "访问被拒绝 (HTTP 403 Forbidden)：无权调用该模型或账号权限已被冻结";
            case 404 -> "端点不存在 (HTTP 404 Not Found)：请检查 Base URL 是否为有效的 Anthropic 兼容端点 (例如 /api/anthropic)";
            case 429 -> isCodePlan
                    ? "额度耗尽或调用受限 (HTTP 429 Too Many Requests)：当前 Code Plan 套餐限额已触顶，请查验下方进度条并等待周期重置"
                    : "请求受限 (HTTP 429 Too Many Requests)：模型调用频率超限或账号额度已耗尽";
            case 500, 502, 503, 504 -> "服务提供方发生故障 (HTTP " + statusCode + ")：模型上游服务端临时不可用，请稍后重试";
            default -> "接口调用返回异常状态 (HTTP " + statusCode + "): " + detailSnippet;
        };
    }

    private String extractSnippet(String body) {
        if (body == null || body.trim().isEmpty()) {
            return "无返回详细信息";
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node.has("error")) {
                JsonNode err = node.get("error");
                if (err.has("message")) {
                    return err.get("message").asText();
                }
            }
            if (node.has("msg")) {
                return node.get("msg").asText();
            }
            if (node.has("message")) {
                return node.get("message").asText();
            }
        } catch (Exception ignored) {
        }
        String clean = body.trim().replaceAll("\\s+", " ");
        return clean.length() > 120 ? clean.substring(0, 120) + "..." : clean;
    }

    private String formatCountdown(Long resetTime) {
        if (resetTime == null || resetTime <= 0) {
            return "—";
        }
        long diffMs = resetTime - System.currentTimeMillis();
        if (diffMs <= 0) {
            return "即将刷新";
        }
        long totalMinutes = diffMs / (1000 * 60);
        if (totalMinutes >= 24 * 60) {
            long days = totalMinutes / (24 * 60);
            long hours = (totalMinutes % (24 * 60)) / 60;
            return days + "天 " + hours + "小时";
        } else if (totalMinutes >= 60) {
            long hours = totalMinutes / 60;
            long mins = totalMinutes % 60;
            return hours + "小时 " + mins + "分钟";
        } else {
            return totalMinutes + "分钟";
        }
    }

    private Double roundPercentage(double val) {
        if (val < 0) return 0.0;
        if (val > 100.0) return 100.0;
        return Math.round(val * 10.0) / 10.0;
    }

    private String resolveApiKey(String provider, String paramKey) {
        if (paramKey != null && !paramKey.trim().isEmpty() && !paramKey.contains("***")) {
            return paramKey.trim();
        }
        return configService.getConfig(provider + "_API_KEY", "");
    }

    private String resolveBaseUrl(String provider, String paramUrl) {
        if (paramUrl != null && !paramUrl.trim().isEmpty()) {
            return paramUrl.trim();
        }
        String saved = configService.getConfig(provider + "_BASE_URL", "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        // 对齐 CCSwitch 的 Anthropic 兼容端点预设
        return switch (provider) {
            case "GLM" -> "https://open.bigmodel.cn/api/anthropic";
            case "DEEPSEEK" -> "https://api.deepseek.com/anthropic";
            case "MINIMAX" -> "https://api.minimax.cn/anthropic";
            case "KIMI" -> "https://api.moonshot.cn/anthropic";
            case "CLAUDE" -> "https://api.anthropic.com";
            case "GEMINI" -> "https://generativelanguage.googleapis.com";
            default -> "https://api.anthropic.com";
        };
    }

    private String resolveModelName(String provider, String paramModel) {
        if (paramModel != null && !paramModel.trim().isEmpty()) {
            return paramModel.trim();
        }
        String saved = configService.getConfig(provider + "_MODEL_NAME", "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        // 对齐上游真实可用的标准模型名称
        return switch (provider) {
            case "GLM" -> "glm-5.3";
            case "DEEPSEEK" -> "deepseek-chat";
            case "MINIMAX" -> "MiniMax-M3";
            case "KIMI" -> "kimi-k3.1-pro";
            case "CLAUDE" -> "claude-3-5-sonnet-20241022";
            case "GEMINI" -> "gemini-1.5-pro";
            default -> "claude-3-5-sonnet-20241022";
        };
    }

    /**
     * 剥离模型名称中的客户端上下文窗口标记（如 [1m]、[1M]、[128k]、[200k] 等）。
     * 上游各大模型 API 服务端并不识别此类本地客户端标记，必须剥离后发送才能正常请求。
     */
    public String sanitizeModelName(String modelName) {
        return LlmModelUtil.sanitizeModelName(modelName);
    }
}
