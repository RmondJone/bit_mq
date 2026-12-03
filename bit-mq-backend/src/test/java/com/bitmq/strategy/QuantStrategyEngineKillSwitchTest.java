package com.bitmq.strategy;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangeOrderParam;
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
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class QuantStrategyEngineKillSwitchTest {

    private StrategyConfigMapper strategyConfigMapper;
    private TradingPositionMapper tradingPositionMapper;
    private TradeOrderMapper tradeOrderMapper;
    private ExchangeGateway gateway;
    private QuantStrategyEngine strategyEngine;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), StrategyConfig.class);

        strategyConfigMapper = Mockito.mock(StrategyConfigMapper.class);
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        tradeOrderMapper = Mockito.mock(TradeOrderMapper.class);
        ExchangeGatewayFactory gatewayFactory = Mockito.mock(ExchangeGatewayFactory.class);
        gateway = Mockito.mock(ExchangeGateway.class);

        when(gatewayFactory.getLiveGateway()).thenReturn(gateway);
        when(gatewayFactory.getGateway(anyString())).thenReturn(gateway);
        when(gateway.getExchangeType()).thenReturn("OKX");
        when(gateway.getAccountBalanceUsdt()).thenReturn(new BigDecimal("1000"));
        when(tradeOrderMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(strategyConfigMapper.selectById(1L)).thenReturn(buildConfig());

        strategyEngine = new QuantStrategyEngine(
                strategyConfigMapper,
                tradingPositionMapper,
                tradeOrderMapper,
                gatewayFactory,
                Mockito.mock(MarketDataService.class),
                Mockito.mock(LadderRetraceProfitRule.class),
                Mockito.mock(HardStopLossRule.class),
                Mockito.mock(BlackSwanRiskGuard.class),
                Mockito.mock(CandidateCoinScanner.class),
                Mockito.mock(QuantBrainService.class),
                Mockito.mock(PositionPnLCalculator.class),
                Mockito.mock(MarketWebSocketClient.class),
                Mockito.mock(LivePositionSyncService.class),
                Mockito.mock(ExchangeOrderSyncService.class)
        );
    }

    private StrategyConfig buildConfig() {
        StrategyConfig config = new StrategyConfig();
        config.setId(1L);
        config.setStatus("RUNNING");
        config.setMaxActivePositions(2);
        config.setMinMarginAmount(new BigDecimal("10.00"));
        config.setTargetSymbols("BTCUSDT,ETHUSDT");
        config.setActiveSymbol("BTCUSDT");
        config.setLeverage(5);
        config.setMarginMode("ISOLATED");
        config.setKlineTimeframes("15m,1h,4h");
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
        pos.setOpenFee(new BigDecimal("0.48"));
        pos.setStatus("OPEN");
        return pos;
    }

    private ExchangeOrderResult buildSuccessResult(String symbol) {
        return ExchangeOrderResult.builder()
                .orderId("CLOSE_" + symbol)
                .symbol(symbol)
                .avgPrice(new BigDecimal("96000"))
                .executedQty(new BigDecimal("0.01"))
                .fee(new BigDecimal("0.48"))
                .realizedPnl(new BigDecimal("10"))
                .success(true)
                .status("FILLED")
                .build();
    }

    private void awaitTrue(BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(20L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        throw new AssertionError("等待条件超时 (" + timeoutMs + "ms)");
    }

    @Test
    @DisplayName("一键急停应立即返回受理结果，后台异步完成全部平仓并更新进度")
    void shouldReturnImmediatelyAndCloseAllPositionsAsynchronously() {
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        TradingPosition eth = buildOpenPosition(11L, "ETHUSDT");
        Map<Long, TradingPosition> positions = new HashMap<>();
        positions.put(10L, btc);
        positions.put(11L, eth);

        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc, eth));
        when(tradingPositionMapper.selectById(any())).thenAnswer(invocation -> positions.get(invocation.getArgument(0)));

        CountDownLatch release = new CountDownLatch(1);
        when(gateway.placeOrder(any(ExchangeOrderParam.class))).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            ExchangeOrderParam param = invocation.getArgument(0);
            return buildSuccessResult(param.getSymbol());
        });

        long start = System.currentTimeMillis();
        strategyEngine.emergencyKillSwitch();
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 1000L, "急停受理应在 1 秒内返回，实际耗时 " + elapsed + "ms");
        assertTrue(strategyEngine.isEmergencyClosing(), "受理后应处于平仓进行中状态");

        release.countDown();
        awaitTrue(() -> !strategyEngine.isEmergencyClosing(), 5000L);

        assertEquals(2, strategyEngine.getEmergencyClosingSuccessCount());
        assertEquals(0, strategyEngine.getEmergencyClosingFailedCount());
        assertEquals(StrategyState.STOPPED, strategyEngine.getCurrentState());
        assertEquals("CLOSED", btc.getStatus());
        assertEquals("CLOSED", eth.getStatus());
    }

    @Test
    @DisplayName("当前无活动持仓时，一键急停立即完成且不进入平仓进行中状态")
    void shouldFinishImmediatelyWhenNoActivePositions() {
        when(tradingPositionMapper.selectList(any())).thenReturn(Collections.emptyList());

        strategyEngine.emergencyKillSwitch();

        assertFalse(strategyEngine.isEmergencyClosing());
        assertEquals(0, strategyEngine.getEmergencyClosingSuccessCount());
        assertEquals(0, strategyEngine.getEmergencyClosingFailedCount());
        assertEquals(StrategyState.STOPPED, strategyEngine.getCurrentState());
        assertTrue(strategyEngine.getEmergencyClosingResult().contains("无活动持仓"));
    }

    @Test
    @DisplayName("单笔平仓异常不影响其他仓位继续平仓，并记录失败币种")
    void shouldIsolateSinglePositionFailure() {
        TradingPosition btc = buildOpenPosition(10L, "BTCUSDT");
        TradingPosition eth = buildOpenPosition(11L, "ETHUSDT");
        Map<Long, TradingPosition> positions = new HashMap<>();
        positions.put(10L, btc);
        positions.put(11L, eth);
        when(tradingPositionMapper.selectList(any())).thenReturn(List.of(btc, eth));
        when(tradingPositionMapper.selectById(any())).thenAnswer(invocation -> positions.get(invocation.getArgument(0)));

        AtomicInteger calls = new AtomicInteger();
        when(gateway.placeOrder(any(ExchangeOrderParam.class))).thenAnswer(invocation -> {
            ExchangeOrderParam param = invocation.getArgument(0);
            calls.incrementAndGet();
            if ("ETHUSDT".equals(param.getSymbol())) {
                throw new IllegalStateException("交易所限流");
            }
            return buildSuccessResult(param.getSymbol());
        });

        strategyEngine.emergencyKillSwitch();
        awaitTrue(() -> !strategyEngine.isEmergencyClosing(), 5000L);

        assertEquals(2, calls.get());
        assertEquals(1, strategyEngine.getEmergencyClosingSuccessCount());
        assertEquals(1, strategyEngine.getEmergencyClosingFailedCount());
        assertTrue(strategyEngine.getEmergencyClosingResult().contains("ETHUSDT"));
        assertEquals("CLOSED", btc.getStatus());
        assertEquals("OPEN", eth.getStatus());
        assertEquals(StrategyState.STOPPED, strategyEngine.getCurrentState());
    }
}
