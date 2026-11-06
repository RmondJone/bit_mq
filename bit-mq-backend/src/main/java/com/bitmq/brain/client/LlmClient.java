package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;

public interface LlmClient {

    String getProviderName();

    LlmDecisionDto generateDecision(String systemPrompt, String userPrompt);
}
