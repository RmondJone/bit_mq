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
    private static final BigDecimal MIN_PRICE_STOP_PCT = new BigDecimal("0.0060"); // 价格止损距硬下限 0.6%，窄于此必被盘口噪声扫损
    private static final BigDecimal ENTRY_NOISE_ATR_MULTIPLIER = new BigDecimal("1.5"); // 入场周期噪声按 1.5 倍 ATR 估算

    public BigDecimal resolveHardStopLossPct(StrategyConfig config) {
        if (config != null && config.getHardStopLossPct() != null
                && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            return config.getHardStopLossPct();
        }
        return DEFAULT_STOP_LOSS_PCT;
    }

    /**
     * 严格按面板配置的保证金净亏损比例换算交易所止损价：
     * - 不再按 ATR 收紧止损，确保面板设置 5% 就按 5% 保证金净亏损执行；
     * - 折算为开仓挂单价差时预扣双边 Taker 手续费，使交易所条件单触发后净亏损贴近目标止损线
     */
    public BigDecimal resolveExchangeStopLossPct(int leverage, BigDecimal hardStopLossCapPct) {
        BigDecimal cap = resolvePositiveCap(hardStopLossCapPct);
        int effectiveLev = Math.max(1, leverage);
        return adjustForRoundTripFee(cap, effectiveLev);
    }

    /**
     * 注释：计算价格止损距的合理下限，用于判断当前杠杆是否会把止损放进噪声区
     * 时间：2026/12/8 18:20
     * 作者：郭翰林
     * 说明：取"入场周期 ATR × 1.5"与 0.6% 的较大值；ATR 缺失时退化为 0.6% 地板，不影响开单。
     */
    public BigDecimal resolveMinPriceStopPct(MultiTimeframeMarketContext mtfContext) {
        BigDecimal entryAtrPct = extractEntryAtrPct(mtfContext);
        BigDecimal noiseStopPct = (entryAtrPct != null && entryAtrPct.compareTo(BigDecimal.ZERO) > 0)
                ? entryAtrPct.multiply(ENTRY_NOISE_ATR_MULTIPLIER)
                : BigDecimal.ZERO;
        return noiseStopPct.compareTo(MIN_PRICE_STOP_PCT) > 0 ? noiseStopPct : MIN_PRICE_STOP_PCT;
    }

    /**
     * 注释：按面板净值止损与当前波动率反推可行杠杆，只做上限收敛、绝不放大或拦截开单
     * 时间：2026/12/8 18:20
     * 作者：郭翰林
     * 推导：面板止损% = 杠杆 × (价格止损距 + 双边费率)，因此 杠杆 <= 面板止损% / (价格止损距 + 0.1%)
     *
     * @param requestedLeverage 面板配置杠杆（作为上限）
     * @param hardStopLossPct  面板保证金净值止损比例，如 5% 传 0.05
     * @param mtfContext       多周期上下文，用于取 ATR；为空时退化为仅按 0.6% 地板计算
     * @return 1 ~ requestedLeverage 之间的实际可用杠杆
     */
    public int resolveFeasibleLeverage(int requestedLeverage, BigDecimal hardStopLossPct,
                                       MultiTimeframeMarketContext mtfContext) {
        int requested = Math.max(1, requestedLeverage);
        BigDecimal cap = resolvePositiveCap(hardStopLossPct);
        BigDecimal minPriceStopPct = resolveMinPriceStopPct(mtfContext);
        BigDecimal denominator = minPriceStopPct.add(ROUND_TRIP_TAKER_FEE_RATE);
        if (denominator.compareTo(BigDecimal.ZERO) <= 0) {
            return requested;
        }
        int maxFeasibleLeverage = cap.divide(denominator, 0, RoundingMode.FLOOR).intValue();
        if (maxFeasibleLeverage < 1) {
            // 极端波动下 1x 也装不下面板止损，仍返回 1x（不阻断开单），由上层日志提示调整面板止损
            log.warn("【杠杆可行性校验】面板止损 {}% 在 1x 下仍窄于最小价格止损距 {}%，请提高面板净值止损或取消该单",
                    cap.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    minPriceStopPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString());
            return 1;
        }
        int feasible = Math.min(requested, maxFeasibleLeverage);
        if (feasible < requested) {
            log.info("【杠杆可行性校验】面板 {}x 收敛为 {}x：面板止损 {}% 仅能覆盖 {}% 价格波动(含双边费)，低于最小价格止损距 {}%",
                    requested, feasible,
                    cap.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    resolveExchangeStopLossPct(requested, cap).divide(BigDecimal.valueOf(requested), 6, RoundingMode.HALF_UP)
                            .multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    minPriceStopPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
        return feasible;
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

    /**
     * 注释：取入场周期（最小周期，如 15m）的 ATR 百分比，作为"盘口噪声"的度量
     * 时间：2026/12/8 18:22
     * 作者：郭翰林
     */
    private BigDecimal extractEntryAtrPct(MultiTimeframeMarketContext mtfContext) {
        if (mtfContext == null || mtfContext.getTimeframeSnapshots() == null || mtfContext.getTimeframeSnapshots().isEmpty()) {
            return null;
        }
        BigDecimal entryAtrPct = null;
        long entryMinutes = Long.MAX_VALUE;
        for (TimeframeSnapshot tf : mtfContext.getTimeframeSnapshots()) {
            if (tf == null || tf.getAtrPct() == null || tf.getAtrPct().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            long minutes = timeframeMinutes(tf.getTimeframe());
            if (minutes < entryMinutes) {
                entryMinutes = minutes;
                entryAtrPct = tf.getAtrPct();
            }
        }
        return entryAtrPct;
    }

    /**
     * 注释：把周期代码(1m/15m/1h/4h/1d)换算成分钟，无法识别时返回最大值
     * 时间：2026/12/8 18:46
     * 作者：郭翰林
     */
    private long timeframeMinutes(String code) {
        if (code == null || code.trim().isEmpty()) {
            return Long.MAX_VALUE;
        }
        String normalized = code.trim().toLowerCase();
        int digitsEnd = 0;
        while (digitsEnd < normalized.length() && Character.isDigit(normalized.charAt(digitsEnd))) {
            digitsEnd++;
        }
        if (digitsEnd == 0 || digitsEnd >= normalized.length()) {
            return Long.MAX_VALUE;
        }
        long value;
        try {
            value = Long.parseLong(normalized.substring(0, digitsEnd));
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
        return switch (normalized.charAt(digitsEnd)) {
            case 'm' -> value;
            case 'h' -> value * 60L;
            case 'd' -> value * 1440L;
            case 'w' -> value * 10080L;
            default -> Long.MAX_VALUE;
        };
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
     * - 严格按面板配置的保证金净亏损比例 (默认 -5.0%) 触发止损，未到达止损线绝不提前平仓；
     * - 若交易所原生止损已同步：仅在标记价真正触及/击穿止损价，或净亏损已超过阈值 + 0.3% 缓冲仍未成交时，代码才立即市价强平兜底；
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
            // 只在标记价已真正触及止损价时兜底，不再使用提前容差，避免在止损线之前被代码提前平仓
            if (isPriceStopLossBreached(position, BigDecimal.ZERO)) {
                log.error("【触发止损价格兜底】交易对: {}, 标记价 {} 已触及止损价 {} 且交易所条件单未成交，立即执行兜底平仓!",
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
