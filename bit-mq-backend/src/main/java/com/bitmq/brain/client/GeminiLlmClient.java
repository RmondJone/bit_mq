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
@Service("geminiLlmClient")
@RequiredArgsConstructor
public class GeminiLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;
    private final LocalQuantBrainEngine localQuantEngine;

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "GEMINI";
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

        String apiKey = configService.getConfig("GEMINI_API_KEY", "");
        String rawBaseUrl = configService.getConfig("GEMINI_BASE_URL", "https://generativelanguage.googleapis.com");
        String rawModel = configService.getConfig("GEMINI_MODEL_NAME", "gemini-1.5-pro");
        String modelName = LlmModelUtil.sanitizeModelName(rawModel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.debug("Gemini API Key 未配置，启用内建高精量化引擎评估 {}", effectiveSymbol);
            return localQuantEngine.evaluate("GEMINI", modelName, effectiveSymbol, snapshot);
        }

        try {
            String cleanBase = rawBaseUrl != null ? rawBaseUrl.trim().replaceAll("/+$", "") : "https://generativelanguage.googleapis.com";
            boolean isOpenAiProxy = cleanBase.endsWith("/chat/completions")
                    || (cleanBase.endsWith("/v1") && !cleanBase.toLowerCase().contains("generativelanguage.googleapis.com"));

            Request request;
            if (isOpenAiProxy) {
                String targetUrl = cleanBase.endsWith("/chat/completions") ? cleanBase : cleanBase + "/chat/completions";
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
                request = new Request.Builder()
                        .url(targetUrl)
                        .addHeader("Authorization", "Bearer " + apiKey)
                        .post(RequestBody.create(jsonBody, JSON_MEDIA_TYPE))
                        .build();
            } else {
                String targetUrl = buildGeminiGenerateUrl(cleanBase, modelName, apiKey);
                String jsonBody = String.format("""
                    {
                      "systemInstruction": {
                        "parts": [{"text": %s}]
                      },
                      "contents": [
                        {
                          "role": "user",
                          "parts": [{"text": %s}]
                        }
                      ],
                      "generationConfig": {
                        "temperature": 0.2,
                        "responseMimeType": "application/json"
                      }
                    }
                    """, objectMapper.writeValueAsString(systemPrompt), objectMapper.writeValueAsString(userPrompt));
                request = new Request.Builder()
                        .url(targetUrl)
                        .post(RequestBody.create(jsonBody, JSON_MEDIA_TYPE))
                        .build();
            }

            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String respStr = response.body().string();
                    JsonNode root = objectMapper.readTree(respStr);
                    String content = isOpenAiProxy
                            ? LlmModelUtil.extractOpenAiText(root)
                            : LlmModelUtil.extractGeminiText(root);
                    if (!content.isEmpty()) {
                        LlmDecisionDto parsed = LlmModelUtil.parseDecisionResponse(
                                objectMapper, content, "GEMINI", modelName, effectiveSymbol, 75, "注意盘口波动并严格止损"
                        );
                        if (parsed != null) {
                            return parsed;
                        }
                    } else {
                        log.warn("Gemini 响应成功但未提取到有效文本: {}", LlmModelUtil.truncateForLog(respStr));
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("Gemini 接口请求返回错误 [HTTP {}]: {}", response.code(), err);
                }
            }
        } catch (Exception e) {
            log.warn("Gemini 接口调用异常: {}", e.getMessage());
        }

        return localQuantEngine.evaluate("GEMINI", modelName + "-Fallback", effectiveSymbol, snapshot);
    }

    private String buildGeminiGenerateUrl(String cleanBase, String modelName, String apiKey) {
        if (cleanBase.contains(":generateContent")) {
            return cleanBase.contains("key=") ? cleanBase : cleanBase + "?key=" + apiKey;
        }
        String prefix = (cleanBase.endsWith("/v1beta") || cleanBase.endsWith("/v1"))
                ? cleanBase
                : cleanBase + "/v1beta";
        return prefix + "/models/" + modelName + ":generateContent?key=" + apiKey;
    }
}
