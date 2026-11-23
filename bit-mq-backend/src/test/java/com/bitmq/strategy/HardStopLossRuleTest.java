package com.bitmq.strategy;

import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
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

    @Test
    @DisplayName("测试结合PositionPnLCalculator计算净亏损：毛亏-9.2%经手续费扣减后达到-10.1%成功触发净值硬止损")
    public void testNetLossTriggerWithFee() {
        PositionPnLCalculator calculator = new PositionPnLCalculator();
        position.setSide("LONG");
        position.setEntryPrice(new BigDecimal("50000.00"));
        position.setQuantity(new BigDecimal("0.1000"));
        position.setMarginAmount(new BigDecimal("1000.00"));
        position.setOpenFee(new BigDecimal("2.5000"));
        position.setAccumulatedFundingFee(new BigDecimal("3.0000")); // 资金费扣款

        // 现价 49080 (毛亏损: -92 USDT, 毛收益率: -9.2%)
        BigDecimal currentPrice = new BigDecimal("49080.00");
        PositionPnLCalculator.EvaluationResult eval = calculator.evaluatePosition(position, currentPrice, BigDecimal.ZERO);

        // 毛收益率仅为 -9.2%，未达到 -10%
        Assertions.assertFalse(stopLossRule.shouldStopLoss(position, eval.getGrossPnlPct()));

        // 真实净亏损包含开平仓手续费与资金费后，净亏损率突破 -10%
        Assertions.assertTrue(eval.getNetPnlPct().compareTo(new BigDecimal("-0.1000")) <= 0);
        // 使用净收益率作为输入成功触发硬止损，消灭漏止损风险
        Assertions.assertTrue(stopLossRule.shouldStopLoss(position, eval.getNetPnlPct()));
    }
}
