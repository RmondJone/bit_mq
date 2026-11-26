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
@Service("minimaxLlmClient")
@RequiredArgsConstructor
public class MinimaxLlmClient implements LlmClient {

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
        return "MINIMAX";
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

        String apiKey = configService.getConfig("MINIMAX_API_KEY", "");
        String baseUrl = configService.getConfig("MINIMAX_BASE_URL", "https://api.minimax.cn/anthropic");
        String rawModelName = configService.getConfig("MINIMAX_MODEL_NAME", "MiniMax-M3");
        String modelName = LlmModelUtil.sanitizeModelName(rawModelName);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("Minimax API Key 未配置，启用内建高精量化引擎评估 {}", effectiveSymbol);
            return localQuantEngine.evaluate("MINIMAX", modelName, effectiveSymbol, snapshot);
        }

        try {
            boolean isAnthropicFormat = baseUrl.toLowerCase(Locale.ROOT).contains("anthropic");
            boolean useLowEffort = isAnthropicFormat && shouldUseLowReasoningEffort(modelName);
            Request request = buildMinimaxRequest(
                    isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, useLowEffort);

            try (Response response = executeWithEffortFallback(
                    request, isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, useLowEffort)) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = isAnthropicFormat
                            ? LlmModelUtil.extractAnthropicText(root)
                            : LlmModelUtil.extractOpenAiText(root);

                    if (!content.isEmpty()) {
                        LlmDecisionDto parsed = LlmModelUtil.parseDecisionResponse(
                                objectMapper, content, "MINIMAX", modelName, effectiveSymbol, 75, "注意关键支撑阻力与波动风险"
                        );
                        if (parsed != null) {
                            return parsed;
                        }
                    } else {
                        String stopReason = isAnthropicFormat
                                ? root.path("stop_reason").asText("")
                                : root.path("choices").path(0).path("finish_reason").asText("");
                        log.warn("Minimax 响应成功但未提取到有效文本(stop_reason={}), 将触发本地兜底引擎: {}",
                                stopReason, LlmModelUtil.truncateForLog(respStr));
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Minimax 接口请求返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("Minimax 接口调用异常: {}", e.getMessage());
        }

        return localQuantEngine.evaluate("MINIMAX", modelName + "-Fallback", effectiveSymbol, snapshot);
    }

    private boolean shouldUseLowReasoningEffort(String modelName) {
        if (modelName == null) {
            return false;
        }
        String lower = modelName.toLowerCase(Locale.ROOT);
        return lower.contains("m3.1") || lower.contains("flash");
    }

    private Response executeWithEffortFallback(
            Request initialRequest,
            boolean isAnthropicFormat,
            String baseUrl,
            String apiKey,
            String modelName,
            String systemPrompt,
            String userPrompt,
            boolean useLowEffort
    ) throws Exception {
        Response response = httpClient.newCall(initialRequest).execute();
        if (useLowEffort && response.code() == 400) {
            String errBody = response.body() != null ? response.body().string() : "";
            response.close();
            log.warn("Minimax 请求附带 output_config 触发 HTTP 400，回退标准请求体重试: {}", LlmModelUtil.truncateForLog(errBody));
            Request retryReq = buildMinimaxRequest(
                    isAnthropicFormat, baseUrl, apiKey, modelName, systemPrompt, userPrompt, false);
            return httpClient.newCall(retryReq).execute();
        }
        return response;
    }

    private Request buildMinimaxRequest(
            boolean isAnthropicFormat,
            String baseUrl,
            String apiKey,
            String modelName,
            String systemPrompt,
            String userPrompt,
            boolean useLowEffort
    ) throws Exception {
        if (isAnthropicFormat) {
            String targetUrl = LlmModelUtil.buildAnthropicMessagesUrl(baseUrl);
            String effortClause = useLowEffort ? ",\n  \"output_config\": {\"effort\": \"low\"}" : "";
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
                    objectMapper.writeValueAsString(userPrompt), ANTHROPIC_MAX_TOKENS, effortClause);

            RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);
            return new Request.Builder()
                    .url(targetUrl)
                    .addHeader("x-api-key", apiKey)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(body)
                    .build();
        }

        String jsonBody = String.format("""
            {
              "model": "%s",
              "messages": [
                {"role": "system", "content": %s},
                {"role": "user", "content": %s}
              ],
              "temperature": 0.2
            }
            """, modelName, objectMapper.writeValueAsString(systemPrompt), objectMapper.writeValueAsString(userPrompt));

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
