package com.bitmq.strategy;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangeOrderResult;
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
import com.bitmq.strategy.statemachine.StrategyState;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuantStrategyEngineStopControlTest {

    private StrategyConfigMapper strategyConfigMapper;
    private TradingPositionMapper tradingPositionMapper;
    private ExchangeGateway gateway;
    private HardStopLossRule hardStopLossRule;
    private PositionPnLCalculator pnlCalculator;
    private QuantStrategyEngine strategyEngine;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), StrategyConfig.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), TradingPosition.class);

        strategyConfigMapper = Mockito.mock(StrategyConfigMapper.class);
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        TradeOrderMapper tradeOrderMapper = Mockito.mock(TradeOrderMapper.class);
        ExchangeGatewayFactory gatewayFactory = Mockito.mock(ExchangeGatewayFactory.class);
        gateway = Mockito.mock(ExchangeGateway.class);
        hardStopLossRule = Mockito.mock(HardStopLossRule.class);
        pnlCalculator = Mockito.mock(PositionPnLCalculator.class);

        when(gatewayFactory.getLiveGateway()).thenReturn(gateway);
        when(gatewayFactory.getGateway(anyString())).thenReturn(gateway);
        when(gateway.getExchangeType()).thenReturn("OKX");
        when(gateway.getAccountBalanceUsdt()).thenReturn(new BigDecimal("1000"));
        when(tradeOrderMapper.selectList(any())).thenReturn(List.of());

        strategyEngine = new QuantStrategyEngine(
                strategyConfigMapper,
                tradingPositionMapper,
                tradeOrderMapper,
                gatewayFactory,
                Mockito.mock(MarketDataService.class),
                Mockito.mock(LadderRetraceProfitRule.class),
                hardStopLossRule,
                Mockito.mock(BlackSwanRiskGuard.class),
                Mockito.mock(CandidateCoinScanner.class),
                Mockito.mock(QuantBrainService.class),
                pnlCalculator,
                Mockito.mock(MarketWebSocketClient.class),
                Mockito.mock(LivePositionSyncService.class),
                Mockito.mock(ExchangeOrderSyncService.class)
        );
    }

    private StrategyConfig buildConfig(String status) {
        StrategyConfig config = new StrategyConfig();
        config.setId(1L);
        config.setStatus(status);
        config.setMaxActivePositions(2);
        config.setMinMarginAmount(new BigDecimal("10.00"));
        config.setTargetSymbols("BTCUSDT,ETHUSDT");
        config.setActiveSymbol("BTCUSDT");
        config.setLeverage(5);
        config.setMarginMode("ISOLATED");
        return config;
    }

    private TradingPosition buildOpenPosition(long id, String symbol) {
        TradingPosition pos = new TradingPosition();
        pos.setId(id);
        pos.setExchangeType("OKX");
        pos.setSymbol(symbol);
        pos.setSide("LONG");
        pos.setEntryPrice(new BigDecimal("95000"));
        pos.setMarkPrice(new BigDecimal("96000"));
        pos.setQuantity(new BigDecimal("0.01"));
        pos.setMarginAmount(new BigDecimal("190"));
        pos.setLeverage(5);
        pos.setStopLossPrice(new BigDecimal("90000"));
        pos.setStopLossOrderId("ALGO_" + id);
        pos.setExchangeSlSynced(1);
        pos.setStatus("OPEN");
        return pos;
    }

    @Test
    @DisplayName("停止策略时应撤销所有活动持仓的交易所止损条件单，并清除本地同步标记")
    void shouldCancelExchangeStopLossOrdersWhenStopped() {
        when(strategyConfigMapper.selectById(1L)).thenReturn(buildConfig("RUNNING"));
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        TradingPosition eth = buildOpenPosition(11L, "ETHUSDT");
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc, eth));
        Mockito.doReturn(true).when(gateway).cancelStopLossOrders(anyString());

        strategyEngine.stopStrategy();

        verify(gateway).cancelStopLossOrders("BTCUSDT");
        verify(gateway).cancelStopLossOrders("ETHUSDT");
        verify(tradingPositionMapper, times(2)).update(Mockito.isNull(), any());
        assertEquals(0, btc.getExchangeSlSynced());
        assertNull(btc.getStopLossOrderId());
        assertEquals(0, eth.getExchangeSlSynced());
        assertNull(eth.getStopLossOrderId());
        assertEquals(StrategyState.STOPPED, strategyEngine.getCurrentState());
    }

    @Test
    @DisplayName("启动策略时应为存量持仓重挂交易所止损条件单并恢复同步标记")
    void shouldRearmExchangeStopLossOrdersWhenStarted() {
        when(strategyConfigMapper.selectById(1L)).thenReturn(buildConfig("STOPPED"));
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        btc.setExchangeSlSynced(0);
        btc.setStopLossOrderId(null);
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc));
        when(hardStopLossRule.resolveHardStopLossPct(any())).thenReturn(new BigDecimal("0.0500"));
        when(hardStopLossRule.adjustForRoundTripFee(any(), Mockito.anyInt())).thenReturn(new BigDecimal("0.0400"));
        when(hardStopLossRule.calculateStopLossPrice(anyString(), any(), Mockito.anyInt(), any()))
                .thenReturn(new BigDecimal("90000"));
        when(gateway.replaceStopLossOrder(anyString(), anyString(), any(), any())).thenReturn(
                ExchangeOrderResult.builder()
                        .success(true)
                        .stopLossPrice(new BigDecimal("90000"))
                        .stopLossOrderId("ALGO_REARM")
                        .stopLossSynced(true)
                        .build()
        );

        strategyEngine.startStrategy();

        verify(gateway).replaceStopLossOrder("BTCUSDT", "LONG", new BigDecimal("0.01"), new BigDecimal("90000"));
        assertEquals(1, btc.getExchangeSlSynced());
        assertEquals("ALGO_REARM", btc.getStopLossOrderId());
        assertEquals(0, new BigDecimal("90000").compareTo(btc.getStopLossPrice()));
    }

    @Test
    @DisplayName("交易所撤单异常不得阻断策略停止")
    void shouldNotThrowWhenExchangeCancelFails() {
        when(strategyConfigMapper.selectById(1L)).thenReturn(buildConfig("RUNNING"));
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc));
        when(gateway.cancelStopLossOrders(anyString())).thenThrow(new IllegalStateException("交易所限流"));

        assertDoesNotThrow(() -> strategyEngine.stopStrategy());
        assertEquals(StrategyState.STOPPED, strategyEngine.getCurrentState());
        assertEquals("OPEN", btc.getStatus());
    }

    @Test
    @DisplayName("策略停止时修改硬止损配置只更新本地参考价，绝不向交易所提交委托")
    void shouldOnlyUpdateLocalStopLossWhenConfigChangedWhileStopped() {
        when(strategyConfigMapper.selectById(1L)).thenReturn(buildConfig("STOPPED"));
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        btc.setExchangeSlSynced(0);
        btc.setStopLossOrderId(null);
        btc.setStopLossPrice(new BigDecimal("92000"));
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc));
        when(hardStopLossRule.adjustForRoundTripFee(any(), Mockito.anyInt())).thenReturn(new BigDecimal("0.0400"));
        when(hardStopLossRule.calculateStopLossPrice(anyString(), any(), Mockito.anyInt(), any()))
                .thenReturn(new BigDecimal("90000"));

        strategyEngine.syncStopLossOnConfigChange(new BigDecimal("0.0500"));

        verify(gateway, never()).replaceStopLossOrder(anyString(), anyString(), any(), any());
        verify(gateway, never()).placeOrder(any());
        verify(pnlCalculator, never()).evaluateLivePosition(any());
        verify(tradingPositionMapper).updateById(btc);
        assertEquals(0, new BigDecimal("90000").compareTo(btc.getStopLossPrice()));
    }
}
