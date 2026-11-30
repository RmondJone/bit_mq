package com.bitmq.strategy.rule;

import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.util.ExchangePriceUtils;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Slf4j
@Component
public class HardStopLossRule {

    public static final BigDecimal DEFAULT_STOP_LOSS_PCT = new BigDecimal("0.0500"); // 默认 5.0% 保证金净亏损硬止损
    private static final BigDecimal HARD_STOP_LOSS_THRESHOLD = new BigDecimal("-0.0500"); // -5.0%
    private static final BigDecimal EMERGENCY_FALLBACK_BUFFER = new BigDecimal("0.0030"); // 已同步交易所止损时的 0.3% 极端滑点/失效兜底缓冲
    private static final BigDecimal ATR_STOP_MULTIPLIER = new BigDecimal("2.0"); // 2.0 倍结构周期 ATR 作为动态止损距
    private static final BigDecimal MIN_ATR_PRICE_STOP_PCT = new BigDecimal("0.0100"); // 价格止损参考下限 1.0%
    private static final BigDecimal MAX_ATR_PRICE_STOP_PCT = new BigDecimal("0.0450"); // 价格止损参考上限 4.5%
    private static final BigDecimal ROUND_TRIP_TAKER_FEE_RATE = new BigDecimal("0.0010"); // 预估开+平双边手续费名义比例 0.10%
    private static final BigDecimal PRICE_SL_FALLBACK_TOLERANCE = new BigDecimal("0.0015"); // 已同步交易所止损时的 0.15% 价格兜底容差

    public BigDecimal resolveHardStopLossPct(StrategyConfig config) {
        if (config != null && config.getHardStopLossPct() != null
                && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            return config.getHardStopLossPct();
        }
        return DEFAULT_STOP_LOSS_PCT;
    }

    /**
     * 基于结构周期 ATR 与面板配置的保证金硬止损上限计算止损比例：
     * - 严格以保证金净亏损上限 (hardStopLossCapPct，默认 5%) 为封顶，绝不突破用户配置的最大亏损底线
     * - 折算为开仓挂单价差时预扣双边 Taker 手续费，使交易所条件单触发后净亏损贴近目标止损线
     */
    public BigDecimal resolveAtrStopLossPct(MultiTimeframeMarketContext mtfContext, int leverage, BigDecimal hardStopLossCapPct) {
        BigDecimal cap = resolvePositiveCap(hardStopLossCapPct);
        int effectiveLev = Math.max(1, leverage);
        BigDecimal feeAdjustedCap = adjustForRoundTripFee(cap, effectiveLev);

        BigDecimal priceStopPct = resolveClampedPriceStopPct(mtfContext);
        if (priceStopPct == null) {
            return feeAdjustedCap;
        }
        BigDecimal atrMarginStopPct = priceStopPct.multiply(BigDecimal.valueOf(effectiveLev))
                .setScale(4, RoundingMode.HALF_UP);
        return atrMarginStopPct.compareTo(feeAdjustedCap) < 0 ? atrMarginStopPct : feeAdjustedCap;
    }

    /**
     * 根据结构周期 ATR 与保证金硬止损上限反推安全杠杆上限，避免高波动下被过窄止损震出
     */
    public int resolveMaxSafeLeverageForAtr(MultiTimeframeMarketContext mtfContext, BigDecimal hardStopLossCapPct, int requestedLeverage) {
        int clampedReq = requestedLeverage > 0 ? Math.max(1, Math.min(10, requestedLeverage)) : 3;
        BigDecimal cap = resolvePositiveCap(hardStopLossCapPct);
        BigDecimal priceStopPct = resolveClampedPriceStopPct(mtfContext);
        if (priceStopPct == null) {
            return clampedReq;
        }
        int atrMaxLev = cap.divide(priceStopPct, 0, RoundingMode.FLOOR).intValue();
        int boundedMaxLev = Math.max(1, Math.min(10, atrMaxLev));
        return Math.min(clampedReq, boundedMaxLev);
    }

