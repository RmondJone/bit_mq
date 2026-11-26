package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.engine.LocalQuantBrainEngine;
import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.market.model.MarketSnapshot;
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

import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service("glmLlmClient")
@RequiredArgsConstructor
public class GlmLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;
    private final LocalQuantBrainEngine localQuantEngine;

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private static final int ANTHROPIC_MAX_TOKENS = 16384;

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "GLM";
    }

    @Override
    public LlmDecisionDto generateDecision(String systemPrompt, String userPrompt) {
        return generateDecision(systemPrompt, userPrompt, null, "BTCUSDT");
    }

    @Override
    public LlmDecisionDto generateDecision(String systemPrompt, String userPrompt, MarketSnapshot snapshot, String symbol) {
        String effectiveSymbol = (symbol != null && !symbol.trim().isEmpty())
                ? symbol.trim().toUpperCase()
                : (snapshot != null && snapshot.getSymbol() != null ? snapshot.getSymbol().trim().toUpperCase() : "BTCUSDT");

        String apiKey = configService.getConfig("GLM_API_KEY", "");
        String baseUrl = configService.getConfig("GLM_BASE_URL", "https://open.bigmodel.cn/api/anthropic");
        String rawModel = configService.getConfig("GLM_MODEL_NAME", "glm-5.3");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("GLM (智谱) API Key 未配置，启用内建高精量化引擎评估 {}", effectiveSymbol);
            return localQuantEngine.evaluate("GLM", modelName, effectiveSymbol, snapshot);
        }

        try {
            boolean isAnthropicFormat = baseUrl.toLowerCase(Locale.ROOT).contains("anthropic");
            boolean applyThinkingLimit = shouldLimitThinking(modelName);
            Request request = buildGlmRequest(
                    isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, applyThinkingLimit);

            log.info("GLM 发起推演请求: targetUrl={}, model={}, isAnthropicFormat={}, limitThinking={}",
                    request.url(), modelName, isAnthropicFormat, applyThinkingLimit);
            try (Response response = executeWithThinkingFallback(
                    request, isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, applyThinkingLimit)) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = LlmModelUtil.extractAnthropicText(root);

                    // 兼容 OpenAI choices 数组
                    if (content.isEmpty()) {
                        content = LlmModelUtil.extractOpenAiText(root);
                    }

                    // 兼容直接 text 字段
                    if (content.isEmpty()) {
                        content = root.path("text").asText("").trim();
                    }

                    if (!content.isEmpty()) {
                        log.info("GLM 大模型响应成功，提取到推演决策文本，长度: {}", content.length());
                        LlmDecisionDto parsed = LlmModelUtil.parseDecisionResponse(
                                objectMapper, content, "GLM", modelName, effectiveSymbol, 75, "注意支撑阻力位与波动风险"
                        );
                        if (parsed != null) {
                            return parsed;
                        }
                    } else {
                        log.warn("GLM 响应成功但未能提取到有效 content(stop_reason={}): {}",
                                root.path("stop_reason").asText(""), LlmModelUtil.truncateForLog(respStr));
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("GLM 接口请求返回错误 [HTTP {}]: {}", response.code(), err);
                }
            }
        } catch (Exception e) {
            log.warn("GLM 接口调用异常: {}", e.getMessage(), e);
        }

        return localQuantEngine.evaluate("GLM", modelName + "-Fallback", effectiveSymbol, snapshot);
    }

    private boolean shouldLimitThinking(String modelName) {
        if (modelName == null) {
            return false;
        }
        String lower = modelName.toLowerCase(Locale.ROOT);
        return lower.contains("glm-4.5")
                || lower.contains("glm-4.6")
                || lower.contains("glm-4.7")
                || lower.contains("glm-5")
                || lower.contains("z1");
    }

    private boolean isGlm5Series(String modelName) {
        return modelName != null && modelName.toLowerCase(Locale.ROOT).contains("glm-5");
    }

    private Response executeWithThinkingFallback(
            Request initialRequest,
            boolean isAnthropicFormat,
            String baseUrl,
            String apiKey,
            String modelName,
            String systemPrompt,
            String userPrompt,
            boolean applyThinkingLimit
    ) throws Exception {
        Response response = httpClient.newCall(initialRequest).execute();
        if (applyThinkingLimit && response.code() == 400) {
            String errBody = response.body() != null ? response.body().string() : "";
            response.close();
            log.warn("GLM 请求附带思考限制参数触发 HTTP 400，回退标准请求体重试: {}", LlmModelUtil.truncateForLog(errBody));
            Request retryReq = buildGlmRequest(
                    isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, false);
            return httpClient.newCall(retryReq).execute();
        }
        return response;
    }

    private Request buildGlmRequest(
            boolean isAnthropicFormat,
            String baseUrl,
            String apiKey,
            String modelName,
            String systemPrompt,
            String userPrompt,
            boolean applyThinkingLimit
    ) throws Exception {
        boolean glm5 = isGlm5Series(modelName);
        if (isAnthropicFormat) {
            String targetUrl = LlmModelUtil.buildAnthropicMessagesUrl(baseUrl);
            String thinkingClause = "";
            if (applyThinkingLimit) {
                thinkingClause = glm5
                        ? ",\n  \"output_config\": {\"effort\": \"low\"}"
                        : ",\n  \"thinking\": {\"type\": \"disabled\"}";
            }
            String jsonBody = String.format("""
                {
                  "model": "%s",
                  "system": %s,
                  "messages": [
                    {"role": "user", "content": %s}
                  ],
                  "max_tokens": %d,
                  "temperature": 0.2%s
                }
                """, modelName, objectMapper.writeValueAsString(systemPrompt),
                    objectMapper.writeValueAsString(userPrompt), ANTHROPIC_MAX_TOKENS, thinkingClause);

            RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);
            return new Request.Builder()
                    .url(targetUrl)
                    .addHeader("x-api-key", apiKey)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(body)
                    .build();
        }

        String thinkingClause = "";
        if (applyThinkingLimit) {
            // GLM-5.3 等强制思考模型拒绝 thinking=disabled，仅支持 reasoning_effort=low；GLM-4.x 可直接关闭思考
            thinkingClause = glm5
                    ? ",\n  \"reasoning_effort\": \"low\""
                    : ",\n  \"thinking\": {\"type\": \"disabled\"}";
        }
        String jsonBody = String.format("""
            {
              "model": "%s",
              "messages": [
                {"role": "system", "content": %s},
                {"role": "user", "content": %s}
              ],
              "temperature": 0.2%s
            }
            """, modelName, objectMapper.writeValueAsString(systemPrompt),
                objectMapper.writeValueAsString(userPrompt), thinkingClause);

        RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);
        String cleanBase = baseUrl.replaceAll("/+$", "");
        String targetUrl = cleanBase.endsWith("/chat/completions") ? cleanBase : cleanBase + "/chat/completions";

        return new Request.Builder()
                .url(targetUrl)
                .addHeader("Authorization", "Bearer " + apiKey)
                .post(body)
                .build();
    }
}
