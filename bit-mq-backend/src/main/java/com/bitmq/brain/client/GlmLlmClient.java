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

import java.util.concurrent.TimeUnit;

@Slf4j
@Service("glmLlmClient")
@RequiredArgsConstructor
public class GlmLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;
    private final LocalQuantBrainEngine localQuantEngine;

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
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
            boolean isAnthropicFormat = baseUrl.toLowerCase().contains("anthropic");
            Request request;

            if (isAnthropicFormat) {
                String cleanBase = baseUrl.replaceAll("/+$", "");
                String targetUrl = cleanBase.endsWith("/v1/messages") ? cleanBase
                        : (cleanBase.endsWith("/v1") ? cleanBase + "/messages" : cleanBase + "/v1/messages");
                while (targetUrl.contains("/v1/v1")) {
                    targetUrl = targetUrl.replace("/v1/v1", "/v1");
                }

                String jsonBody = String.format("""
                    {
                      "model": "%s",
                      "system": %s,
                      "messages": [
                        {"role": "user", "content": %s}
                      ],
                      "max_tokens": 1024,
                      "temperature": 0.2
                    }
                    """, modelName, objectMapper.writeValueAsString(systemPrompt), objectMapper.writeValueAsString(userPrompt));

                RequestBody body = RequestBody.create(jsonBody, JSON_MEDIA_TYPE);
                request = new Request.Builder()
                        .url(targetUrl)
                        .addHeader("x-api-key", apiKey)
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .addHeader("anthropic-version", "2023-06-01")
                        .post(body)
                        .build();
            } else {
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

                request = new Request.Builder()
                        .url(targetUrl)
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .post(body)
                        .build();
            }

            log.info("GLM 发起推演请求: targetUrl={}, model={}, isAnthropicFormat={}", request.url(), modelName, isAnthropicFormat);
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = "";

                    // 兼容 Anthropic content 数组
                    JsonNode contentArr = root.path("content");
                    if (contentArr.isArray() && contentArr.size() > 0) {
                        content = contentArr.get(0).path("text").asText();
                    }

                    // 兼容 OpenAI choices 数组
                    if (content.isEmpty()) {
                        JsonNode choices = root.path("choices");
                        if (choices.isArray() && choices.size() > 0) {
                            content = choices.get(0).path("message").path("content").asText();
                        }
                    }

                    // 兼容直接 text 字段
                    if (content.isEmpty()) {
                        content = root.path("text").asText("");
                    }

                    if (!content.isEmpty()) {
                        log.info("GLM 大模型响应成功，提取到推演决策文本，长度: {}", content.length());
                        return parseDecisionJson(content, "GLM", modelName, effectiveSymbol);
                    } else {
                        log.warn("GLM 响应成功但未能提取到有效 content: {}", respStr);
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

    private LlmDecisionDto parseDecisionJson(String content, String provider, String modelName, String fallbackSymbol) {
        try {
            String cleanJson = content.trim();
            if (cleanJson.startsWith("```json")) {
                cleanJson = cleanJson.substring(7);
            } else if (cleanJson.startsWith("```")) {
                cleanJson = cleanJson.substring(3);
            }
            if (cleanJson.endsWith("```")) {
                cleanJson = cleanJson.substring(0, cleanJson.length() - 3);
            }
            cleanJson = cleanJson.trim();

            JsonNode decisionNode = objectMapper.readTree(cleanJson);
            String parsedDecision = decisionNode.path("decision").asText("HOLD");
            String parsedSymbol = decisionNode.path("targetSymbol").asText(fallbackSymbol);
            int parsedConfidence = decisionNode.path("confidence").asInt(82);
            int parsedLeverage = decisionNode.path("suggestedLeverage").asInt(5);
            String parsedRegime = decisionNode.path("marketRegime").asText("TRENDING_UP");
            String parsedReasoning = decisionNode.path("reasoning").asText();
            String parsedRisk = decisionNode.path("riskWarning").asText("注意阻力位急速回踩");

            if (parsedReasoning == null || parsedReasoning.trim().isEmpty()) {
                parsedReasoning = String.format("GLM模型对 %s 综合指标推演判定：%s", fallbackSymbol, parsedDecision);
            }

            return LlmDecisionDto.builder()
                    .decision(parsedDecision)
                    .targetSymbol(parsedSymbol)
                    .confidence(parsedConfidence)
                    .suggestedLeverage(parsedLeverage)
                    .marketRegime(parsedRegime)
                    .reasoning(parsedReasoning)
                    .riskWarning(parsedRisk)
                    .primaryProvider(provider + "(" + modelName + ")")
                    .rawResponse(content)
                    .build();
        } catch (Exception e) {
            log.warn("GLM 返回非标准JSON，使用文本推演提取: {}", e.getMessage());
            return localQuantEngine.evaluate(provider, modelName, fallbackSymbol, null);
        }
    }
}
