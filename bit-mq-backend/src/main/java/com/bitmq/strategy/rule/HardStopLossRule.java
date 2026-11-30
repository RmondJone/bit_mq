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

    private static final BigDecimal DEFAULT_STOP_LOSS_PCT = new BigDecimal("0.1000"); // 10.0%
    private static final BigDecimal HARD_STOP_LOSS_THRESHOLD = new BigDecimal("-0.1000"); // -10.0%
    private static final BigDecimal EMERGENCY_FALLBACK_BUFFER = new BigDecimal("0.0300"); // 交易所止损已同步时的3%极端保护缓冲
    private static final BigDecimal ATR_STOP_MULTIPLIER = new BigDecimal("2.0"); // 2.0 倍结构周期 ATR 作为动态止损距
    private static final BigDecimal MIN_ATR_PRICE_STOP_PCT = new BigDecimal("0.0550"); // 价格止损距下限 5.5% (严格保证止损点位距开单价大于 5%)
    private static final BigDecimal MAX_ATR_PRICE_STOP_PCT = new BigDecimal("0.0800"); // 价格止损距上限 8.0%
    private static final BigDecimal MIN_PRICE_STOP_GUARD_PCT = new BigDecimal("0.0500"); // 代码兜底止损最小价格偏离门槛 5.0%
    private static final BigDecimal SAFE_LEVERAGE_MARGIN_SL_CAP = new BigDecimal("0.3000"); // 杠杆安全反推用的保证金止损上限 30%
    private static final BigDecimal PRICE_SL_FALLBACK_TOLERANCE = new BigDecimal("0.0040"); // 已同步交易所止损时的 0.4% 价格兜底容差

    public BigDecimal resolveHardStopLossPct(StrategyConfig config) {
        if (config != null && config.getHardStopLossPct() != null
                && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            return config.getHardStopLossPct();
        }
        return DEFAULT_STOP_LOSS_PCT;
    }

    /**
     * 基于结构周期 ATR 计算合理价格止损比例，并保证止损价距开单价严格大于 5%（下限 5.5%、上限 8.0%）：
     * - 纯代码确定性计算：取结构周期(优先1h) ATR% * 2.0，限制在 [5.5%, 8.0%] 价格波动区间
     * - 折算为保证金止损比例 (priceMovePct * leverage)，同时确保不低于 5.5% * leverage
     */
    public BigDecimal resolveAtrStopLossPct(MultiTimeframeMarketContext mtfContext, int leverage, BigDecimal hardStopLossCapPct) {
        BigDecimal cap = resolvePositiveCap(hardStopLossCapPct);
        int effectiveLev = Math.max(1, leverage);
        BigDecimal minMarginStopPct = MIN_ATR_PRICE_STOP_PCT.multiply(BigDecimal.valueOf(effectiveLev))
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal effectiveCap = cap.max(SAFE_LEVERAGE_MARGIN_SL_CAP).max(minMarginStopPct);

        BigDecimal priceStopPct = resolveClampedPriceStopPct(mtfContext);
        if (priceStopPct == null) {
            return minMarginStopPct.max(cap);
        }
        BigDecimal atrMarginStopPct = priceStopPct.multiply(BigDecimal.valueOf(effectiveLev))
                .setScale(4, RoundingMode.HALF_UP);
        return atrMarginStopPct.compareTo(effectiveCap) < 0 ? atrMarginStopPct : effectiveCap;
    }

    /**
     * 根据结构周期 ATR 与保证金止损承受上限反推安全杠杆上限，防止高波动下杠杆过高导致强平风险
     */
    public int resolveMaxSafeLeverageForAtr(MultiTimeframeMarketContext mtfContext, BigDecimal hardStopLossCapPct, int requestedLeverage) {
        int clampedReq = requestedLeverage > 0 ? Math.max(1, Math.min(10, requestedLeverage)) : 3;
        BigDecimal effectiveCap = resolvePositiveCap(hardStopLossCapPct).max(SAFE_LEVERAGE_MARGIN_SL_CAP);
        BigDecimal priceStopPct = resolveClampedPriceStopPct(mtfContext);
        if (priceStopPct == null) {
            return clampedReq;
        }
        int atrMaxLev = effectiveCap.divide(priceStopPct, 0, RoundingMode.FLOOR).intValue();
        int boundedMaxLev = Math.max(2, Math.min(10, atrMaxLev));
        return Math.min(clampedReq, boundedMaxLev);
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
            log.error("【触发严格硬止损】交易对: {}, 当前亏损率: {}% <= -10%, 立即执行市价止损平仓!",
                    position.getSymbol(),
                    currentRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
            return true;
        }
        return false;
    }

    /**
     * 综合检查硬止损与 ATR 动态价格止损：
     * - 严格保护：当前标记价相对开仓均价反向偏离未大于 5.0% 时，禁止代码层提前触发止损；
     * - 若交易所原生止损已同步，常规止损由交易所条件单触发，代码在发生滑点/条件单失效时按净值或价格容差兜底；
     * - 若未同步交易所止损，则同时监控净值硬止损与 ATR 止损价格线。
     */
    public boolean shouldFallbackStopLoss(TradingPosition position, BigDecimal currentNetRoi, BigDecimal hardStopLossPct) {
        if (currentNetRoi == null) {
            return false;
        }
        BigDecimal adversePriceMovePct = calculateAdversePriceMovePct(position);
        if (adversePriceMovePct != null && adversePriceMovePct.compareTo(MIN_PRICE_STOP_GUARD_PCT) <= 0) {
            return false;
        }

        int effectiveLev = (position != null && position.getLeverage() != null && position.getLeverage() > 0)
                ? position.getLeverage()
                : 1;
        BigDecimal minMarginStopPct = MIN_ATR_PRICE_STOP_PCT.multiply(BigDecimal.valueOf(effectiveLev))
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal rawBasePct = (hardStopLossPct != null && hardStopLossPct.compareTo(BigDecimal.ZERO) > 0)
                ? hardStopLossPct
                : DEFAULT_STOP_LOSS_PCT;
        BigDecimal basePct = rawBasePct.max(minMarginStopPct);

        if (position != null && Integer.valueOf(1).equals(position.getExchangeSlSynced())) {
            BigDecimal emergencyThreshold = basePct.add(EMERGENCY_FALLBACK_BUFFER).negate();
            if (currentNetRoi.compareTo(emergencyThreshold) <= 0) {
                log.error("【触发极端兜底硬止损】交易对: {}, 交易所止损未触发或发生极端穿仓, 当前净亏损率: {}% <= {}%, 立即执行代码兜底平仓!",
                        position.getSymbol(),
                        currentNetRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        emergencyThreshold.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
                return true;
            }
            if (isPriceStopLossBreached(position, PRICE_SL_FALLBACK_TOLERANCE)) {
                log.error("【触发ATR止损价格兜底】交易对: {}, 标记价 {} 已穿破止损价 {} 容差线，立即执行兜底平仓!",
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
            log.error("【触发ATR动态价格止损(未同步交易所止损)】交易对: {}, 标记价 {} 跌/涨破止损价 {}, 立即执行市价平仓!",
                    position.getSymbol(), position.getMarkPrice(), position.getStopLossPrice());
            return true;
        }
        return false;
    }

    private BigDecimal calculateAdversePriceMovePct(TradingPosition position) {
        if (position == null || position.getEntryPrice() == null || position.getMarkPrice() == null) {
            return null;
        }
        BigDecimal entry = position.getEntryPrice();
        BigDecimal mark = position.getMarkPrice();
        if (entry.compareTo(BigDecimal.ZERO) <= 0 || mark.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        boolean isLong = "LONG".equalsIgnoreCase(position.getSide());
        BigDecimal adverseDiff = isLong ? entry.subtract(mark) : mark.subtract(entry);
        return adverseDiff.divide(entry, 6, RoundingMode.HALF_UP);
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
