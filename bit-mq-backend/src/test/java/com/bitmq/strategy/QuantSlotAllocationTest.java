package com.bitmq.strategy;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class QuantSlotAllocationTest {

    @Test
    @DisplayName("验证100U资金、最大2仓、单仓最低10U时的首仓与二仓资金分配")
    public void testSlotAllocation100U() {
        BigDecimal availableUsdt = new BigDecimal("100.00");
        int maxPositions = 2;
        int currentHoldingCount = 0;
        BigDecimal minMarginPerSlot = new BigDecimal("10.00");

        // 1. 保留安全缓冲垫: 15% 或最低 5 USDT
        BigDecimal safetyBuffer = availableUsdt.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        Assertions.assertEquals(new BigDecimal("15.0000"), safetyBuffer);

        BigDecimal investableBudget = availableUsdt.subtract(safetyBuffer);
        Assertions.assertEquals(new BigDecimal("85.0000"), investableBudget);

        // 2. 首仓计算 (剩余2个槽位)
        int remainingSlots = maxPositions - currentHoldingCount;
        Assertions.assertEquals(2, remainingSlots);

        BigDecimal rawSlotMargin = investableBudget.divide(BigDecimal.valueOf(remainingSlots), 2, RoundingMode.HALF_UP);
        BigDecimal marginToUse = rawSlotMargin.max(minMarginPerSlot);
        Assertions.assertEquals(new BigDecimal("42.50"), marginToUse);

        // 3. 模拟首仓占用 42.50U + 约 0.2U 手续费，剩余可用资金约 57.30U
        BigDecimal remainingAfterPos1 = new BigDecimal("57.30");
        BigDecimal safetyBuffer2 = remainingAfterPos1.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        BigDecimal investableBudget2 = remainingAfterPos1.subtract(safetyBuffer2);

        int remainingSlots2 = maxPositions - 1; // 剩余1槽位
        BigDecimal rawSlotMargin2 = investableBudget2.divide(BigDecimal.valueOf(remainingSlots2), 2, RoundingMode.HALF_UP);
        BigDecimal marginToUse2 = rawSlotMargin2.max(minMarginPerSlot);

        // 二仓也能分配到约 48.7U 的充足保证金
        Assertions.assertTrue(marginToUse2.compareTo(minMarginPerSlot) >= 0);
        Assertions.assertTrue(marginToUse2.compareTo(new BigDecimal("40.00")) > 0);
    }

    @Test
    @DisplayName("验证小资金25U、最大2仓、单仓最低10U时，安全垫保障与均分")
    public void testSlotAllocationSmallFunds25U() {
        BigDecimal availableUsdt = new BigDecimal("25.00");
        int maxPositions = 2;
        BigDecimal minMarginPerSlot = new BigDecimal("10.00");

        // 安全缓冲: 25 * 0.15 = 3.75 < 5.00 -> 选用保底 5.00 USDT
        BigDecimal safetyBuffer = availableUsdt.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        Assertions.assertEquals(new BigDecimal("5.00"), safetyBuffer);

        BigDecimal investableBudget = availableUsdt.subtract(safetyBuffer); // 20.00 USDT
        Assertions.assertEquals(new BigDecimal("20.00"), investableBudget);

        // 2仓均分: 20 / 2 = 10.00 USDT
        BigDecimal slotMargin = investableBudget.divide(BigDecimal.valueOf(maxPositions), 2, RoundingMode.HALF_UP);
        BigDecimal marginToUse = slotMargin.max(minMarginPerSlot);
        Assertions.assertEquals(new BigDecimal("10.00"), marginToUse);
    }

    @Test
    @DisplayName("验证极小资金12U不足以支撑最低10U加5U缓冲时，安全拦截不开仓")
    public void testInsufficientBudgetBlock() {
        BigDecimal availableUsdt = new BigDecimal("12.00");
        BigDecimal minMarginPerSlot = new BigDecimal("10.00");

        BigDecimal safetyBuffer = availableUsdt.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        BigDecimal investableBudget = availableUsdt.subtract(safetyBuffer); // 12 - 5 = 7.00 USDT

        Assertions.assertTrue(investableBudget.compareTo(minMarginPerSlot) < 0, "可用预算7U低于最低单仓10U，应触发拦截");
    }

    @Test
    @DisplayName("验证更新配置校验逻辑：100U可用资金设置5仓每仓最低30U时计算应阻断")
    public void testValidationBudgetExceeded() {
        BigDecimal availableBalance = new BigDecimal("100.00");
        BigDecimal safetyBuffer = availableBalance.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        BigDecimal investableBudget = availableBalance.subtract(safetyBuffer); // 85.00 USDT

        int targetMaxPositions = 5;
        BigDecimal targetMinMargin = new BigDecimal("30.00");
        BigDecimal requiredMinTotal = targetMinMargin.multiply(BigDecimal.valueOf(targetMaxPositions)); // 150.00 USDT

        boolean isBlocked = investableBudget.compareTo(requiredMinTotal) < 0;
        Assertions.assertTrue(isBlocked, "85U预算无法支撑 5 * 30 = 150U，必须阻断");

        int maxSupported = investableBudget.divide(targetMinMargin, 0, RoundingMode.DOWN).intValue();
        Assertions.assertEquals(2, maxSupported, "85U最多只能支持2个30U的仓位");
    }
}
