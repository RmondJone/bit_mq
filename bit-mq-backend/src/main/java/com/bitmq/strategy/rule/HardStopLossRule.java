package com.bitmq.strategy.rule;

import com.bitmq.domain.entity.TradingPosition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class HardStopLossRule {

    private static final BigDecimal HARD_STOP_LOSS_THRESHOLD = new BigDecimal("-0.1000"); // -10.0%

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
}
