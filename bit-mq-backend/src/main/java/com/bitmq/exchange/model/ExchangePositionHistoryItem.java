package com.bitmq.exchange.model;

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
@Schema(description = "交易所历史已平仓仓位结算明细")
public class ExchangePositionHistoryItem {

    @Schema(description = "交易所名称")
    private String exchangeType;

    @Schema(description = "标准化交易对代码 (如 BTCUSDT)")
    private String symbol;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String side;

    @Schema(description = "开仓均价")
    private BigDecimal openAvgPrice;

    @Schema(description = "平仓均价")
    private BigDecimal closeAvgPrice;

    @Schema(description = "总平仓数量 (币本位)")
    private BigDecimal closeQuantity;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "双边总手续费 (正数表示支出金额)")
    private BigDecimal totalFee;

    @Schema(description = "资金费用 (正数表示支出，负数表示收益)")
    private BigDecimal fundingFee;

    @Schema(description = "纯价差毛盈亏")
    private BigDecimal grossPnl;

    @Schema(description = "毛盈亏比例")
    private BigDecimal pnlRatio;

    @Schema(description = "扣除手续费与资金费后的净实现盈亏")
    private BigDecimal netRealizedPnl;

    @Schema(description = "开仓时间")
    private LocalDateTime openTime;

    @Schema(description = "平仓结算时间")
    private LocalDateTime closeTime;
}
