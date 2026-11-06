package com.bitmq.strategy.statemachine;

import lombok.Getter;

@Getter
public enum StrategyState {
    IDLE("就绪状态，等待启动"),
    SCANNING("多币种候选扫描与决策中"),
    POSITION_OPENING("开仓执行中"),
    MONITORING_NORMAL("正常持仓中，收益在 -10% ~ +10% 波动"),
    PROFIT_LADDER_LOCKED("阶梯保盈激活中 (已突破 10%/20%/30%...)"),
    EMERGENCY_CLOSING("止盈/止损/熔断平仓中"),
    COOLDOWN("平仓后防反复割肉冷却期"),
    PAUSED("策略已暂停"),
    STOPPED("策略已停止"),
    CIRCUIT_BREAKER_DEFENSE("黑天鹅熔断防守状态");

    private final String description;

    StrategyState(String description) {
        this.description = description;
    }
}
