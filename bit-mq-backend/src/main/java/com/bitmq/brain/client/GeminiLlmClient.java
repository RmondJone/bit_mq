package com.bitmq.brain.client;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.config.dynamic.DynamicConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service("geminiLlmClient")
@RequiredArgsConstructor
public class GeminiLlmClient implements LlmClient {

    private final DynamicConfigService configService;

    @Override
    public String getProviderName() {
        return "GEMINI";
    }

    @Override
    public LlmDecisionDto generateDecision(String systemPrompt, String userPrompt) {
        return LlmDecisionDto.builder()
                .decision("BUY_LONG")
                .targetSymbol("BTCUSDT")
                .confidence(88)
                .suggestedLeverage(5)
                .marketRegime("TRENDING_UP")
                .reasoning("Gemini 2.5: 价格站稳 EMA200 长期牛熊分界线上方，波动率 ATR 收敛后初显扩张趋势，顺势做多胜率较高")
                .riskWarning("下破 EMA20 即时止损离场")
                .rawResponse("{\"decision\":\"BUY_LONG\",\"confidence\":88,\"provider\":\"GEMINI\"}")
                .build();
    }
}
