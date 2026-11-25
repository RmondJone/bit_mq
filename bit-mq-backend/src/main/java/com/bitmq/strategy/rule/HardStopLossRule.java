package com.bitmq.strategy.rule;

import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.util.ExchangePriceUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class HardStopLossRule {

    private static final BigDecimal DEFAULT_STOP_LOSS_PCT = new BigDecimal("0.1000"); // 10.0%
    private static final BigDecimal HARD_STOP_LOSS_THRESHOLD = new BigDecimal("-0.1000"); // -10.0%
    private static final BigDecimal EMERGENCY_FALLBACK_BUFFER = new BigDecimal("0.0300"); // 交易所止损已同步时的3%极端保护缓冲

    public BigDecimal resolveHardStopLossPct(StrategyConfig config) {
        if (config != null && config.getHardStopLossPct() != null
                && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            return config.getHardStopLossPct();
        }
        return DEFAULT_STOP_LOSS_PCT;
    }

    /**
     * 根据开仓方向、价格、杠杆与硬止损比例计算同步给交易所的止损触发价格
     */
    public BigDecimal calculateStopLossPrice(String positionSide, BigDecimal entryPrice, int leverage, BigDecimal hardStopLossPct) {
        return ExchangePriceUtils.calculateStopLossPrice(positionSide, entryPrice, leverage, hardStopLossPct);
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
     * 当交易所原生止损已同步时，常规 -10% 由交易所撮合自动触发，代码仅在极端滑点或交易所条件单失效时做最后兜底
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
        return false;
    }
}
