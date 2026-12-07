package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "策略运行综合状态响应 DTO")
public class StrategyStatusResponseDto {

    @Schema(description = "策略运行状态: RUNNING, STOPPED, PAUSED")
    private String strategyStatus;

    @Schema(description = "底层状态机当前阶段: IDLE, SCANNING, MONITORING_NORMAL, PROFIT_LADDER_LOCKED 等")
    private String currentState;

    @Schema(description = "状态中文说明")
    private String stateDescription;

    @Schema(description = "当前操作币种")
    private String activeSymbol;

    @Schema(description = "候选监控币种池")
    private String targetSymbols;

    @Schema(description = "默认杠杆倍数")
    private Integer leverage;

    @Schema(description = "当前选用的大模型量化大脑: DEEPSEEK, OPENAI, CLAUDE, GEMINI")
    private String llmProvider;

    @Schema(description = "喂给大模型的K线周期组合逗号分隔: 1m,5m,15m,1h,4h,1d")
    private String klineTimeframes;

    @Schema(description = "当前激活接入的实盘交易所: BINANCE, OKX, BYBIT")
    private String activeExchange;

    @Schema(description = "账户总权益 USDT")
    private BigDecimal totalBalance;

    @Schema(description = "可用保证金 USDT")
    private BigDecimal availableBalance;

    @Schema(description = "今日累计盈亏 USDT")
    private BigDecimal todayPnl;

    @Schema(description = "今日累计回报率")
    private BigDecimal todayPnlPct;

    @Schema(description = "当前活动开仓数量")
    private Integer activePositionsCount;

    @Schema(description = "最大允许同时持仓数量 (默认 2)")
    private Integer maxActivePositions;

    @Schema(description = "单仓最低保证金 (USDT, 默认 10.00)")
    private BigDecimal minMarginAmount;

    @Schema(description = "保证金硬止损比例 (如 0.0500 表示 5%)")
    private BigDecimal hardStopLossPct;

    @Schema(description = "黑天鹅熔断状态: 0-正常, 1-熔断防守中")
    private Integer circuitBreakerActive;

    @Schema(description = "紧急急停平仓是否进行中")
    private Boolean closingInProgress;

    @Schema(description = "紧急急停待平仓剩余笔数")
    private Integer closingRemaining;

    @Schema(description = "最近一次紧急急停平仓成功笔数")
    private Integer closingSuccessCount;

    @Schema(description = "最近一次紧急急停平仓失败笔数")
    private Integer closingFailedCount;

    @Schema(description = "最近一次紧急急停平仓结果摘要")
    private String closingResult;

    @Schema(description = "当前连续自动亏损笔数")
    private Integer consecutiveLosses;

    @Schema(description = "是否处于连亏暂停开仓状态")
    private Boolean lossPaused;

    @Schema(description = "连亏暂停剩余秒数，0 表示未暂停")
    private Long lossPauseRemainingSeconds;
}
