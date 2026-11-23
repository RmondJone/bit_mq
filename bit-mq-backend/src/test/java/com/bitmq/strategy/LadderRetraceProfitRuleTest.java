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
    }

    @Test
    @DisplayName("测试首次突破10%档位并连续2次回落触发止盈")
    public void testFirstTierRetraceTakeProfit() {
        // 1. 冲高到 +12%
        LadderRetraceProfitRule.EvaluationResult res1 = ladderRule.evaluate(position, new BigDecimal("0.1200"));
        Assertions.assertFalse(res1.shouldClose);
        Assertions.assertEquals(new BigDecimal("0.10"), res1.newTier);
        Assertions.assertEquals(0, res1.newRetraceCount);

        // 更新持仓状态
        position.setHighestLadderTier(res1.newTier);
        position.setRetraceCount(res1.newRetraceCount);

        // 2. 回落到 +9.5% (第1次回退)
        LadderRetraceProfitRule.EvaluationResult res2 = ladderRule.evaluate(position, new BigDecimal("0.0950"));
        Assertions.assertFalse(res2.shouldClose);
        Assertions.assertEquals(1, res2.newRetraceCount);

        position.setRetraceCount(res2.newRetraceCount);

        // 3. 再次回落或维持在 +9.2% (第2次回退)
        LadderRetraceProfitRule.EvaluationResult res3 = ladderRule.evaluate(position, new BigDecimal("0.0920"));
        Assertions.assertTrue(res3.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_10PCT", res3.triggerReason);
    }

    @Test
    @DisplayName("测试阶梯晋级至20%并重置回落计数，随后回落20%以下止盈")
    public void testSecondTierPromotionAndRetrace() {
        // 1. 突破 10%
        LadderRetraceProfitRule.EvaluationResult res1 = ladderRule.evaluate(position, new BigDecimal("0.1500"));
        position.setHighestLadderTier(res1.newTier); // 10%

        // 2. 发生过1次回落
        LadderRetraceProfitRule.EvaluationResult res2 = ladderRule.evaluate(position, new BigDecimal("0.0950"));
        position.setRetraceCount(res2.newRetraceCount); // 1
        Assertions.assertEquals(1, position.getRetraceCount());

        // 3. 强势上攻直接突破 20% (例如达到 23%) -> 应晋级至 20% 且清零回落计数
        LadderRetraceProfitRule.EvaluationResult res3 = ladderRule.evaluate(position, new BigDecimal("0.2300"));
        Assertions.assertFalse(res3.shouldClose);
        Assertions.assertEquals(new BigDecimal("0.20"), res3.newTier);
        Assertions.assertEquals(0, res3.newRetraceCount);

        position.setHighestLadderTier(res3.newTier);
        position.setRetraceCount(res3.newRetraceCount);

        // 4. 从 20% 档位回落至 19.5% (第1次跌破 20%)
        LadderRetraceProfitRule.EvaluationResult res4 = ladderRule.evaluate(position, new BigDecimal("0.1950"));
        Assertions.assertFalse(res4.shouldClose);
        Assertions.assertEquals(1, res4.newRetraceCount);
        position.setRetraceCount(res4.newRetraceCount);

        // 5. 再次回落至 19.0% (第2次跌破 20%) -> 必须触发止盈
        LadderRetraceProfitRule.EvaluationResult res5 = ladderRule.evaluate(position, new BigDecimal("0.1900"));
        Assertions.assertTrue(res5.shouldClose);
        Assertions.assertEquals("LADDER_TAKE_PROFIT_20PCT", res5.triggerReason);
    }

    @Test
    @DisplayName("测试结合PositionPnLCalculator：毛利10.2%但净利因手续费仅9.6%时，阻止虚假阶梯锁定")
    public void testNetRoiPreventsFalseLadderLock() {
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

        // 如果按毛收益率评估，会错误判定晋升为 10% 阶梯档位
        LadderRetraceProfitRule.EvaluationResult grossEval = ladderRule.evaluate(position, eval.getGrossPnlPct());
        Assertions.assertEquals(new BigDecimal("0.10"), grossEval.newTier);

        // 但真实净利润为 102 - 2.5 - 2.551 - 1.0 = 95.949 USDT (净收益率 9.59%)
        Assertions.assertTrue(eval.getNetPnlPct().compareTo(new BigDecimal("0.1000")) < 0);

        // 按真实净收益率评估，不应虚假锁盈，保护真实利润
        LadderRetraceProfitRule.EvaluationResult netEval = ladderRule.evaluate(position, eval.getNetPnlPct());
        Assertions.assertEquals(BigDecimal.ZERO, netEval.newTier);
        Assertions.assertFalse(netEval.shouldClose);
    }
}
