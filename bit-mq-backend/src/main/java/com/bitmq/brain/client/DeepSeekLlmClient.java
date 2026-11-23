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
@Service("deepSeekLlmClient")
@RequiredArgsConstructor
public class DeepSeekLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;
    private final LocalQuantBrainEngine localQuantEngine;

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "DEEPSEEK";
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

        String apiKey = configService.getConfig("DEEPSEEK_API_KEY", "");
        String rawBaseUrl = configService.getConfig("DEEPSEEK_BASE_URL", "https://api.deepseek.com/v1");
        String rawModel = configService.getConfig("DEEPSEEK_MODEL_NAME", "deepseek-chat");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("DeepSeek API Key 未配置，启用内建高精量化推演引擎评估 {}", effectiveSymbol);
            return localQuantEngine.evaluate("DEEPSEEK", modelName, effectiveSymbol, snapshot);
        }

        try {
            String targetUrl = normalizeDeepSeekUrl(rawBaseUrl);

            String jsonBody = String.format("""
                {
                  "model": "%s",
                  "messages": [
                    {"role": "system", "content": %s},
                    {"role": "user", "content": %s}
                  ],
                  "temperature": 0.2,
                  "response_format": {"type": "json_object"}
                }
                """, modelName, objectMapper.writeValueAsString(systemPrompt), objectMapper.writeValueAsString(userPrompt));

            RequestBody body = RequestBody.create(jsonBody, MediaType.parse("application/json; charset=utf-8"));
            Request request = new Request.Builder()
                    .url(targetUrl)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = root.path("choices").get(0).path("message").path("content").asText();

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
                    String parsedSymbol = decisionNode.path("targetSymbol").asText(effectiveSymbol);
                    int parsedConfidence = decisionNode.path("confidence").asInt(75);
                    int parsedLeverage = decisionNode.path("suggestedLeverage").asInt(5);
                    String parsedRegime = decisionNode.path("marketRegime").asText("TRENDING_UP");
                    String parsedReasoning = decisionNode.path("reasoning").asText();
                    String parsedRisk = decisionNode.path("riskWarning").asText("注意盘口异动并严格止损");

                    if (parsedReasoning == null || parsedReasoning.trim().isEmpty()) {
                        parsedReasoning = String.format("DeepSeek模型对 %s 综合指标推演判定：%s", effectiveSymbol, parsedDecision);
                    }

                    return LlmDecisionDto.builder()
                            .decision(parsedDecision)
                            .targetSymbol(parsedSymbol)
                            .confidence(parsedConfidence)
                            .suggestedLeverage(parsedLeverage)
                            .marketRegime(parsedRegime)
                            .reasoning(parsedReasoning)
                            .riskWarning(parsedRisk)
                            .primaryProvider("DEEPSEEK(" + modelName + ")")
                            .rawResponse(content)
                            .build();
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("DeepSeek 接口请求返回错误 [HTTP {}]: {}", response.code(), err);
                }
            }
        } catch (Exception e) {
            log.warn("DeepSeek 接口调用异常: {}", e.getMessage());
        }

        return localQuantEngine.evaluate("DEEPSEEK", modelName + "-Fallback", effectiveSymbol, snapshot);
    }

    private String normalizeDeepSeekUrl(String rawBaseUrl) {
        if (rawBaseUrl == null || rawBaseUrl.trim().isEmpty()) {
            return "https://api.deepseek.com/chat/completions";
        }
        String clean = rawBaseUrl.trim().replaceAll("/+$", "");
        // 纠正误填的 /anthropic 路径
        clean = clean.replaceAll("/anthropic$", "");
        if (clean.endsWith("/chat/completions")) {
            return clean;
        }
        return clean + "/chat/completions";
    }
}
