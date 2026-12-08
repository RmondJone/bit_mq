package com.bitmq.brain.service;

import com.bitmq.brain.client.ClaudeLlmClient;
import com.bitmq.brain.client.DeepSeekLlmClient;
import com.bitmq.brain.client.GeminiLlmClient;
import com.bitmq.brain.client.GlmLlmClient;
import com.bitmq.brain.client.KimiLlmClient;
import com.bitmq.brain.client.MinimaxLlmClient;
import com.bitmq.brain.client.OpenAiLlmClient;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.prompt.QuantPromptBuilder;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.ResultCode;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.mapper.LlmDecisionLogMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QuantBrainServiceLifecycleTest {

    private DeepSeekLlmClient deepSeekLlmClient;
    private OpenAiLlmClient openAiLlmClient;
    private LlmDecisionLogMapper decisionLogMapper;
    private StrategyConfigMapper strategyConfigMapper;
    private MarketDataService marketDataService;
    private QuantPromptBuilder promptBuilder;
    private BlackSwanRiskGuard riskGuard;
    private HardStopLossRule hardStopLossRule;
    private QuantBrainService quantBrainService;

    @BeforeEach
    void setUp() {
        deepSeekLlmClient = Mockito.mock(DeepSeekLlmClient.class);
        openAiLlmClient = Mockito.mock(OpenAiLlmClient.class);
        ClaudeLlmClient claudeLlmClient = Mockito.mock(ClaudeLlmClient.class);
        GeminiLlmClient geminiLlmClient = Mockito.mock(GeminiLlmClient.class);
        MinimaxLlmClient minimaxLlmClient = Mockito.mock(MinimaxLlmClient.class);
        KimiLlmClient kimiLlmClient = Mockito.mock(KimiLlmClient.class);
        GlmLlmClient glmLlmClient = Mockito.mock(GlmLlmClient.class);
        promptBuilder = Mockito.mock(QuantPromptBuilder.class);
        marketDataService = Mockito.mock(MarketDataService.class);
        riskGuard = Mockito.mock(BlackSwanRiskGuard.class);
        decisionLogMapper = Mockito.mock(LlmDecisionLogMapper.class);
        strategyConfigMapper = Mockito.mock(StrategyConfigMapper.class);
        hardStopLossRule = Mockito.mock(HardStopLossRule.class);
        // 注释：杠杆可行性校验默认不做收敛，保持这些用例聚焦于门禁逻辑本身
        Mockito.when(hardStopLossRule.resolveFeasibleLeverage(Mockito.anyInt(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        quantBrainService = new QuantBrainService(
                deepSeekLlmClient,
                openAiLlmClient,
                claudeLlmClient,
                geminiLlmClient,
                minimaxLlmClient,
                kimiLlmClient,
                glmLlmClient,
                promptBuilder,
                marketDataService,
                riskGuard,
                hardStopLossRule,
                decisionLogMapper,
                strategyConfigMapper,
                new ObjectMapper(),
                Mockito.mock(LlmShadowDecisionService.class)
        );
    }

    @Test
    @DisplayName("策略未启动时直接调用 evaluateSymbol 应直接拒绝推演")
    void shouldRejectEvaluateWhenStrategyStopped() {
        StrategyConfig stopped = new StrategyConfig();
        stopped.setId(1L);
        stopped.setStatus("STOPPED");
        when(strategyConfigMapper.selectById(1L)).thenReturn(stopped);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> quantBrainService.evaluateSymbol("BTCUSDT"));

        assertEquals(ResultCode.STRATEGY_NOT_RUNNING.getCode(), ex.getCode());
        verifyNoInteractions(deepSeekLlmClient, decisionLogMapper);
    }

    @Test
    @DisplayName("LLM 推演请求飞行途中用户停止策略，应丢弃本次结果且不落库不更新缓存")
    void shouldDiscardResultWhenStrategyStoppedMidEvaluation() {
        StrategyConfig running = new StrategyConfig();
        running.setId(1L);
        running.setStatus("RUNNING");
        running.setLlmProvider("DEEPSEEK");

        StrategyConfig stopped = new StrategyConfig();
        stopped.setId(1L);
        stopped.setStatus("STOPPED");
        stopped.setLlmProvider("DEEPSEEK");

        when(strategyConfigMapper.selectById(1L)).thenReturn(running, stopped, stopped);

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("95000"))
                .build();
        when(marketDataService.getSnapshot("BTCUSDT")).thenReturn(snapshot);
        when(promptBuilder.buildSystemPrompt()).thenReturn("sys");
        when(promptBuilder.buildUserPrompt(any(), anyString())).thenReturn("usr");
        when(riskGuard.isSafeToOpen(any(), Mockito.anyInt())).thenReturn(true);

        LlmDecisionDto mockDecision = LlmDecisionDto.builder()
                .decision("BUY_LONG")
                .confidence(85)
                .suggestedLeverage(5)
                .reasoning("test")
                .build();
        when(deepSeekLlmClient.generateDecision(anyString(), anyString(), any(), anyString()))
                .thenReturn(mockDecision);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> quantBrainService.evaluateSymbol("BTCUSDT"));

        assertEquals(ResultCode.STRATEGY_NOT_RUNNING.getCode(), ex.getCode());
        verify(decisionLogMapper, never()).insert(any(LlmDecisionLog.class));
        assertNull(quantBrainService.getLatestDecision());
    }

    @Test
    @DisplayName("双模型交叉验证应并发请求，且杠杆取面板配置值（不再按 ATR 二次降杠杆）")
    void shouldExecuteDualLlmInParallelWithPanelLeverage() {
        StrategyConfig running = new StrategyConfig();
        running.setId(1L);
        running.setStatus("RUNNING");
        running.setLlmProvider("DEEPSEEK,OPENAI");
        running.setKlineTimeframes("15m,1h,4h");
        when(strategyConfigMapper.selectById(1L)).thenReturn(running);

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("60500"))
                .build();
        TimeframeSnapshot h4 = TimeframeSnapshot.builder()
                .timeframe("4h")
                .atrPct(new BigDecimal("0.0209"))
                .build();
        MultiTimeframeMarketContext mtf = MultiTimeframeMarketContext.builder()
                .symbol("BTCUSDT")
                .baseSnapshot(snapshot)
                .timeframeSnapshots(List.of(h4))
                .build();
        when(marketDataService.getMultiTimeframeContext(Mockito.eq("BTCUSDT"), Mockito.anyList())).thenReturn(mtf);
        when(promptBuilder.buildMultiTimeframeSystemPrompt(Mockito.anyList(), Mockito.anyInt())).thenReturn("sys");
        when(promptBuilder.buildMultiTimeframeUserPrompt(any(), anyString(), Mockito.anyDouble())).thenReturn("usr");
        // 注释：本用例只验证双模型并发与杠杆口径，空间门禁给足距离避免误拦
        when(promptBuilder.findNearestStrongObstacleDistancePct(any(), any(), Mockito.anyBoolean())).thenReturn(0.05);
        when(riskGuard.isSafeToOpen(any(), Mockito.anyInt())).thenReturn(true);

        when(deepSeekLlmClient.generateDecision(anyString(), anyString(), any(), anyString())).thenAnswer(inv -> {
            Thread.sleep(250);
            return LlmDecisionDto.builder()
                    .decision("BUY_LONG")
                    .confidence(82)
                    .suggestedLeverage(8)
                    .marketRegime("TRENDING_UP")
                    .reasoning("ds")
                    .build();
        });
        when(openAiLlmClient.generateDecision(anyString(), anyString(), any(), anyString())).thenAnswer(inv -> {
            Thread.sleep(250);
            return LlmDecisionDto.builder()
                    .decision("BUY_LONG")
                    .confidence(80)
                    .suggestedLeverage(6)
                    .marketRegime("TRENDING_UP")
                    .reasoning("oai")
                    .build();
        });

        long start = System.currentTimeMillis();
        LlmDecisionDto result = quantBrainService.evaluateSymbol("BTCUSDT");
        long elapsed = System.currentTimeMillis() - start;

        assertEquals("BUY_LONG", result.getDecision());
        assertEquals(81, result.getConfidence());
        assertEquals(5, result.getSuggestedLeverage(), "面板未配置杠杆时默认 5x，不再按 ATR 二次降杠杆");
        assertTrue(elapsed < 450, "双模型应并发执行，耗时应小于串行之和(500ms)，实际: " + elapsed + "ms");
    }

    @Test
    @DisplayName("单模型置信度低于 80%（如 79%）应被门禁拦截为 HOLD，达到 80% 应正常放行")
    void shouldEnforce80ConfidenceThresholdInSingleMode() {
        StrategyConfig running = new StrategyConfig();
        running.setId(1L);
        running.setStatus("RUNNING");
        running.setLlmProvider("DEEPSEEK");
        when(strategyConfigMapper.selectById(1L)).thenReturn(running);

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("60500"))
                .build();
        when(marketDataService.getSnapshot("BTCUSDT")).thenReturn(snapshot);
        when(promptBuilder.buildSystemPrompt()).thenReturn("sys");
        when(promptBuilder.buildUserPrompt(any(), anyString())).thenReturn("usr");
        when(riskGuard.isSafeToOpen(any(), Mockito.anyInt())).thenReturn(true);

        when(deepSeekLlmClient.generateDecision(anyString(), anyString(), any(), anyString()))
                .thenReturn(LlmDecisionDto.builder()
                        .decision("BUY_LONG")
                        .confidence(79)
                        .suggestedLeverage(3)
                        .reasoning("79分测试")
                        .build())
                .thenReturn(LlmDecisionDto.builder()
                        .decision("BUY_LONG")
                        .confidence(80)
                        .suggestedLeverage(3)
                        .reasoning("80分测试")
                        .build());

        LlmDecisionDto intercepted = quantBrainService.evaluateSymbol("BTCUSDT");
        assertEquals("HOLD", intercepted.getDecision());
        assertEquals(79, intercepted.getConfidence());

        LlmDecisionDto passed = quantBrainService.evaluateSymbol("BTCUSDT");
        assertEquals("BUY_LONG", passed.getDecision());
        assertEquals(80, passed.getConfidence());
    }

    @Test
    @DisplayName("双模型交叉验证任一模型低于 80%（即使均值>=80%）也应被门禁拦截为 HOLD")
    void shouldInterceptDualLlmWhenOneModelBelow80() {
        StrategyConfig running = new StrategyConfig();
        running.setId(1L);
        running.setStatus("RUNNING");
        running.setLlmProvider("DEEPSEEK,OPENAI");
        when(strategyConfigMapper.selectById(1L)).thenReturn(running);

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("60500"))
                .build();
        when(marketDataService.getSnapshot("BTCUSDT")).thenReturn(snapshot);
        when(promptBuilder.buildSystemPrompt()).thenReturn("sys");
        when(promptBuilder.buildUserPrompt(any(), anyString())).thenReturn("usr");
        when(riskGuard.isSafeToOpen(any(), Mockito.anyInt())).thenReturn(true);

        when(deepSeekLlmClient.generateDecision(anyString(), anyString(), any(), anyString()))
                .thenReturn(LlmDecisionDto.builder()
                        .decision("BUY_LONG")
                        .confidence(85)
                        .suggestedLeverage(3)
                        .reasoning("ds")
                        .build());
        when(openAiLlmClient.generateDecision(anyString(), anyString(), any(), anyString()))
                .thenReturn(LlmDecisionDto.builder()
                        .decision("BUY_LONG")
                        .confidence(79)
                        .suggestedLeverage(3)
                        .reasoning("oai")
                        .build());

        LlmDecisionDto result = quantBrainService.evaluateSymbol("BTCUSDT");
        assertEquals("HOLD", result.getDecision());
        assertEquals(82, result.getConfidence());
        assertEquals("模型观点分歧或置信度不足", result.getCrossValidationDetail());
    }
}
