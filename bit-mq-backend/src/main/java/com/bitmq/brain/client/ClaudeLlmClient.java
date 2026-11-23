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
@Service("claudeLlmClient")
@RequiredArgsConstructor
public class ClaudeLlmClient implements LlmClient {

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
        return "CLAUDE";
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

        String apiKey = configService.getConfig("CLAUDE_API_KEY", "");
        String baseUrl = configService.getConfig("CLAUDE_BASE_URL", "https://api.anthropic.com");
        String rawModel = configService.getConfig("CLAUDE_MODEL_NAME", "claude-3-5-sonnet-20241022");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            return localQuantEngine.evaluate("CLAUDE", modelName, effectiveSymbol, snapshot);
        }

        try {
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
            Request request = new Request.Builder()
                    .url(targetUrl)
                    .addHeader("x-api-key", apiKey)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = "";
                    JsonNode contentArr = root.path("content");
                    if (contentArr.isArray() && contentArr.size() > 0) {
                        content = contentArr.get(0).path("text").asText();
                    }

                    if (!content.isEmpty()) {
                        return parseDecisionJson(content, "CLAUDE", modelName, effectiveSymbol);
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Claude 接口请求返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("Claude 接口调用异常: {}", e.getMessage());
        }

        return localQuantEngine.evaluate("CLAUDE", modelName + "-Fallback", effectiveSymbol, snapshot);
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
            int parsedConfidence = decisionNode.path("confidence").asInt(86);
            int parsedLeverage = decisionNode.path("suggestedLeverage").asInt(5);
            String parsedRegime = decisionNode.path("marketRegime").asText("TRENDING_UP");
            String parsedReasoning = decisionNode.path("reasoning").asText();
            String parsedRisk = decisionNode.path("riskWarning").asText("警惕上方流动性真空区插针");

            if (parsedReasoning == null || parsedReasoning.trim().isEmpty()) {
                parsedReasoning = String.format("Claude模型对 %s 综合指标推演判定：%s", fallbackSymbol, parsedDecision);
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
            log.warn("Claude 返回非标准JSON，使用本地量化推演提取: {}", e.getMessage());
            return localQuantEngine.evaluate(provider, modelName, fallbackSymbol, null);
        }
    }
}
