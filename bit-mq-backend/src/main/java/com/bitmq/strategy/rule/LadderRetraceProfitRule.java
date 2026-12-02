package com.bitmq.strategy.rule;

import com.bitmq.domain.entity.TradingPosition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class LadderRetraceProfitRule {

    private static final BigDecimal STEP = new BigDecimal("0.05"); // 5% 阶梯步长
    private static final BigDecimal FIRST_LADDER_TRIGGER = new BigDecimal("0.06"); // +6% 净收益率激活阶梯锁盈
    private static final BigDecimal BREAKEVEN_TRIGGER_PEAK = new BigDecimal("0.04"); // +4% 峰值净收益率激活初级移动保本
    private static final BigDecimal BREAKEVEN_FLOOR = new BigDecimal("0.005"); // +0.5% 初级保本底线(覆盖双边手续费)
    private static final BigDecimal BREAKEVEN_FORCE_CLOSE_FLOOR = BigDecimal.ZERO; // 初级保本急跌强平线 0.0% (防止盈利单转为亏损)
    private static final BigDecimal IMMEDIATE_PROTECT_PEAK = new BigDecimal("0.05"); // +5% 峰值净收益率即开启 4% 立即保本
    private static final BigDecimal IMMEDIATE_PROTECT_FLOOR = new BigDecimal("0.04"); // 峰值达 5% 后跌破 4% 立即市价平仓
    private static final BigDecimal HIGH_BREAKEVEN_TRIGGER_PEAK = IMMEDIATE_PROTECT_PEAK; // +5% 峰值净收益率激活高阶锁盈保本
    private static final BigDecimal HIGH_BREAKEVEN_FLOOR = IMMEDIATE_PROTECT_FLOOR; // +4.0% 高阶保本锁盈底线
    private static final BigDecimal HIGH_BREAKEVEN_FORCE_CLOSE_FLOOR = new BigDecimal("0.025"); // 高阶保本急跌强平线 +2.5% (防止急跌直奔止损)
    private static final BigDecimal TRAILING_DRAWBACK_BUFFER = new BigDecimal("0.01"); // 档位容错缓冲 1%
    private static final BigDecimal GAP_DOWN_DROP = new BigDecimal("0.02"); // 瞬时跳空 2% 强平缓冲 (5%档位4%线->跌破+2%即强平)
    private static final BigDecimal PEAK_KEEP_RATIO = new BigDecimal("0.60"); // 峰值利润至少保留 60%
    private static final int BREAKEVEN_CONFIRM_TICKS = 2; // 保本跌破连续 2 次确认 (急跌直接 1 次强平)
    private static final int LADDER_CONFIRM_TICKS = 5; // 阶梯回撤连续 5 次确认 (防毛刺洗出，急跌 2% 直接强平)

    public static class EvaluationResult {
        public final boolean shouldClose;
        public final String triggerReason;
        public final BigDecimal newTier;
        public final int newRetraceCount;

        public EvaluationResult(boolean shouldClose, String triggerReason, BigDecimal newTier, int newRetraceCount) {
            this.shouldClose = shouldClose;
            this.triggerReason = triggerReason;
            this.newTier = newTier;
            this.newRetraceCount = newRetraceCount;
        }
    }

    public EvaluationResult evaluate(TradingPosition position, BigDecimal currentRoi) {
        BigDecimal highestTier = position.getHighestLadderTier() != null ? position.getHighestLadderTier() : BigDecimal.ZERO;
        int retraceCount = position.getRetraceCount() != null ? position.getRetraceCount() : 0;
        BigDecimal peakRoi = position.getPeakPnlPct() != null ? position.getPeakPnlPct() : currentRoi;
        if (currentRoi.compareTo(peakRoi) > 0) {
            peakRoi = currentRoi;
        }

        // 0. 5% 峰值 -> 4% 立即保本：峰值净收益率曾达到 +5%，一旦跌破 +4% 立即市价平仓，不再等待回落确认
        if (peakRoi.compareTo(IMMEDIATE_PROTECT_PEAK) >= 0 && currentRoi.compareTo(IMMEDIATE_PROTECT_FLOOR) < 0) {
            String immediateReason = highestTier.compareTo(STEP) >= 0
                    ? "LADDER_TAKE_PROFIT_" + formatTier(highestTier)
                    : "BREAKEVEN_HIGH_PROTECT_CLOSE";
            log.warn("【5%峰值-4%立即保本】交易对: {}, 峰值净收益率曾达 {}%, 当前 {}% 已跌破 4% 保本线, 立即市价平仓!",
                    position.getSymbol(), formatPct(peakRoi), formatPct(currentRoi));
            return new EvaluationResult(true, immediateReason, highestTier, retraceCount);
        }

        // 1. 检查阶梯晋级 (+6% 起步锁定 5% 档，随后每 5% 晋级: 10%, 15%, 20%...)
        if (currentRoi.compareTo(FIRST_LADDER_TRIGGER) >= 0) {
            BigDecimal currentTier = currentRoi.divide(STEP, 0, RoundingMode.FLOOR).multiply(STEP);
            if (currentTier.compareTo(highestTier) > 0) {
                log.info("【阶梯保盈晋级】交易对: {}, 净收益率从 {}% 晋升至阶梯: {}%, 回落计数重置为 0",
                        position.getSymbol(),
                        currentRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        currentTier.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP));
                highestTier = currentTier;
                retraceCount = 0;
            }
        }

        // 2. 已进入阶梯锁盈区 (highestTier >= 5%)
        if (highestTier.compareTo(STEP) >= 0) {
            BigDecimal tierFloor = highestTier.subtract(TRAILING_DRAWBACK_BUFFER);
            BigDecimal peakKeepFloor = peakRoi.multiply(PEAK_KEEP_RATIO).setScale(4, RoundingMode.HALF_UP);
            BigDecimal trailingFloor = tierFloor.max(peakKeepFloor);

            // 极端下杀保护：单次闪崩跌破动态保护线 2% 以上，无需等确认立即止盈
            if (currentRoi.compareTo(trailingFloor.subtract(GAP_DOWN_DROP)) < 0) {
                log.warn("【阶梯止盈-极端跳空强平】交易对: {}, 净收益率瞬跌至 {}%, 远低于动态锁盈线 {}%, 立即止盈!",
                        position.getSymbol(), formatPct(currentRoi), formatPct(trailingFloor));
                return new EvaluationResult(true, "LADDER_GAP_DOWN_FORCE_TP_" + formatTier(highestTier), highestTier, retraceCount);
            }

            if (currentRoi.compareTo(trailingFloor) < 0) {
                retraceCount++;
                log.warn("【阶梯回落预警】交易对: {}, 净收益率跌破动态锁盈线 {}% (当前收益: {}%, 峰值: {}%), 第 {}/{} 次回落",
                        position.getSymbol(),
                        formatPct(trailingFloor),
                        formatPct(currentRoi),
                        formatPct(peakRoi),
                        retraceCount,
                        LADDER_CONFIRM_TICKS);

                if (retraceCount >= LADDER_CONFIRM_TICKS) {
                    log.info("【触发阶梯止盈】交易对: {}, 连续 {} 次跌破锁盈线 {}%, 执行市价止盈平仓!",
                            position.getSymbol(), LADDER_CONFIRM_TICKS, formatPct(trailingFloor));
                    return new EvaluationResult(true, "LADDER_TAKE_PROFIT_" + formatTier(highestTier), highestTier, retraceCount);
                }
            } else {
                // 净收益率回到锁盈线之上，重置回落计数防止累积毛刺误平
                retraceCount = 0;
            }
            return new EvaluationResult(false, null, highestTier, retraceCount);
        }

        // 3. 尚未突破 +6% 阶梯但峰值已达 +5% 以上：4% 保本线已由步骤 0 立即强平，此处维持高阶保本状态
        if (peakRoi.compareTo(HIGH_BREAKEVEN_TRIGGER_PEAK) >= 0) {
            return evaluateBreakevenZone(
                    position, currentRoi, peakRoi, highestTier, retraceCount,
                    HIGH_BREAKEVEN_FLOOR, HIGH_BREAKEVEN_FORCE_CLOSE_FLOOR,
                    "+4.0% 高阶保本线", "BREAKEVEN_HIGH_GAP_DOWN_FORCE_CLOSE", "BREAKEVEN_HIGH_PROTECT_CLOSE"
            );
        }

        // 4. 峰值已达 +4.0% ~ +5.5%：激活初级移动保本底线 (+0.5% 净收益)，急跌破 0% 立即强平，杜绝“赚钱单变亏单”
        if (peakRoi.compareTo(BREAKEVEN_TRIGGER_PEAK) >= 0) {
            return evaluateBreakevenZone(
                    position, currentRoi, peakRoi, highestTier, retraceCount,
                    BREAKEVEN_FLOOR, BREAKEVEN_FORCE_CLOSE_FLOOR,
                    "+0.5% 初级保本线", "BREAKEVEN_GAP_DOWN_FORCE_CLOSE", "BREAKEVEN_PROTECT_CLOSE"
            );
        }

        return new EvaluationResult(false, null, highestTier, retraceCount);
    }

    /**
     * 评估移动保本区间：急跌跌破强平线时直接 1 次触发平仓，防止一路跌穿止损线；温和回落保本线下方连续确认 2 次后平仓
     */
    private EvaluationResult evaluateBreakevenZone(
            TradingPosition position,
            BigDecimal currentRoi,
            BigDecimal peakRoi,
            BigDecimal highestTier,
            int retraceCount,
            BigDecimal floor,
            BigDecimal forceCloseFloor,
            String floorLabel,
            String forceCloseReason,
            String confirmCloseReason
    ) {
        if (currentRoi.compareTo(forceCloseFloor) < 0) {
            log.warn("【移动保本-急跌强平】交易对: {}, 峰值曾达 {}%, 现净收益急跌至 {}% (< 强平线 {}%), 不再等待直接市价平仓!",
                    position.getSymbol(), formatPct(peakRoi), formatPct(currentRoi), formatPct(forceCloseFloor));
            return new EvaluationResult(true, forceCloseReason, highestTier, retraceCount + 1);
        }

        if (currentRoi.compareTo(floor) < 0) {
            retraceCount++;
            log.warn("【移动保本预警】交易对: {}, 峰值曾达 {}%，现净收益回落至 {}% (< {}), 第 {}/{} 次确认",
                    position.getSymbol(), formatPct(peakRoi), formatPct(currentRoi), floorLabel, retraceCount, BREAKEVEN_CONFIRM_TICKS);
            if (retraceCount >= BREAKEVEN_CONFIRM_TICKS) {
                log.info("【触发移动保本平仓】交易对: {}, 跌破 {} 连续 {} 次确认，执行市价保本平仓!",
                        position.getSymbol(), floorLabel, BREAKEVEN_CONFIRM_TICKS);
                return new EvaluationResult(true, confirmCloseReason, highestTier, retraceCount);
            }
        } else {
            retraceCount = 0;
        }
        return new EvaluationResult(false, null, highestTier, retraceCount);
    }

    private String formatTier(BigDecimal tier) {
        return tier.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).toPlainString() + "PCT";
    }

    private String formatPct(BigDecimal ratio) {
        return ratio.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
