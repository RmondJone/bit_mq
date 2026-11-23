package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.market.model.MarketSnapshot;

public interface LlmClient {

    String getProviderName();

    LlmDecisionDto generateDecision(String systemPrompt, String userPrompt);

    default LlmDecisionDto generateDecision(String systemPrompt, String userPrompt, MarketSnapshot snapshot, String symbol) {
        return generateDecision(systemPrompt, userPrompt);
    }
}
