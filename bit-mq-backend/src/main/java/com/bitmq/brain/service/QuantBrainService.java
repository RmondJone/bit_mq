package com.bitmq.brain.service;

import com.bitmq.brain.client.*;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.prompt.QuantPromptBuilder;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.mapper.LlmDecisionLogMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class QuantBrainService {

    private final DeepSeekLlmClient deepSeekLlmClient;
    private final OpenAiLlmClient openAiLlmClient;
    private final ClaudeLlmClient claudeLlmClient;
    private final GeminiLlmClient geminiLlmClient;

    private final QuantPromptBuilder promptBuilder;
    private final MarketDataService marketDataService;
    private final BlackSwanRiskGuard riskGuard;
    private final LlmDecisionLogMapper decisionLogMapper;
    private final StrategyConfigMapper strategyConfigMapper;
    private final ObjectMapper objectMapper;

    public LlmDecisionDto evaluateSymbol(String symbol) {
        long startTime = System.currentTimeMillis();
        MarketSnapshot snapshot = marketDataService.getSnapshot(symbol);

        String provider = "DEEPSEEK";
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config != null && config.getLlmProvider() != null) {
            provider = config.getLlmProvider();
        }

        LlmClient client = getClient(provider);
        String systemPrompt = promptBuilder.buildSystemPrompt();
        String userPrompt = promptBuilder.buildUserPrompt(snapshot, symbol);

        LlmDecisionDto decision = client.generateDecision(systemPrompt, userPrompt);
        long latency = System.currentTimeMillis() - startTime;

        // 安全风控门禁校验
        boolean passed = true;
        String interceptReason = null;

        if (decision.getConfidence() < 70) {
            passed = false;
            interceptReason = "置信度低于 70 分红线，风控门禁拦截开仓";
        } else if (!riskGuard.isSafeToOpen(snapshot, decision.getSuggestedLeverage())) {
            passed = false;
            interceptReason = "黑天鹅风控守卫(点差或波动率)检测异常，拦截开仓";
        }

        // 保存决策审计日志
        try {
            LlmDecisionLog logEntity = new LlmDecisionLog();
            logEntity.setProvider(provider);
            logEntity.setModelName(provider);
            logEntity.setSymbol(symbol);
            logEntity.setMarketContextJson(objectMapper.writeValueAsString(snapshot));
            logEntity.setDecision(decision.getDecision());
            logEntity.setConfidence(decision.getConfidence());
            logEntity.setReasoning(decision.getReasoning());
            logEntity.setRiskWarning(decision.getRiskWarning());
            logEntity.setPassedRiskGuard(passed ? 1 : 0);
            logEntity.setRiskInterceptReason(interceptReason);
            logEntity.setLatencyMs(latency);
            logEntity.setCreateTime(LocalDateTime.now());
            decisionLogMapper.insert(logEntity);
        } catch (Exception e) {
            log.warn("保存大模型决策日志异常: {}", e.getMessage());
        }

        if (!passed) {
            decision.setDecision("HOLD");
            decision.setReasoning("【风控守卫拦截】" + interceptReason + " | 原分析: " + decision.getReasoning());
        }

        return decision;
    }

    private LlmClient getClient(String provider) {
        if (provider == null) return deepSeekLlmClient;
        return switch (provider.toUpperCase()) {
            case "OPENAI" -> openAiLlmClient;
            case "CLAUDE" -> claudeLlmClient;
            case "GEMINI" -> geminiLlmClient;
            default -> deepSeekLlmClient;
        };
    }
}
