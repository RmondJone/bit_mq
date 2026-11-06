package com.bitmq.strategy;

import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.strategy.rule.HardStopLossRule;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

public class HardStopLossRuleTest {

    private HardStopLossRule stopLossRule;
    private TradingPosition position;

    @BeforeEach
    public void setup() {
        stopLossRule = new HardStopLossRule();
        position = new TradingPosition();
        position.setSymbol("BTCUSDT");
    }

    @Test
    @DisplayName("测试正常亏损范围内不触发止损")
    public void testNormalLossNoStop() {
        boolean stop5 = stopLossRule.shouldStopLoss(position, new BigDecimal("-0.0500")); // -5%
        Assertions.assertFalse(stop5);

        boolean stop99 = stopLossRule.shouldStopLoss(position, new BigDecimal("-0.0990")); // -9.9%
        Assertions.assertFalse(stop99);
    }

    @Test
    @DisplayName("测试达到或超过-10%阈值立即触发硬止损")
    public void testStrict10PctStopLossTrigger() {
        boolean stop10 = stopLossRule.shouldStopLoss(position, new BigDecimal("-0.1000")); // -10.0%
        Assertions.assertTrue(stop10);

        boolean stop15 = stopLossRule.shouldStopLoss(position, new BigDecimal("-0.1500")); // -15.0%
        Assertions.assertTrue(stop15);
    }
}
