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
    private static final BigDecimal MIN_ATR_PRICE_STOP_PCT = new BigDecimal("0.0120"); // 价格止损距下限 1.2% (防插针噪音)
    private static final BigDecimal MAX_ATR_PRICE_STOP_PCT = new BigDecimal("0.0450"); // 价格止损距上限 4.5%
    private static final BigDecimal PRICE_SL_FALLBACK_TOLERANCE = new BigDecimal("0.0040"); // 已同步交易所止损时的 0.4% 价格兜底容差

    public BigDecimal resolveHardStopLossPct(StrategyConfig config) {
        if (config != null && config.getHardStopLossPct() != null
                && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            return config.getHardStopLossPct();
        }
        return DEFAULT_STOP_LOSS_PCT;
    }

    /**
     * 基于结构周期 ATR 计算合理价格止损比例，并受硬止损上限约束：
     * - 纯代码确定性计算：取结构周期(优先1h) ATR% * 2.0，限制在 [1.2%, 4.5%] 价格波动区间
     * - 折算为保证金止损比例 (priceMovePct * leverage)，且不超过配置硬止损上限(如 10%)
     */
    public BigDecimal resolveAtrStopLossPct(MultiTimeframeMarketContext mtfContext, int leverage, BigDecimal hardStopLossCapPct) {
        BigDecimal cap = (hardStopLossCapPct != null && hardStopLossCapPct.compareTo(BigDecimal.ZERO) > 0)
                ? hardStopLossCapPct
                : DEFAULT_STOP_LOSS_PCT;
        int effectiveLev = Math.max(1, leverage);
        BigDecimal structureAtrPct = extractStructureAtrPct(mtfContext);
        if (structureAtrPct == null || structureAtrPct.compareTo(BigDecimal.ZERO) <= 0) {
            return cap;
        }
        BigDecimal priceStopPct = structureAtrPct.multiply(ATR_STOP_MULTIPLIER);
        if (priceStopPct.compareTo(MIN_ATR_PRICE_STOP_PCT) < 0) {
            priceStopPct = MIN_ATR_PRICE_STOP_PCT;
        } else if (priceStopPct.compareTo(MAX_ATR_PRICE_STOP_PCT) > 0) {
            priceStopPct = MAX_ATR_PRICE_STOP_PCT;
        }
        BigDecimal atrMarginStopPct = priceStopPct.multiply(BigDecimal.valueOf(effectiveLev))
                .setScale(4, RoundingMode.HALF_UP);
        return atrMarginStopPct.compareTo(cap) < 0 ? atrMarginStopPct : cap;
    }

    /**
     * 根据结构周期 ATR 与硬止损上限反推安全杠杆上限，防止杠杆过高导致 2x ATR 还没走到就先被 -10% 硬止损打掉
     */
    public int resolveMaxSafeLeverageForAtr(MultiTimeframeMarketContext mtfContext, BigDecimal hardStopLossCapPct, int requestedLeverage) {
        int clampedReq = requestedLeverage > 0 ? Math.max(1, Math.min(10, requestedLeverage)) : 3;
        BigDecimal cap = (hardStopLossCapPct != null && hardStopLossCapPct.compareTo(BigDecimal.ZERO) > 0)
                ? hardStopLossCapPct
                : DEFAULT_STOP_LOSS_PCT;
        BigDecimal structureAtrPct = extractStructureAtrPct(mtfContext);
        if (structureAtrPct == null || structureAtrPct.compareTo(BigDecimal.ZERO) <= 0) {
            return clampedReq;
        }
        BigDecimal priceStopPct = structureAtrPct.multiply(ATR_STOP_MULTIPLIER);
        if (priceStopPct.compareTo(MIN_ATR_PRICE_STOP_PCT) < 0) {
            priceStopPct = MIN_ATR_PRICE_STOP_PCT;
        }
        int atrMaxLev = cap.divide(priceStopPct, 0, RoundingMode.FLOOR).intValue();
        int boundedMaxLev = Math.max(2, Math.min(10, atrMaxLev));
        return Math.min(clampedReq, boundedMaxLev);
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
     * - 若交易所原生止损已同步，常规止损由交易所条件单触发，代码在发生滑点/条件单失效时按净值或价格容差兜底；
     * - 若未同步交易所止损，则同时监控净值硬止损与 ATR 止损价格线。
     */
    public boolean shouldFallbackStopLoss(TradingPosition position, BigDecimal currentNetRoi, BigDecimal hardStopLossPct) {
        if (currentNetRoi == null) {
            return false;
        }
        BigDecimal basePct = (hardStopLossPct != null && hardStopLossPct.compareTo(BigDecimal.ZERO) > 0)
                ? hardStopLossPct
                : DEFAULT_STOP_LOSS_PCT;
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
