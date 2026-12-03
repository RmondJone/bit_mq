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
@TableName("t_trading_position")
@Schema(description = "实时活动持仓记录实体")
public class TradingPosition implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "交易所类型")
    private String exchangeType;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String side;

    @Schema(description = "开仓均价")
    private BigDecimal entryPrice;

    @Schema(description = "最新标记价格")
    private BigDecimal markPrice;

    @Schema(description = "持仓数量")
    private BigDecimal quantity;

    @Schema(description = "占用保证金 USDT")
    private BigDecimal marginAmount;

    @Schema(description = "开仓手续费 USDT")
    private BigDecimal openFee;

    @Schema(description = "累计资金费用 USDT (正数表示支出扣款，负数表示收入补贴)")
    private BigDecimal accumulatedFundingFee;

    @Schema(description = "最近一次资金费结算时间")
    private LocalDateTime lastFundingTime;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "强平预估价格")
    private BigDecimal liquidationPrice;

    @Schema(description = "交易所同步止损触发价格")
    private BigDecimal stopLossPrice;

    @Schema(description = "交易所止损条件单ID")
    private String stopLossOrderId;

    @Schema(description = "是否已同步止损至交易所: 0-未同步, 1-已同步")
    private Integer exchangeSlSynced;

    @Schema(description = "未实现盈亏 USDT")
    private BigDecimal unrealizedPnl;

    @Schema(description = "未实现收益率 (如 0.1500 代表 15.0%)")
    private BigDecimal unrealizedPnlPct;

    @Schema(description = "净未实现盈亏 USDT (扣除双边手续费与资金费)")
    private BigDecimal netUnrealizedPnl;

    @Schema(description = "净未实现收益率 (扣费净值，用于严格止盈止损)")
    private BigDecimal netUnrealizedPnlPct;

    @Schema(description = "历史最高未实现收益率")
    private BigDecimal peakPnlPct;

    @Schema(description = "当前已锁定的阶梯档位 (如 0.10, 0.20, 0.30)")
    private BigDecimal highestLadderTier;

    @Schema(description = "双轨止盈线连续跌破确认次数 (满5次触发平仓，回到线上清零)")
    private Integer retraceCount;

    @Schema(description = "状态: OPEN, CLOSING, CLOSED")
    private String status;

    @Schema(description = "开仓时间")
    private LocalDateTime openTime;

    @Schema(description = "平仓时间")
    private LocalDateTime closeTime;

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

    @Schema(description = "开仓时发送给LLM的完整提示词")
    private String llmPrompt;

    @Schema(description = "开仓时LLM分析的原始返回内容")
    private String llmRawResponse;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
