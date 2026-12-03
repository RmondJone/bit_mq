package com.bitmq.strategy;

import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.rule.LadderRetraceProfitRule;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

public class LadderRetraceProfitRuleTest {

    private LadderRetraceProfitRule ladderRule;
    private TradingPosition position;

    @BeforeEach
    public void setup() {
        ladderRule = new LadderRetraceProfitRule();
        position = new TradingPosition();
        position.setSymbol("BTCUSDT");
        position.setHighestLadderTier(BigDecimal.ZERO);
        position.setRetraceCount(0);
        position.setPeakPnlPct(BigDecimal.ZERO);
    }

    private void persist(LadderRetraceProfitRule.EvaluationResult result) {
        position.setHighestLadderTier(result.newTier);
        position.setRetraceCount(result.newRetraceCount);
    }

    private void updatePeak(String roi) {
        BigDecimal current = new BigDecimal(roi);
        if (position.getPeakPnlPct() == null || current.compareTo(position.getPeakPnlPct()) > 0) {
            position.setPeakPnlPct(current);
        }
    }

    private LadderRetraceProfitRule.EvaluationResult evaluate(String roi) {
        updatePeak(roi);
        LadderRetraceProfitRule.EvaluationResult result = ladderRule.evaluate(position, new BigDecimal(roi));
        persist(result);
        return result;
    }

    @Test
    @DisplayName("测试阶梯仅在净收益率达到 +10% 时激活")
    public void testLadderActivatesAtTenPercent() {
        LadderRetraceProfitRule.EvaluationResult below = evaluate("0.0990");
        Assertions.assertEquals(0, BigDecimal.ZERO.compareTo(below.newTier));
        Assertions.assertFalse(below.shouldClose);

        LadderRetraceProfitRule.EvaluationResult activated = evaluate("0.1050");
        Assertions.assertEquals(new BigDecimal("0.10"), activated.newTier);
        Assertions.assertFalse(activated.shouldClose);
        Assertions.assertEquals(0, activated.newRetraceCount);
    }

