package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("t_strategy_config")
@Schema(description = "策略运行参数配置实体")
public class StrategyConfig implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "策略名称")
    private String strategyName;

    @Schema(description = "状态: RUNNING, PAUSED, STOPPED, EMERGENCY_KILL")
    private String status;

    @Schema(description = "目标币种池逗号分隔")
    private String targetSymbols;

    @Schema(description = "最大允许同时持仓数量 (默认 2)")
    private Integer maxActivePositions;

    @Schema(description = "单仓最低保证金 (USDT, 默认 10.00)")
    private BigDecimal minMarginAmount;

    @Schema(description = "当前操作币种")
    private String activeSymbol;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "保证金模式: ISOLATED, CROSS")
    private String marginMode;

    @Schema(description = "阶梯保盈步长 (默认 0.10 即 10%)")
    private BigDecimal ladderStepPct;

    @Schema(description = "回落容忍次数 (默认 2次)")
    private Integer retraceCountLimit;

    @Schema(description = "硬止损阈值 (默认 0.10 即 10%)")
    private BigDecimal hardStopLossPct;

    @Schema(description = "大模型提供商: DEEPSEEK, OPENAI, CLAUDE, GEMINI")
    private String llmProvider;

    @Schema(description = "喂给大模型的K线周期组合逗号分隔: 1m,5m,15m,1h,4h,1d")
    private String klineTimeframes;

    @Schema(description = "当前激活接入的实盘交易所: BINANCE, OKX, BYBIT")
    private String activeExchange;

    @Schema(description = "黑天鹅熔断状态: 0-正常, 1-熔断防守")
    private Integer circuitBreakerActive;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
