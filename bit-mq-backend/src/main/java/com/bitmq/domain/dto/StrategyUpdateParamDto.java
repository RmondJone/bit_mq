package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "策略运行参数更新入参 DTO")
public class StrategyUpdateParamDto {

    @Schema(description = "监控目标币种池逗号分隔，例如 BTCUSDT,ETHUSDT,SOLUSDT")
    private String targetSymbols;

    @Schema(description = "杠杆倍数 (1-20)", example = "5")
    @Min(value = 1, message = "杠杆最小为 1")
    @Max(value = 20, message = "杠杆最大为 20")
    private Integer leverage;

    @Schema(description = "最大允许同时持仓数量 (1-10)", example = "2")
    @Min(value = 1, message = "最大持仓数最小为 1")
    @Max(value = 10, message = "最大持仓数最大为 10")
    private Integer maxActivePositions;

    @Schema(description = "单仓最低保证金 (USDT, 最低 5.00)", example = "10.00")
    @DecimalMin(value = "5.00", message = "单仓最低保证金不能低于 5 USDT")
    private BigDecimal minMarginAmount;

    @Schema(description = "硬止损阈值 (保证金净亏损比例, 如 0.0500 表示 5%, 范围 0.01~0.50)", example = "0.0500")
    @DecimalMin(value = "0.0100", message = "硬止损比例最低为 1% (0.01)")
    @DecimalMax(value = "0.5000", message = "硬止损比例最高为 50% (0.50)")
    private BigDecimal hardStopLossPct;

    @Schema(description = "大模型提供商: DEEPSEEK, OPENAI, CLAUDE, GEMINI", example = "DEEPSEEK")
    private String llmProvider;

    @Schema(description = "喂给大模型的K线周期组合逗号分隔 (可选: 1m,5m,15m,1h,4h,1d，建议2~3个)", example = "15m,1h,4h")
    private String klineTimeframes;

    @Schema(description = "当前激活接入的实盘交易所: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String activeExchange;
}
