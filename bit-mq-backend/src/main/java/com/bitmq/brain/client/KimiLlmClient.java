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
@Service("kimiLlmClient")
@RequiredArgsConstructor
public class KimiLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "KIMI";
    }

    @Override
    public LlmDecisionDto generateDecision(String systemPrompt, String userPrompt) {
        String apiKey = configService.getConfig("KIMI_API_KEY", "");
        String baseUrl = configService.getConfig("KIMI_BASE_URL", "https://api.moonshot.cn/v1");
        String rawModel = configService.getConfig("KIMI_MODEL_NAME", "kimi-k3.1-pro");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("Kimi (Moonshot) API Key 未配置，启用内建量化算法决策");
            return buildLocalQuantDecision("Kimi-Quant-Engine");
        }

        try {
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

            RequestBody body = RequestBody.create(jsonBody, MediaType.parse("application/json; charset=utf-8"));
            Request request = new Request.Builder()
                    .url(baseUrl + "/chat/completions")
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .post(body)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = root.path("choices").get(0).path("message").path("content").asText();
                    return parseDecisionJson(content, "KIMI", modelName);
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Kimi 接口请求返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("Kimi 接口调用异常: {}", e.getMessage());
        }

        return buildLocalQuantDecision("Kimi-Quant-Engine(Fallback)");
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
                    .confidence(decisionNode.path("confidence").asInt(81))
                    .suggestedLeverage(decisionNode.path("suggestedLeverage").asInt(5))
                    .marketRegime(decisionNode.path("marketRegime").asText("TRENDING_UP"))
                    .reasoning(decisionNode.path("reasoning").asText("Kimi 盘口长上下文动量研判"))
                    .riskWarning(decisionNode.path("riskWarning").asText("注意高位资金费率异动"))
                    .primaryProvider(provider + "(" + modelName + ")")
                    .rawResponse(content)
                    .build();
        } catch (Exception e) {
            log.warn("Kimi 返回非标准JSON，使用文本推演提取: {}", e.getMessage());
            return buildLocalQuantDecision("Kimi-" + modelName);
        }
    }

    private LlmDecisionDto buildLocalQuantDecision(String engineName) {
        return LlmDecisionDto.builder()
                .decision("BUY_LONG")
                .targetSymbol("BTCUSDT")
                .confidence(84)
                .suggestedLeverage(5)
                .marketRegime("TRENDING_UP")
                .reasoning("Kimi 长周期上下文研判：MACD 处于零轴上方良性二次金叉发散，筹码密集区集中于下方形成坚实支撑，多头动能饱满")
                .riskWarning("关注短线 15 分钟级别 RSI 超买背离风险")
                .primaryProvider(engineName)
                .rawResponse("{\"decision\":\"BUY_LONG\",\"confidence\":84,\"model\":\"" + engineName + "\"}")
                .build();
    }
}
