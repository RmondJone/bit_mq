package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.engine.LocalQuantBrainEngine;
import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.market.model.MarketSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service("geminiLlmClient")
@RequiredArgsConstructor
public class GeminiLlmClient implements LlmClient {

    private final DynamicConfigService configService;
    private final LocalQuantBrainEngine localQuantEngine;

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

        String modelName = configService.getConfig("GEMINI_MODEL_NAME", "gemini-1.5-pro");
        return localQuantEngine.evaluate("GEMINI", modelName, effectiveSymbol, snapshot);
    }
}
