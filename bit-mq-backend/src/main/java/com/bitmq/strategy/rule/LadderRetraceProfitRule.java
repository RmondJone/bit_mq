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
    private static final BigDecimal LADDER_ACTIVATION = new BigDecimal("0.10"); // +10% 净收益率才激活阶梯锁盈
    private static final BigDecimal TIER_LOCK_BUFFER = new BigDecimal("0.01"); // 档位锁盈缓冲 1%
    private static final BigDecimal PEAK_DRAWDOWN = new BigDecimal("0.02"); // 峰值最大回撤 2%
    private static final BigDecimal IMMEDIATE_PROTECT_PEAK = new BigDecimal("0.05"); // +5% 峰值净收益率即开启 4% 提前保本
    private static final BigDecimal IMMEDIATE_PROTECT_FLOOR = new BigDecimal("0.04"); // 峰值达 5% 后跌破 4% 立即市价平仓
    private static final int CONFIRM_TICKS = 5; // 跌破双轨止盈线连续 5 个快照确认后平仓 (约 8~10 秒)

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
        // 旧版本允许锁 5% 档，低于 10% 的残留档位在新规则下不再生效
        if (highestTier.compareTo(LADDER_ACTIVATION) < 0) {
            highestTier = BigDecimal.ZERO;
        }
        int confirmCount = position.getRetraceCount() != null ? position.getRetraceCount() : 0;
        BigDecimal peakRoi = position.getPeakPnlPct() != null ? position.getPeakPnlPct() : currentRoi;
        if (currentRoi.compareTo(peakRoi) > 0) {
            peakRoi = currentRoi;
        }

        // ① 早期保本：峰值净收益率曾达到 +5%，一旦跌破 +4% 立即市价平仓，作为 10% 阶梯激活前的兜底
        if (peakRoi.compareTo(IMMEDIATE_PROTECT_PEAK) >= 0 && currentRoi.compareTo(IMMEDIATE_PROTECT_FLOOR) < 0) {
            String immediateReason = highestTier.compareTo(LADDER_ACTIVATION) >= 0
                    ? "LADDER_TAKE_PROFIT_" + formatTier(highestTier)
                    : "BREAKEVEN_HIGH_PROTECT_CLOSE";
            log.warn("【5%峰值-4%提前保本】交易对: {}, 峰值净收益率曾达 {}%, 当前 {}% 已跌破 4% 保本线, 立即市价平仓!",
                    position.getSymbol(), formatPct(peakRoi), formatPct(currentRoi));
            return new EvaluationResult(true, immediateReason, highestTier, confirmCount);
        }

        // ② 阶梯晋级：净收益率达到 +10% 起，按 5% 步长晋级 (10%, 15%, 20%...)
        if (currentRoi.compareTo(LADDER_ACTIVATION) >= 0) {
            BigDecimal currentTier = currentRoi.divide(STEP, 0, RoundingMode.FLOOR).multiply(STEP);
            if (currentTier.compareTo(highestTier) > 0) {
                log.info("【阶梯锁盈晋级】交易对: {}, 净收益率 {}% 晋升至阶梯: {}%, 跌破确认计数重置为 0",
                        position.getSymbol(),
                        formatPct(currentRoi),
                        formatTier(currentTier));
                highestTier = currentTier;
                confirmCount = 0;
            }
        }

        // ③ 双轨止盈：止盈线 = max(锁定档位 - 1%, 历史峰值 - 2%)，连续 5 个快照跌破即市价止盈
        if (highestTier.compareTo(LADDER_ACTIVATION) >= 0) {
            BigDecimal tierFloor = highestTier.subtract(TIER_LOCK_BUFFER);
            BigDecimal peakFloor = peakRoi.subtract(PEAK_DRAWDOWN);
            BigDecimal profitFloor = tierFloor.max(peakFloor);

            if (currentRoi.compareTo(profitFloor) < 0) {
                confirmCount++;
                log.warn("【双轨止盈预警】交易对: {}, 净收益率 {}% 跌破双轨止盈线 {}% (档位线 {}%, 峰值线 {}%), 第 {}/{} 次确认",
                        position.getSymbol(),
                        formatPct(currentRoi),
                        formatPct(profitFloor),
                        formatPct(tierFloor),
                        formatPct(peakFloor),
                        confirmCount,
                        CONFIRM_TICKS);

                if (confirmCount >= CONFIRM_TICKS) {
                    log.info("【触发双轨止盈】交易对: {}, 连续 {} 次跌破双轨止盈线 {}%, 执行市价止盈平仓!",
                            position.getSymbol(), CONFIRM_TICKS, formatPct(profitFloor));
                    return new EvaluationResult(true, "LADDER_TAKE_PROFIT_" + formatTier(highestTier), highestTier, confirmCount);
                }
            } else {
                // 回到止盈线之上，重置确认计数
                confirmCount = 0;
            }
            return new EvaluationResult(false, null, highestTier, confirmCount);
        }

        // ④ 未达到 +10% 阶梯：不做阶梯止盈，仅由步骤 ① 的 +5%→+4% 提前保本与面板硬止损兜底
        return new EvaluationResult(false, null, highestTier, confirmCount);
    }

    private String formatTier(BigDecimal tier) {
        return tier.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).toPlainString() + "PCT";
    }

    private String formatPct(BigDecimal ratio) {
        return ratio.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
