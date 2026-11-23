package com.bitmq.strategy;

import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class PositionPnLCalculatorTest {

    private PositionPnLCalculator calculator;

    @BeforeEach
    public void setup() {
        calculator = new PositionPnLCalculator();
    }

    @Test
    @DisplayName("测试做多多头持仓在包含手续费时的毛盈亏与净盈亏折算")
    public void testLongPositionNetPnl() {
        TradingPosition position = new TradingPosition();
        position.setSymbol("BTCUSDT");
        position.setSide("LONG");
        position.setEntryPrice(new BigDecimal("50000.00"));
        position.setQuantity(new BigDecimal("0.1000"));
        position.setMarginAmount(new BigDecimal("1000.00"));
        position.setOpenFee(new BigDecimal("2.5000")); // 50000 * 0.1 * 0.0005
        position.setAccumulatedFundingFee(BigDecimal.ZERO);

        BigDecimal currentPrice = new BigDecimal("51000.00");
        BigDecimal currentFundingRate = BigDecimal.ZERO;

        PositionPnLCalculator.EvaluationResult result = calculator.evaluatePosition(position, currentPrice, currentFundingRate);

        // 毛价差: (51000 - 50000) * 0.1 = 100 USDT
        Assertions.assertEquals(0, new BigDecimal("100.0000").compareTo(result.getGrossPnl()));
        // 毛收益率: 100 / 1000 = 10.0%
        Assertions.assertEquals(0, new BigDecimal("0.1000").compareTo(result.getGrossPnlPct()));

        // 预估平仓手续费: 51000 * 0.1 * 0.0005 = 2.55 USDT
        Assertions.assertEquals(0, new BigDecimal("2.5500").compareTo(result.getEstimatedCloseFee()));

        // 净盈亏: 100 - 2.50 - 2.55 = 94.95 USDT
        Assertions.assertEquals(0, new BigDecimal("94.9500").compareTo(result.getNetPnl()));
        // 净收益率: 94.95 / 1000 = 0.09495 -> 9.50%
        Assertions.assertEquals(new BigDecimal("0.0950"), result.getNetPnlPct().setScale(4, RoundingMode.HALF_UP));
    }

    @Test
    @DisplayName("测试做空空头持仓在包含手续费时的亏损扩大与净止损敏感度")
    public void testShortPositionLossExpansion() {
        TradingPosition position = new TradingPosition();
        position.setSymbol("BTCUSDT");
        position.setSide("SHORT");
        position.setEntryPrice(new BigDecimal("50000.00"));
        position.setQuantity(new BigDecimal("0.1000"));
        position.setMarginAmount(new BigDecimal("1000.00"));
        position.setOpenFee(new BigDecimal("2.5000"));
        position.setAccumulatedFundingFee(BigDecimal.ZERO);

        // 价格上涨到 50920 (毛亏损: -92 USDT = -9.2% 毛损)
        BigDecimal currentPrice = new BigDecimal("50920.00");
        BigDecimal currentFundingRate = BigDecimal.ZERO;

        PositionPnLCalculator.EvaluationResult result = calculator.evaluatePosition(position, currentPrice, currentFundingRate);

        // 毛亏损 -92 USDT (-9.2%)
        Assertions.assertEquals(0, new BigDecimal("-92.0000").compareTo(result.getGrossPnl()));
        Assertions.assertEquals(0, new BigDecimal("-0.0920").compareTo(result.getGrossPnlPct()));

        // 扣除开仓费 2.5 + 平仓费 2.546 = 5.046 USDT
        // 净亏损 = -92 - 2.5 - 2.546 = -97.046 USDT
        Assertions.assertTrue(result.getNetPnl().compareTo(new BigDecimal("-97.0000")) < 0);
        // 净收益率 = -9.7%
        Assertions.assertTrue(result.getNetPnlPct().compareTo(result.getGrossPnlPct()) < 0);
    }

    @Test
    @DisplayName("测试永续合约资金费率单次结算计算")
    public void testFundingFeeSettlement() {
        // 多头在正资金费率 (0.01% = 0.0001) 下应扣款支出 (正数)
        BigDecimal longFee = calculator.calculateSingleFundingSettlement("LONG", new BigDecimal("50000.00"), new BigDecimal("0.1000"), new BigDecimal("0.0001"));
        Assertions.assertEquals(0, new BigDecimal("0.5000").compareTo(longFee));

        // 空头在正资金费率下应获得补贴 (负数表示成本减少/收入)
        BigDecimal shortFee = calculator.calculateSingleFundingSettlement("SHORT", new BigDecimal("50000.00"), new BigDecimal("0.1000"), new BigDecimal("0.0001"));
        Assertions.assertEquals(0, new BigDecimal("-0.5000").compareTo(shortFee));
    }
}
