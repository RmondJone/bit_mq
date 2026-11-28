package com.bitmq.strategy.risk;

import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.market.model.MarketSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Slf4j
@Component
public class BlackSwanRiskGuard {

    private static final BigDecimal MAX_SPREAD_THRESHOLD = new BigDecimal("0.0030"); // 0.3% 点差
    private static final BigDecimal DAILY_DRAWDOWN_LIMIT = new BigDecimal("-0.0500"); // 5% 单日净回撤熔断
    private static final int CONSECUTIVE_LOSS_LIMIT = 3; // 单日连续亏损平仓次数熔断门槛

    public boolean isSafeToOpen(MarketSnapshot snapshot, int requestedLeverage) {
        // 1. 杠杆上限硬限制 (最高不超过 10x)
        if (requestedLeverage > 10 || requestedLeverage < 1) {
            log.warn("【风控拦截】请求杠杆 {}x 违规，系统强制上限为 10x", requestedLeverage);
            return false;
        }

        // 2. 盘口点差检查 (防流动性瞬时真空黑天鹅)
        if (snapshot.getSpreadPct() != null && snapshot.getSpreadPct().compareTo(MAX_SPREAD_THRESHOLD) > 0) {
            log.warn("【黑天鹅熔断】盘口买卖点差 {}% > 0.3%，流动性枯竭风险，禁止开仓",
                    snapshot.getSpreadPct().multiply(BigDecimal.valueOf(100)));
            return false;
        }

        // 3. 价格有效性检查
        if (snapshot.getCurrentPrice() == null || snapshot.getCurrentPrice().compareTo(BigDecimal.ZERO) <= 0) {
            log.warn("【风控拦截】最新行情价格无效");
            return false;
        }

        return true;
    }

    public boolean isDailyDrawdownBreached(BigDecimal todayPnlUsdt, BigDecimal initialBalanceUsdt) {
        if (todayPnlUsdt == null || initialBalanceUsdt == null || initialBalanceUsdt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        BigDecimal todayRoi = todayPnlUsdt.divide(initialBalanceUsdt, 4, RoundingMode.HALF_UP);
        if (todayRoi.compareTo(DAILY_DRAWDOWN_LIMIT) <= 0) {
            log.error("【单日最大回撤熔断】今日累计净亏损率达到 {}% <= -5.0%，触发当日量化熔断!",
                    todayRoi.multiply(BigDecimal.valueOf(100)));
            return true;
        }
        return false;
    }

    /**
     * 检查今日最近连续亏损平仓笔数是否达到熔断上限（仅统计按时间倒序的最近连续亏损止损/风控平仓）
     */
    public boolean isConsecutiveLossesBreached(List<TradeOrder> todayCloseOrdersDesc) {
        if (todayCloseOrdersDesc == null || todayCloseOrdersDesc.size() < CONSECUTIVE_LOSS_LIMIT) {
            return false;
        }
        int consecutiveLosses = 0;
        for (TradeOrder order : todayCloseOrdersDesc) {
            BigDecimal netPnl = order.getNetRealizedPnl() != null ? order.getNetRealizedPnl() : order.getRealizedPnl();
            if (netPnl != null && netPnl.compareTo(BigDecimal.ZERO) < 0) {
                consecutiveLosses++;
                if (consecutiveLosses >= CONSECUTIVE_LOSS_LIMIT) {
                    log.error("【连续亏损熔断】今日已连续 {} 笔平仓亏损，触发风控熔断暂停开新仓!", consecutiveLosses);
                    return true;
                }
            } else if (netPnl != null && netPnl.compareTo(BigDecimal.ZERO) > 0) {
                break;
            }
        }
        return false;
    }
}
