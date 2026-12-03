package com.bitmq.strategy;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.client.MarketWebSocketClient;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.bitmq.strategy.rule.LadderRetraceProfitRule;
import com.bitmq.strategy.scanner.CandidateCoinScanner;
import com.bitmq.strategy.service.ExchangeOrderSyncService;
import com.bitmq.strategy.service.LivePositionSyncService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QuantStrategyEngineLlmControlTest {

    private StrategyConfigMapper strategyConfigMapper;
    private TradingPositionMapper tradingPositionMapper;
    private ExchangeGateway gateway;
    private MarketDataService marketDataService;
    private HardStopLossRule hardStopLossRule;
    private LadderRetraceProfitRule ladderRule;
    private CandidateCoinScanner coinScanner;
    private QuantBrainService quantBrainService;
    private PositionPnLCalculator pnlCalculator;
    private QuantStrategyEngine strategyEngine;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), StrategyConfig.class);
        strategyConfigMapper = Mockito.mock(StrategyConfigMapper.class);
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        TradeOrderMapper tradeOrderMapper = Mockito.mock(TradeOrderMapper.class);
        ExchangeGatewayFactory gatewayFactory = Mockito.mock(ExchangeGatewayFactory.class);
        gateway = Mockito.mock(ExchangeGateway.class);
        marketDataService = Mockito.mock(MarketDataService.class);
        ladderRule = Mockito.mock(LadderRetraceProfitRule.class);
        hardStopLossRule = Mockito.mock(HardStopLossRule.class);
        BlackSwanRiskGuard riskGuard = Mockito.mock(BlackSwanRiskGuard.class);
        coinScanner = Mockito.mock(CandidateCoinScanner.class);
        quantBrainService = Mockito.mock(QuantBrainService.class);
        pnlCalculator = Mockito.mock(PositionPnLCalculator.class);
        MarketWebSocketClient marketWebSocketClient = Mockito.mock(MarketWebSocketClient.class);
        LivePositionSyncService livePositionSyncService = Mockito.mock(LivePositionSyncService.class);

        when(gatewayFactory.getLiveGateway()).thenReturn(gateway);
        when(gateway.getExchangeType()).thenReturn("OKX");
        when(gateway.isSymbolSupported(anyString())).thenReturn(true);

        strategyEngine = new QuantStrategyEngine(
                strategyConfigMapper,
                tradingPositionMapper,
                tradeOrderMapper,
                gatewayFactory,
                marketDataService,
                ladderRule,
                hardStopLossRule,
                riskGuard,
                coinScanner,
                quantBrainService,
                pnlCalculator,
                marketWebSocketClient,
                livePositionSyncService,
                Mockito.mock(ExchangeOrderSyncService.class)
        );
    }

    private StrategyConfig buildConfig(String status, int maxPositions) {
        StrategyConfig config = new StrategyConfig();
        config.setId(1L);
        config.setStatus(status);
        config.setMaxActivePositions(maxPositions);
        config.setMinMarginAmount(new BigDecimal("10.00"));
        config.setTargetSymbols("BTCUSDT,ETHUSDT");
        config.setActiveSymbol("BTCUSDT");
        config.setLeverage(5);
        config.setMarginMode("ISOLATED");
        return config;
    }

    private TradingPosition buildOpenPosition(String symbol) {
        TradingPosition pos = new TradingPosition();
        pos.setId(10L);
        pos.setExchangeType("OKX");
        pos.setSymbol(symbol);
        pos.setSide("LONG");
        pos.setEntryPrice(new BigDecimal("95000"));
        pos.setQuantity(new BigDecimal("0.01"));
        pos.setMarginAmount(new BigDecimal("190"));
        pos.setStatus("OPEN");
        pos.setHighestLadderTier(BigDecimal.ZERO);
        pos.setRetraceCount(0);
        return pos;
    }

    @Test
    @DisplayName("策略处于 STOPPED 时，即使持仓槽位空闲也绝对不调用 LLM 推演")
    void shouldNeverInvokeLlmWhenStrategyStopped() {
        StrategyConfig stopped = buildConfig("STOPPED", 2);
        when(strategyConfigMapper.selectById(1L)).thenReturn(stopped);

        strategyEngine.strategyTickLoop();

        verifyNoInteractions(quantBrainService);
    }

    @Test
    @DisplayName("策略 RUNNING 且持仓槽位已满时，停止调用 LLM 推演；平仓腾出槽位后若仍 RUNNING 则恢复推演")
    void shouldStopLlmWhenSlotsFullAndResumeWhenSlotFreed() {
        StrategyConfig running = buildConfig("RUNNING", 1);
        TradingPosition openPos = buildOpenPosition("BTCUSDT");
        when(strategyConfigMapper.selectById(1L)).thenReturn(running);

        // 第一轮：持仓槽位已满 (1/1)，应停止 LLM 推演
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(openPos));
        when(marketDataService.getCurrentPrice("BTCUSDT")).thenReturn(new BigDecimal("96000"));
        when(pnlCalculator.evaluatePosition(any(), any(), any())).thenReturn(
                PositionPnLCalculator.EvaluationResult.builder()
                        .grossPnl(new BigDecimal("10"))
                        .grossPnlPct(new BigDecimal("0.05"))
                        .netPnl(new BigDecimal("9"))
                        .netPnlPct(new BigDecimal("0.047"))
                        .build()
        );
        when(hardStopLossRule.shouldStopLoss(any(), any())).thenReturn(false);
        when(ladderRule.evaluate(any(), any())).thenReturn(
                new LadderRetraceProfitRule.EvaluationResult(false, null, BigDecimal.ZERO, 0)
        );

        strategyEngine.strategyTickLoop();
        verifyNoInteractions(quantBrainService);

        // 第二轮：仓位平仓/止盈/止损后持仓为空 (0/1)，且策略仍 RUNNING，应恢复 LLM 推演
        when(tradingPositionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(coinScanner.selectBestCandidate(any(), anySet(), anyList())).thenReturn("ETHUSDT");
        when(quantBrainService.evaluateSymbol("ETHUSDT")).thenReturn(
                LlmDecisionDto.builder().decision("HOLD").confidence(60).reasoning("观望").build()
        );

        strategyEngine.strategyTickLoop();
        verify(quantBrainService, times(1)).evaluateSymbol("ETHUSDT");
        verify(coinScanner, times(1)).putCooldown(anyString(), anyLong(), anyString());

        // 第三轮：用户手动停止策略后，即使槽位仍然空闲也不再调用 LLM
        StrategyConfig stopped = buildConfig("STOPPED", 1);
        when(strategyConfigMapper.selectById(1L)).thenReturn(stopped);
        strategyEngine.strategyTickLoop();
        verify(quantBrainService, times(1)).evaluateSymbol(anyString());
        verify(quantBrainService, never()).evaluateSymbol("BTCUSDT");
    }
}
