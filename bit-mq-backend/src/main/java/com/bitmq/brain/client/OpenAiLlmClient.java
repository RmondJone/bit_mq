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
@Service("openAiLlmClient")
@RequiredArgsConstructor
public class OpenAiLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final ObjectMapper objectMapper;
    private final LocalQuantBrainEngine localQuantEngine;

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build();

    @Override
    public String getProviderName() {
        return "OPENAI";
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

        String apiKey = configService.getConfig("OPENAI_API_KEY", "");
        String baseUrl = configService.getConfig("OPENAI_BASE_URL", "https://api.openai.com/v1");
        String modelName = configService.getConfig("OPENAI_MODEL_NAME", "gpt-4o");

        if (apiKey == null || apiKey.trim().isEmpty()) {
            return localQuantEngine.evaluate("OPENAI", modelName, effectiveSymbol, snapshot);
        }

        try {
            String cleanBase = baseUrl.replaceAll("/+$", "");
            String targetUrl = cleanBase.endsWith("/chat/completions") ? cleanBase : cleanBase + "/chat/completions";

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
                    String content = LlmModelUtil.extractOpenAiText(root);
                    if (!content.isEmpty()) {
                        LlmDecisionDto parsed = LlmModelUtil.parseDecisionResponse(
                                objectMapper, content, "OPENAI", modelName, effectiveSymbol, 75, "注意盘口波动并严格止损"
                        );
                        if (parsed != null) {
                            return parsed;
                        }
                    } else {
                        log.warn("OpenAI 响应成功但未提取到有效文本: {}", LlmModelUtil.truncateForLog(respStr));
                    }
                } else {
                    String err = response.body() != null ? response.body().string() : "HTTP " + response.code();
                    log.warn("OpenAI 接口请求返回错误: {}", err);
                }
            }
        } catch (Exception e) {
            log.warn("OpenAI 接口调用异常: {}", e.getMessage());
        }

        return localQuantEngine.evaluate("OPENAI", modelName + "-Fallback", effectiveSymbol, snapshot);
    }
}
