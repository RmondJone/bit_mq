package com.bitmq.strategy.risk;

import com.bitmq.market.model.MarketSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class BlackSwanRiskGuard {

    private static final BigDecimal MAX_SPREAD_THRESHOLD = new BigDecimal("0.0030"); // 0.3% 点差
    private static final BigDecimal DAILY_DRAWDOWN_LIMIT = new BigDecimal("-0.1500"); // 15% 日回撤熔断 (保留工具方法，策略引擎默认 24 小时不启用停机熔断)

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
        if (initialBalanceUsdt == null || initialBalanceUsdt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        BigDecimal todayRoi = todayPnlUsdt.divide(initialBalanceUsdt, 4, RoundingMode.HALF_UP);
        if (todayRoi.compareTo(DAILY_DRAWDOWN_LIMIT) <= 0) {
            log.error("【单日最大回撤熔断】今日累计亏损率达到 {}% <= -15%，触发全天量化熔断!",
                    todayRoi.multiply(BigDecimal.valueOf(100)));
            return true;
        }
        return false;
    }
}
