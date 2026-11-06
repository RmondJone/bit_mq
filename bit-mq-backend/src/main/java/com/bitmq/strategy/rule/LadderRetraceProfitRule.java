package com.bitmq.strategy.rule;

import com.bitmq.domain.entity.TradingPosition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class LadderRetraceProfitRule {

    private static final BigDecimal STEP = new BigDecimal("0.10"); // 10% 阶梯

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

        // 1. 检查阶梯晋级 (例如突破 10%, 20%, 30%...)
        if (currentRoi.compareTo(STEP) >= 0) {
            BigDecimal currentTier = currentRoi.divide(STEP, 0, RoundingMode.FLOOR).multiply(STEP);
            if (currentTier.compareTo(highestTier) > 0) {
                log.info("【阶梯保盈晋级】交易对: {}, 收益率从 {}% 晋升至阶梯: {}%, 回落计数重置为 0",
                        position.getSymbol(),
                        currentRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        currentTier.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP));
                highestTier = currentTier;
                retraceCount = 0;
            }
        }

        // 2. 检查是否跌破已锁定的最高阶梯
        if (highestTier.compareTo(STEP) >= 0) {
            // 极端下杀保护：如果单次闪崩直接跌破上一档(例如 25% 瞬跌至 9%)，无需等第 2 次，立即止盈
            if (currentRoi.compareTo(highestTier.subtract(STEP)) < 0) {
                log.warn("【阶梯止盈-极端跳空强平】交易对: {}, 收益率瞬跌至 {}%, 远低于阶梯 {}%, 立即止盈!",
                        position.getSymbol(), currentRoi, highestTier);
                return new EvaluationResult(true, "LADDER_GAP_DOWN_FORCE_TP_" + formatTier(highestTier), highestTier, retraceCount);
            }

            // 跌破当前档位
            if (currentRoi.compareTo(highestTier) < 0) {
                retraceCount++;
                log.warn("【阶梯回落预警】交易对: {}, 收益率跌破 {}% 档位 (当前收益: {}%), 第 {}/2 次回落",
                        position.getSymbol(),
                        formatTier(highestTier),
                        currentRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        retraceCount);

                if (retraceCount >= 2) {
                    log.info("【触发阶梯止盈】交易对: {}, 连续 2 次回落跌破 {}% 档位，执行市价止盈平仓!",
                            position.getSymbol(), formatTier(highestTier));
                    return new EvaluationResult(true, "LADDER_TAKE_PROFIT_" + formatTier(highestTier), highestTier, retraceCount);
                }
            }
        }

        return new EvaluationResult(false, null, highestTier, retraceCount);
    }

    private String formatTier(BigDecimal tier) {
        return tier.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).toPlainString() + "PCT";
    }
}