    @Test
    @DisplayName("测试档位线生效：锁 10% 档后止盈线为 9%，连续 5 次确认平仓")
    public void testTierFloorLocksOnePercent() {
        position.setHighestLadderTier(new BigDecimal("0.10"));
        position.setPeakPnlPct(new BigDecimal("0.10"));

        // 止盈线 = max(10% - 1%, 10% - 2%) = 9%
        LadderRetraceProfitRule.EvaluationResult holding = evaluate("0.0910");
        Assertions.assertFalse(holding.shouldClose);
        Assertions.assertEquals(0, holding.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult result = null;
        for (int i = 0; i < 4; i++) {
            result = evaluate("0.0890");
            Assertions.assertFalse(result.shouldClose);
        }
        Assertions.assertEquals(4, result.newRetraceCount);

        result = evaluate("0.0890");
        Assertions.assertTrue(result.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_10PCT", result.triggerReason);
    }

    @Test
    @DisplayName("测试峰值线生效：峰值 14% 时止盈线抬到 12%，连续 5 次确认平仓")
    public void testPeakFloorTrailsHigherProfit() {
        position.setHighestLadderTier(new BigDecimal("0.10"));
        position.setPeakPnlPct(new BigDecimal("0.14"));

        // 止盈线 = max(10% - 1%, 14% - 2%) = 12%
        LadderRetraceProfitRule.EvaluationResult holding = evaluate("0.1210");
        Assertions.assertFalse(holding.shouldClose);
        Assertions.assertEquals(0, holding.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult result = null;
        for (int i = 0; i < 4; i++) {
            result = evaluate("0.1190");
            Assertions.assertFalse(result.shouldClose);
        }
        Assertions.assertEquals(4, result.newRetraceCount);

        result = evaluate("0.1180");
        Assertions.assertTrue(result.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_10PCT", result.triggerReason);
    }

    @Test
    @DisplayName("测试确认计数在回到止盈线之上后清零，只统计连续 5 个快照")
    public void testConfirmationResetsAfterRecovery() {
        position.setHighestLadderTier(new BigDecimal("0.10"));
        position.setPeakPnlPct(new BigDecimal("0.12"));

        // 止盈线 = max(9%, 10%) = 10%
        LadderRetraceProfitRule.EvaluationResult first = evaluate("0.0990");
        Assertions.assertEquals(1, first.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult recovered = evaluate("0.1000");
        Assertions.assertFalse(recovered.shouldClose);
        Assertions.assertEquals(0, recovered.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult firstAgain = evaluate("0.0990");
        Assertions.assertFalse(firstAgain.shouldClose);
        Assertions.assertEquals(1, firstAgain.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult result = null;
        for (int i = 0; i < 3; i++) {
            result = evaluate("0.0980");
            Assertions.assertFalse(result.shouldClose);
        }
        Assertions.assertEquals(4, result.newRetraceCount);

        result = evaluate("0.0980");
        Assertions.assertTrue(result.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_10PCT", result.triggerReason);
    }

    @Test
    @DisplayName("测试晋级新阶梯时确认计数重置，并按新档位计算止盈线")
    public void testPromotionResetsConfirmation() {
        position.setHighestLadderTier(new BigDecimal("0.10"));
        position.setPeakPnlPct(new BigDecimal("0.10"));

        LadderRetraceProfitRule.EvaluationResult first = evaluate("0.0890");
        Assertions.assertEquals(1, first.newRetraceCount);

        // 冲高到 16% -> 晋级 15% 档位，确认计数清零
        LadderRetraceProfitRule.EvaluationResult promoted = evaluate("0.1600");
        Assertions.assertFalse(promoted.shouldClose);
        Assertions.assertEquals(new BigDecimal("0.15"), promoted.newTier);
        Assertions.assertEquals(0, promoted.newRetraceCount);

        // 止盈线 = max(15% - 1%, 16% - 2%) = 14%
        LadderRetraceProfitRule.EvaluationResult holding = evaluate("0.1410");
        Assertions.assertEquals(0, holding.newRetraceCount);

        LadderRetraceProfitRule.EvaluationResult result = null;
        for (int i = 0; i < 4; i++) {
            result = evaluate("0.1390");
            Assertions.assertFalse(result.shouldClose);
        }
        Assertions.assertEquals(4, result.newRetraceCount);

        result = evaluate("0.1390");
        Assertions.assertTrue(result.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_15PCT", result.triggerReason);
    }

    @Test
    @DisplayName("测试阶梯激活前的 +5% 峰值 -> +4% 提前保本仍然生效")
    public void testEarlyBreakevenBeforeLadder() {
        position.setPeakPnlPct(new BigDecimal("0.0600"));

        LadderRetraceProfitRule.EvaluationResult result = evaluate("0.0390");
        Assertions.assertTrue(result.shouldClose);
        Assertions.assertEquals("BREAKEVEN_HIGH_PROTECT_CLOSE", result.triggerReason);
    }

    @Test
    @DisplayName("测试旧版本残留的 5% 档位不再生效")
    public void testLegacyFivePercentTierIgnored() {
        position.setHighestLadderTier(new BigDecimal("0.05"));
        position.setPeakPnlPct(new BigDecimal("0.0600"));

        LadderRetraceProfitRule.EvaluationResult result = evaluate("0.0550");
        Assertions.assertFalse(result.shouldClose);
        Assertions.assertEquals(BigDecimal.ZERO, result.newTier);
    }

    @Test
    @DisplayName("测试结合PositionPnLCalculator：毛利10.2%但净利因手续费仅9.6%时不激活阶梯")
    public void testNetRoiPreventsFalseLadderActivation() {
        PositionPnLCalculator calculator = new PositionPnLCalculator();
        position.setSide("LONG");
        position.setEntryPrice(new BigDecimal("50000.00"));
        position.setQuantity(new BigDecimal("0.1000"));
        position.setMarginAmount(new BigDecimal("1000.00"));
        position.setOpenFee(new BigDecimal("2.5000"));
        position.setAccumulatedFundingFee(new BigDecimal("1.0000"));

        // 现价 51020 (毛利: 102 USDT, 毛收益率: 10.2%)
        BigDecimal currentPrice = new BigDecimal("51020.00");
        PositionPnLCalculator.EvaluationResult eval = calculator.evaluatePosition(position, currentPrice, BigDecimal.ZERO);

        // 按毛收益率评估会激活 10% 档位
        LadderRetraceProfitRule.EvaluationResult grossEval = ladderRule.evaluate(position, eval.getGrossPnlPct());
        Assertions.assertEquals(new BigDecimal("0.10"), grossEval.newTier);

        // 真实净利润为 102 - 2.5 - 2.551 - 1.0 = 95.949 USDT (净收益率 9.59%)，不足以激活阶梯
        Assertions.assertTrue(eval.getNetPnlPct().compareTo(new BigDecimal("0.1000")) < 0);
        LadderRetraceProfitRule.EvaluationResult netEval = ladderRule.evaluate(position, eval.getNetPnlPct());
        Assertions.assertEquals(BigDecimal.ZERO, netEval.newTier);
        Assertions.assertFalse(netEval.shouldClose);
    }
}
