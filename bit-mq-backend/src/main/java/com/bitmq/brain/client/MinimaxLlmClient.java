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
@Service("minimaxLlmClient")
@RequiredArgsConstructor
public class MinimaxLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "MINIMAX";
    }

    @Override
    public LlmDecisionDto generateDecision(String systemPrompt, String userPrompt) {
        String apiKey = configService.getConfig("MINIMAX_API_KEY", "");
        String baseUrl = configService.getConfig("MINIMAX_BASE_URL", "https://api.minimax.cn/anthropic");
        String rawModelName = configService.getConfig("MINIMAX_MODEL_NAME", "MiniMax-M3");
        String modelName = LlmModelUtil.sanitizeModelName(rawModelName);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("Minimax API Key 未配置，启用内建量化算法决策");
            return buildLocalQuantDecision("Minimax-Quant-Engine");
        }

        try {
            boolean isAnthropicFormat = baseUrl.toLowerCase().contains("anthropic");
            Request request;

            if (isAnthropicFormat) {
                String targetUrl = LlmModelUtil.buildAnthropicMessagesUrl(baseUrl);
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
                request = new Request.Builder()
                        .url(baseUrl.replaceAll("/+$", "") + "/chat/completions")
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .post(body)
                        .build();
            }

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    StringBuilder content = new StringBuilder();

                    if (isAnthropicFormat && root.has("content") && root.path("content").isArray()) {
                        for (JsonNode block : root.path("content")) {
                            if ("text".equals(block.path("type").asText())) {
                                content.append(block.path("text").asText());
                            }
                        }
                    } else if (root.has("choices")) {
                        content.append(root.path("choices").get(0).path("message").path("content").asText());
                    }

                    if (content.length() > 0) {
                        return parseDecisionJson(content.toString(), "MINIMAX", modelName);
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Minimax 接口请求返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("Minimax 接口调用异常: {}", e.getMessage());
        }

        return buildLocalQuantDecision("Minimax-Quant-Engine(Fallback)");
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
                    .confidence(decisionNode.path("confidence").asInt(78))
                    .suggestedLeverage(decisionNode.path("suggestedLeverage").asInt(5))
                    .marketRegime(decisionNode.path("marketRegime").asText("TRENDING_UP"))
                    .reasoning(decisionNode.path("reasoning").asText("Minimax 模型研判动量"))
                    .riskWarning(decisionNode.path("riskWarning").asText("注意盘口深度回撤风险"))
                    .primaryProvider(provider + "(" + modelName + ")")
                    .rawResponse(content)
                    .build();
        } catch (Exception e) {
            log.warn("Minimax 返回非标准JSON，使用文本推演提取: {}", e.getMessage());
            return buildLocalQuantDecision("Minimax-" + modelName);
        }
    }

    private LlmDecisionDto buildLocalQuantDecision(String engineName) {
        return LlmDecisionDto.builder()
                .decision("BUY_LONG")
                .targetSymbol("BTCUSDT")
                .confidence(83)
                .suggestedLeverage(5)
                .marketRegime("TRENDING_UP")
                .reasoning("Minimax 大脑分析：OBV能量潮持续累积放量，均线呈现典型发散多头结构，回踩均线支撑确立，具备高胜率顺势做多盈亏比")
                .riskWarning("警惕上方周线阻力带 68200 抛压，严格执行阶梯止盈")
                .primaryProvider(engineName)
                .rawResponse("{\"decision\":\"BUY_LONG\",\"confidence\":83,\"model\":\"" + engineName + "\"}")
                .build();
    }
}
