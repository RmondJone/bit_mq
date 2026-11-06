package com.bitmq.strategy;

import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

public class BlackSwanRiskGuardTest {

    private BlackSwanRiskGuard riskGuard;

    @BeforeEach
    public void setup() {
        riskGuard = new BlackSwanRiskGuard();
    }

    @Test
    @DisplayName("测试点差异常黑天鹅熔断")
    public void testSpreadAnomalyCircuitBreaker() {
        MarketSnapshot normal = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("67000.00"))
                .spreadPct(new BigDecimal("0.0005")) // 0.05%
                .build();
        Assertions.assertTrue(riskGuard.isSafeToOpen(normal, 5));

        MarketSnapshot wideSpread = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("67000.00"))
                .spreadPct(new BigDecimal("0.0040")) // 0.4% > 0.3%
                .build();
        Assertions.assertFalse(riskGuard.isSafeToOpen(wideSpread, 5));
    }

    @Test
    @DisplayName("测试单日回撤超过15%触发日熔断")
    public void testDailyDrawdownBreached() {
        BigDecimal balance = new BigDecimal("10000.00");
        BigDecimal loss1000 = new BigDecimal("-1000.00"); // -10%
        Assertions.assertFalse(riskGuard.isDailyDrawdownBreached(loss1000, balance));

        BigDecimal loss1600 = new BigDecimal("-1600.00"); // -16% > -15%
        Assertions.assertTrue(riskGuard.isDailyDrawdownBreached(loss1600, balance));
    }
}
