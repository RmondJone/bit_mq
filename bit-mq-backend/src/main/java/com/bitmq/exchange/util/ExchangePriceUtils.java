package com.bitmq.exchange.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 交易所止损触发价计算与价格步长(tickSize)对齐工具类
 */
public final class ExchangePriceUtils {

    private static final BigDecimal DEFAULT_STOP_LOSS_PCT = new BigDecimal("0.1000");

    private ExchangePriceUtils() {
    }

    /**
     * 根据持仓方向、开仓价格、杠杆倍数与保证金止损比例计算止损触发价格
     * - LONG:  entryPrice * (1 - stopLossPct / leverage)
     * - SHORT: entryPrice * (1 + stopLossPct / leverage)
     */
    public static BigDecimal calculateStopLossPrice(
            String positionSide,
            BigDecimal entryPrice,
            int leverage,
            BigDecimal stopLossPct
    ) {
        if (entryPrice == null || entryPrice.compareTo(BigDecimal.ZERO) <= 0 || leverage <= 0) {
            return null;
        }
        BigDecimal effectivePct = (stopLossPct != null && stopLossPct.compareTo(BigDecimal.ZERO) > 0)
                ? stopLossPct
                : DEFAULT_STOP_LOSS_PCT;
        BigDecimal priceMoveRatio = effectivePct.divide(BigDecimal.valueOf(leverage), 8, RoundingMode.HALF_UP);
        boolean isShort = "SHORT".equalsIgnoreCase(positionSide) || "SELL".equalsIgnoreCase(positionSide);
        BigDecimal factor = isShort
                ? BigDecimal.ONE.add(priceMoveRatio)
                : BigDecimal.ONE.subtract(priceMoveRatio);
        if (factor.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return entryPrice.multiply(factor).setScale(8, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    /**
     * 按交易所合约最小变动价位 (tickSize) 对齐止损触发价格，避免精度校验被拒
     * LONG 向下取整、SHORT 向上取整，防止精度取整导致贴近现价误触发
     */
    public static BigDecimal alignStopLossPrice(BigDecimal rawPrice, BigDecimal tickSize, String positionSide) {
        if (rawPrice == null || rawPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        if (tickSize == null || tickSize.compareTo(BigDecimal.ZERO) <= 0) {
            return rawPrice.setScale(8, RoundingMode.HALF_UP).stripTrailingZeros();
        }
        boolean isShort = "SHORT".equalsIgnoreCase(positionSide) || "SELL".equalsIgnoreCase(positionSide);
        RoundingMode mode = isShort ? RoundingMode.UP : RoundingMode.DOWN;
        BigDecimal steps = rawPrice.divide(tickSize, 0, mode);
        if (steps.compareTo(BigDecimal.ONE) < 0) {
            steps = BigDecimal.ONE;
        }
        return steps.multiply(tickSize).stripTrailingZeros();
    }
}
