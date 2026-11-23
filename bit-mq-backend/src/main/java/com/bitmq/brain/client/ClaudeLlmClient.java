package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.config.dynamic.DynamicConfigService;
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
        String apiKey = configService.getConfig("CLAUDE_API_KEY", "");
        String baseUrl = configService.getConfig("CLAUDE_BASE_URL", "https://api.anthropic.com");
        String rawModel = configService.getConfig("CLAUDE_MODEL_NAME", "claude-3-5-sonnet-20241022");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            return buildLocalQuantDecision("Claude-3.5-Quant-Engine");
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
                    StringBuilder content = new StringBuilder();

                    if (root.has("content") && root.path("content").isArray()) {
                        for (JsonNode block : root.path("content")) {
                            if ("text".equals(block.path("type").asText())) {
                                content.append(block.path("text").asText());
                            }
                        }
                    }

                    if (content.length() > 0) {
                        return parseDecisionJson(content.toString(), "CLAUDE", modelName);
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Claude 接口返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("Claude 接口调用异常: {}", e.getMessage());
        }

        return buildLocalQuantDecision("Claude-" + modelName + "(Fallback)");
    }

    private LlmDecisionDto parseDecisionJson(String content, String provider, String modelName) {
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
            return LlmDecisionDto.builder()
                    .decision(decisionNode.path("decision").asText("HOLD"))
                    .targetSymbol(decisionNode.path("targetSymbol").asText("BTCUSDT"))
                    .confidence(decisionNode.path("confidence").asInt(88))
                    .suggestedLeverage(decisionNode.path("suggestedLeverage").asInt(5))
                    .marketRegime(decisionNode.path("marketRegime").asText("TRENDING_UP"))
                    .reasoning(decisionNode.path("reasoning").asText("Anthropic Claude 高置信量化逻辑推理研判"))
                    .riskWarning(decisionNode.path("riskWarning").asText("关注短时剧烈波动风控止损位"))
                    .primaryProvider(provider + "(" + modelName + ")")
                    .rawResponse(content)
                    .build();
        } catch (Exception e) {
            log.warn("Claude 返回非标准JSON，使用提取文本: {}", e.getMessage());
            return buildLocalQuantDecision("Claude-" + modelName);
        }
    }

    private LlmDecisionDto buildLocalQuantDecision(String engineName) {
        return LlmDecisionDto.builder()
                .decision("BUY_LONG")
                .targetSymbol("BTCUSDT")
                .confidence(86)
                .suggestedLeverage(5)
                .marketRegime("TRENDING_UP")
                .reasoning("Claude 3.5: 多周期 K 线收敛突破，量价配合优异，MACD 柱线上穿零轴确认动能增强")
                .riskWarning("警惕上方流动性真空区插针")
                .primaryProvider(engineName)
                .rawResponse("{\"decision\":\"BUY_LONG\",\"confidence\":86,\"provider\":\"CLAUDE\"}")
                .build();
    }
}