    /**
     * 将保证金净止损比例换算为交易所条件单用的毛价差止损比例（预扣双边手续费）
     */
    public BigDecimal adjustForRoundTripFee(BigDecimal marginNetStopLossPct, int leverage) {
        BigDecimal cap = resolvePositiveCap(marginNetStopLossPct);
        int effectiveLev = Math.max(1, leverage);
        BigDecimal roundTripFeeMarginPct = ROUND_TRIP_TAKER_FEE_RATE.multiply(BigDecimal.valueOf(effectiveLev));
        BigDecimal grossStop = cap.subtract(roundTripFeeMarginPct);
        BigDecimal minGrossFloor = cap.multiply(new BigDecimal("0.40"));
        BigDecimal effectiveGross = grossStop.compareTo(minGrossFloor) > 0 ? grossStop : minGrossFloor;
        return effectiveGross.setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal resolvePositiveCap(BigDecimal hardStopLossCapPct) {
        return (hardStopLossCapPct != null && hardStopLossCapPct.compareTo(BigDecimal.ZERO) > 0)
                ? hardStopLossCapPct
                : DEFAULT_STOP_LOSS_PCT;
    }

    private BigDecimal resolveClampedPriceStopPct(MultiTimeframeMarketContext mtfContext) {
        BigDecimal structureAtrPct = extractStructureAtrPct(mtfContext);
        if (structureAtrPct == null || structureAtrPct.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        BigDecimal priceStopPct = structureAtrPct.multiply(ATR_STOP_MULTIPLIER);
        if (priceStopPct.compareTo(MIN_ATR_PRICE_STOP_PCT) < 0) {
            return MIN_ATR_PRICE_STOP_PCT;
        }
        if (priceStopPct.compareTo(MAX_ATR_PRICE_STOP_PCT) > 0) {
            return MAX_ATR_PRICE_STOP_PCT;
        }
        return priceStopPct;
    }

    private BigDecimal extractStructureAtrPct(MultiTimeframeMarketContext mtfContext) {
        if (mtfContext == null || mtfContext.getTimeframeSnapshots() == null || mtfContext.getTimeframeSnapshots().isEmpty()) {
            return null;
        }
        List<TimeframeSnapshot> snapshots = mtfContext.getTimeframeSnapshots();
        for (TimeframeSnapshot tf : snapshots) {
            if (tf != null && "1h".equalsIgnoreCase(tf.getTimeframe())
                    && tf.getAtrPct() != null && tf.getAtrPct().compareTo(BigDecimal.ZERO) > 0) {
                return tf.getAtrPct();
            }
        }
        if (snapshots.size() >= 2) {
            TimeframeSnapshot mid = snapshots.get(1);
            if (mid != null && mid.getAtrPct() != null && mid.getAtrPct().compareTo(BigDecimal.ZERO) > 0) {
                return mid.getAtrPct();
            }
        }
        for (TimeframeSnapshot tf : snapshots) {
            if (tf != null && tf.getAtrPct() != null && tf.getAtrPct().compareTo(BigDecimal.ZERO) > 0) {
                return tf.getAtrPct();
            }
        }
        return null;
    }

    /**
     * 根据开仓方向、价格、杠杆与止损比例计算同步给交易所的止损触发价格
     */
    public BigDecimal calculateStopLossPrice(String positionSide, BigDecimal entryPrice, int leverage, BigDecimal stopLossPct) {
        return ExchangePriceUtils.calculateStopLossPrice(positionSide, entryPrice, leverage, stopLossPct);
    }

    public boolean shouldStopLoss(TradingPosition position, BigDecimal currentRoi) {
        if (currentRoi == null) {
            return false;
        }
        if (currentRoi.compareTo(HARD_STOP_LOSS_THRESHOLD) <= 0) {
            log.error("【触发严格硬止损】交易对: {}, 当前亏损率: {}% <= -5%, 立即执行市价止损平仓!",
                    position.getSymbol(),
                    currentRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
            return true;
        }
        return false;
    }

    /**
     * 综合检查保证金净值硬止损与止损价格兜底：
     * - 严格按保证金净亏损比例 (默认 -5.0%) 触发止损，不再拦截小价格波动下的高杠杆亏损；
     * - 若交易所原生止损已同步：当标记价已击穿交易所止损价容差线，或净亏损已超过阈值 + 0.3% 缓冲仍未成交时，代码立即市价强平兜底；
     * - 若未同步交易所止损：净亏损达到阈值或标记价触及止损价时立即市价平仓。
     */
    public boolean shouldFallbackStopLoss(TradingPosition position, BigDecimal currentNetRoi, BigDecimal hardStopLossPct) {
        if (currentNetRoi == null) {
            return false;
        }
        BigDecimal basePct = resolvePositiveCap(hardStopLossPct);

        if (position != null && Integer.valueOf(1).equals(position.getExchangeSlSynced())) {
            BigDecimal emergencyThreshold = basePct.add(EMERGENCY_FALLBACK_BUFFER).negate();
            if (currentNetRoi.compareTo(emergencyThreshold) <= 0) {
                log.error("【触发净值硬止损兜底】交易对: {}, 交易所止损单未及时成交或发生穿仓, 当前净亏损率: {}% <= {}%, 立即执行代码市价平仓!",
                        position.getSymbol(),
                        currentNetRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        emergencyThreshold.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
                return true;
            }
            if (isPriceStopLossBreached(position, PRICE_SL_FALLBACK_TOLERANCE)) {
                log.error("【触发止损价格兜底】交易对: {}, 标记价 {} 已穿破止损价 {} 容差线且交易所条件单未成交，立即执行兜底平仓!",
                        position.getSymbol(), position.getMarkPrice(), position.getStopLossPrice());
                return true;
            }
            return false;
        }

        BigDecimal threshold = basePct.negate();
        if (currentNetRoi.compareTo(threshold) <= 0) {
            log.error("【触发严格硬止损(未同步交易所止损)】交易对: {}, 当前净亏损率: {}% <= {}%, 立即执行市价止损平仓!",
                    position.getSymbol(),
                    currentNetRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                    threshold.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
            return true;
        }
        if (position != null && isPriceStopLossBreached(position, BigDecimal.ZERO)) {
            log.error("【触发止损价格平仓(未同步交易所止损)】交易对: {}, 标记价 {} 已触及止损价 {}, 立即执行市价平仓!",
                    position.getSymbol(), position.getMarkPrice(), position.getStopLossPrice());
            return true;
        }
        return false;
    }

    private boolean isPriceStopLossBreached(TradingPosition position, BigDecimal toleranceRatio) {
        if (position == null || position.getStopLossPrice() == null || position.getMarkPrice() == null) {
            return false;
        }
        BigDecimal sl = position.getStopLossPrice();
        BigDecimal mark = position.getMarkPrice();
        if (sl.compareTo(BigDecimal.ZERO) <= 0 || mark.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        boolean isLong = "LONG".equalsIgnoreCase(position.getSide());
        if (isLong) {
            BigDecimal trigger = sl.multiply(BigDecimal.ONE.subtract(toleranceRatio));
            return mark.compareTo(trigger) <= 0;
        }
        BigDecimal trigger = sl.multiply(BigDecimal.ONE.add(toleranceRatio));
        return mark.compareTo(trigger) >= 0;
    }
}
