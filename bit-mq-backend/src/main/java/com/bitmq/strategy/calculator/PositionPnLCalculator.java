package com.bitmq.strategy.calculator;

import com.bitmq.domain.entity.TradingPosition;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class PositionPnLCalculator {

    public static final BigDecimal DEFAULT_TAKER_FEE_RATE = new BigDecimal("0.0005"); // 0.05% Taker 手续费率

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EvaluationResult {
        private BigDecimal grossPnl;               // 毛价差盈亏 (USDT)
        private BigDecimal grossPnlPct;            // 毛收益率 (未扣费)
        private BigDecimal openFee;                // 开仓手续费 (USDT)
        private BigDecimal estimatedCloseFee;       // 预估平仓手续费 (USDT)
        private BigDecimal accumulatedFundingFee;  // 累计资金费 (USDT, 正数表示扣除/支出，负数表示收入补贴)
        private BigDecimal netPnl;                 // 净盈亏 (USDT)
        private BigDecimal netPnlPct;              // 净收益率 (用于净值止盈止损)
    }

    /**
     * 计算单边 Taker 手续费 (按成交金额 * 费率)
     */
    public BigDecimal calculateTakerFee(BigDecimal price, BigDecimal quantity) {
        if (price == null || quantity == null) {
            return BigDecimal.ZERO;
        }
        return price.multiply(quantity).multiply(DEFAULT_TAKER_FEE_RATE).setScale(4, RoundingMode.HALF_UP);
    }

    /**
     * 计算买卖纯价差毛盈亏
     */
    public BigDecimal calculateGrossPnl(String side, BigDecimal entryPrice, BigDecimal currentPrice, BigDecimal quantity) {
        if (entryPrice == null || currentPrice == null || quantity == null) {
            return BigDecimal.ZERO;
        }
        if ("LONG".equalsIgnoreCase(side)) {
            return currentPrice.subtract(entryPrice).multiply(quantity).setScale(4, RoundingMode.HALF_UP);
        } else {
            return entryPrice.subtract(currentPrice).multiply(quantity).setScale(4, RoundingMode.HALF_UP);
        }
    }

    /**
     * 计算永续合约单次资金费结算金额
     * 正数: 表示持仓方需支付资金费(支出)
     * 负数: 表示持仓方获得资金费补贴(收入)
     *
     * 规则:
     * - 多头 (LONG): 名义价值 * fundingRate (fundingRate > 0 时多付空，fee 为正)
     * - 空头 (SHORT): 名义价值 * (-fundingRate) (fundingRate > 0 时空得资金费，fee 为负)
     */
    public BigDecimal calculateSingleFundingSettlement(String side, BigDecimal markPrice, BigDecimal quantity, BigDecimal fundingRate) {
        if (markPrice == null || quantity == null || fundingRate == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal notional = markPrice.multiply(quantity);
        if ("LONG".equalsIgnoreCase(side)) {
            return notional.multiply(fundingRate).setScale(4, RoundingMode.HALF_UP);
        } else {
            return notional.multiply(fundingRate.negate()).setScale(4, RoundingMode.HALF_UP);
        }
    }

    /**
     * 综合评定持仓当前在指定价格与资金费环境下的毛盈亏与真实净收益
     */
    public EvaluationResult evaluatePosition(TradingPosition position, BigDecimal currentPrice, BigDecimal currentFundingRate) {
        String side = position.getSide();
        BigDecimal entryPrice = position.getEntryPrice();
        BigDecimal quantity = position.getQuantity();
        BigDecimal marginAmount = position.getMarginAmount();

        // 1. 毛价差浮盈亏
        BigDecimal grossPnl = calculateGrossPnl(side, entryPrice, currentPrice, quantity);
        BigDecimal grossPnlPct = BigDecimal.ZERO;
        if (marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0) {
            grossPnlPct = grossPnl.divide(marginAmount, 4, RoundingMode.HALF_UP);
        }

        return buildEvaluationResult(position, grossPnl, grossPnlPct, currentPrice);
    }

    /**
     * 实盘同步模式下的持仓净值评估：直接使用交易所同步回来的真实未实现盈亏作为毛盈亏
     */
    public EvaluationResult evaluateLivePosition(TradingPosition position) {
        BigDecimal grossPnl = position.getUnrealizedPnl() != null ? position.getUnrealizedPnl() : BigDecimal.ZERO;
        BigDecimal marginAmount = position.getMarginAmount();
        BigDecimal grossPnlPct = position.getUnrealizedPnlPct();
        if ((grossPnlPct == null || grossPnlPct.compareTo(BigDecimal.ZERO) == 0)
                && grossPnl.compareTo(BigDecimal.ZERO) != 0
                && marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0) {
            grossPnlPct = grossPnl.divide(marginAmount, 4, RoundingMode.HALF_UP);
        }
        if (grossPnlPct == null) {
            grossPnlPct = BigDecimal.ZERO;
        }
        BigDecimal refPrice = position.getMarkPrice() != null && position.getMarkPrice().compareTo(BigDecimal.ZERO) > 0
                ? position.getMarkPrice()
                : position.getEntryPrice();
        return buildEvaluationResult(position, grossPnl, grossPnlPct, refPrice);
    }

    private EvaluationResult buildEvaluationResult(TradingPosition position, BigDecimal grossPnl, BigDecimal grossPnlPct, BigDecimal currentPrice) {
        BigDecimal entryPrice = position.getEntryPrice();
        BigDecimal quantity = position.getQuantity();
        BigDecimal marginAmount = position.getMarginAmount();

        // 2. 开仓手续费
        BigDecimal openFee = position.getOpenFee() != null ? position.getOpenFee() : calculateTakerFee(entryPrice, quantity);

        // 3. 动态预估平仓手续费
        BigDecimal estCloseFee = calculateTakerFee(currentPrice, quantity);

        // 4. 累计资金费
        BigDecimal accumulatedFundingFee = position.getAccumulatedFundingFee() != null ? position.getAccumulatedFundingFee() : BigDecimal.ZERO;

        // 5. 真实净盈亏 = 毛价差盈亏 - 开仓手续费 - 预估平仓手续费 - 累计资金费支出
        BigDecimal netPnl = grossPnl.subtract(openFee).subtract(estCloseFee).subtract(accumulatedFundingFee).setScale(4, RoundingMode.HALF_UP);

        // 6. 真实净收益率 (Net ROI)
        BigDecimal netPnlPct = BigDecimal.ZERO;
        if (marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0) {
            netPnlPct = netPnl.divide(marginAmount, 4, RoundingMode.HALF_UP);
        }

        return EvaluationResult.builder()
                .grossPnl(grossPnl)
                .grossPnlPct(grossPnlPct)
                .openFee(openFee)
                .estimatedCloseFee(estCloseFee)
                .accumulatedFundingFee(accumulatedFundingFee)
                .netPnl(netPnl)
                .netPnlPct(netPnlPct)
                .build();
    }
}
