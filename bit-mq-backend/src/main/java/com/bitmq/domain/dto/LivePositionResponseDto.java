package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "实时活动持仓回传数据 DTO")
public class LivePositionResponseDto {

    @Schema(description = "持仓ID")
    private Long id;

    @Schema(description = "交易所名称")
    private String exchangeType;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "多空方向: LONG, SHORT")
    private String side;

    @Schema(description = "开仓均价")
    private BigDecimal entryPrice;

    @Schema(description = "当前标记价格")
    private BigDecimal markPrice;

    @Schema(description = "持仓数量")
    private BigDecimal quantity;

    @Schema(description = "占用保证金 USDT")
    private BigDecimal marginAmount;

    @Schema(description = "开仓手续费 USDT")
    private BigDecimal openFee;

    @Schema(description = "预估平仓手续费 USDT")
    private BigDecimal estimatedCloseFee;

    @Schema(description = "累计资金费用 USDT")
    private BigDecimal accumulatedFundingFee;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "保证金模式: ISOLATED, CROSS")
    private String marginMode;

    @Schema(description = "强平预估价格")
    private BigDecimal liquidationPrice;

    @Schema(description = "交易所同步止损触发价格")
    private BigDecimal stopLossPrice;

    @Schema(description = "交易所止损条件单ID")
    private String stopLossOrderId;

    @Schema(description = "是否已同步止损至交易所")
    private Boolean exchangeSlSynced;

    @Schema(description = "未实现盈亏 USDT")
    private BigDecimal unrealizedPnl;

    @Schema(description = "未实现收益率 (如 0.1520 代表 15.2%)")
    private BigDecimal unrealizedPnlPct;

    @Schema(description = "净未实现盈亏 USDT (扣除双边手续费与资金费)")
    private BigDecimal netUnrealizedPnl;

    @Schema(description = "净未实现收益率 (扣费净值，用于严格止盈止损)")
    private BigDecimal netUnrealizedPnlPct;

    @Schema(description = "历史最高未实现收益率")
    private BigDecimal peakPnlPct;

    @Schema(description = "当前锁定的保盈阶梯档位 (如 0.05, 0.10, 0.15, 0.20)")
    private BigDecimal highestLadderTier;

    @Schema(description = "连续跌破保护线回落计数 (移动保本满2次/阶梯锁盈满5次触发平仓，急跌直接强平)")
    private Integer retraceCount;

    @Schema(description = "持仓状态: OPEN, CLOSING, CLOSED")
    private String status;

    @Schema(description = "开仓时间")
    private LocalDateTime openTime;

    @Schema(description = "开仓决策原因与LLM分析依据")
    private String openReason;

    @Schema(description = "决策大模型标识")
    private String llmProvider;

    @Schema(description = "开单决策置信度 (0-100)")
    private Integer confidence;

    @Schema(description = "决策时市场体制分类")
    private String marketRegime;

    @Schema(description = "决策时大模型风险提示")
    private String riskWarning;
}
