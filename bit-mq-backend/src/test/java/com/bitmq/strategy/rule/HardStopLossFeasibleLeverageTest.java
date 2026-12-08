package com.bitmq.strategy.rule;

import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

/**
 * 注释：杠杆可行性校验测试
 * 时间：2026/12/8 18:40
 * 作者：郭翰林
 */
public class HardStopLossFeasibleLeverageTest {

    private final HardStopLossRule rule = new HardStopLossRule();

    /**
     * 注释：构造 4h/1h/15m 三周期上下文，只有入场周期(15m) ATR 参与噪声估算
     * 时间：2026/12/8 18:40
     * 作者：郭翰林
     */
    private MultiTimeframeMarketContext contextWithEntryAtrPct(String atr15m) {
        TimeframeSnapshot h4 = TimeframeSnapshot.builder().timeframe("4h").atrPct(new BigDecimal("0.0230")).build();
        TimeframeSnapshot h1 = TimeframeSnapshot.builder().timeframe("1h").atrPct(new BigDecimal("0.0080")).build();
        TimeframeSnapshot m15 = TimeframeSnapshot.builder().timeframe("15m").atrPct(new BigDecimal(atr15m)).build();
        return MultiTimeframeMarketContext.builder()
                .symbol("SHIBUSDT")
                .timeframeSnapshots(List.of(h4, h1, m15))
                .build();
    }

    @Test
    @DisplayName("面板杠杆低于可行上限时保持不变，不主动放大也不压低")
    public void testPanelLeverageBelowFeasibleIsKept() {
        int leverage = rule.resolveFeasibleLeverage(5, new BigDecimal("0.05"), contextWithEntryAtrPct("0.0030"));
        Assertions.assertEquals(5, leverage);
    }

    @Test
    @DisplayName("5% 净值止损 + 0.6% 最小价格止损距时 20x 收敛为 7x")
    public void testHighLeverageConvergedToFeasible() {
        int leverage = rule.resolveFeasibleLeverage(20, new BigDecimal("0.05"), contextWithEntryAtrPct("0.0030"));
        // 杠杆 <= 5% / (0.6% + 0.1%) = 7.14 -> 7x
        Assertions.assertEquals(7, leverage);
    }

    @Test
    @DisplayName("入场周期高波动时杠杆进一步收敛")
    public void testVolatileEntryTimeframeLowersLeverage() {
        int leverage = rule.resolveFeasibleLeverage(20, new BigDecimal("0.05"), contextWithEntryAtrPct("0.0200"));
        // 1.5 x 2% = 3% 价格止损，5% / (3% + 0.1%) = 1.61 -> 1x
        Assertions.assertEquals(1, leverage);
    }

    @Test
    @DisplayName("ATR 缺失时退化为 0.6% 地板，不影响开单")
    public void testNoContextFallsBackToFloor() {
        int leverage = rule.resolveFeasibleLeverage(20, new BigDecimal("0.05"), null);
        Assertions.assertEquals(7, leverage);
    }

    @Test
    @DisplayName("面板止损放大后 20x 即可放开")
    public void testBiggerPanelStopAllowsHigherLeverage() {
        int leverage = rule.resolveFeasibleLeverage(20, new BigDecimal("0.15"), contextWithEntryAtrPct("0.0030"));
        Assertions.assertEquals(20, leverage, "15% 净值止损足以支撑 20x");
    }

    @Test
    @DisplayName("极端波动下也不返回 0，最少 1x，保证不会因该规则拒绝开单")
    public void testNeverReturnsZero() {
        int leverage = rule.resolveFeasibleLeverage(20, new BigDecimal("0.05"), contextWithEntryAtrPct("0.1000"));
        Assertions.assertEquals(1, leverage);
    }
}
