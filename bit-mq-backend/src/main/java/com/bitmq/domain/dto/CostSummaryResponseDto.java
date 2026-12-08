package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "交易成本与换手汇总响应 DTO")
public class CostSummaryResponseDto implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "统计的已平仓订单数")
    private Long totalClosedTrades;

    @Schema(description = "统计窗口天数，0 表示全部历史")
    private Integer windowDays;

    @Schema(description = "平仓成交额合计 USDT")
    private BigDecimal totalNotional;

    @Schema(description = "总毛盈亏 USDT")
    private BigDecimal totalGrossPnl;

    @Schema(description = "总手续费 USDT (开+平双边)")
    private BigDecimal totalFee;

    @Schema(description = "总资金费 USDT")
    private BigDecimal totalFundingFee;

    @Schema(description = "总净盈亏 USDT")
    private BigDecimal totalNetPnl;

    @Schema(description = "手续费 / |毛盈亏| (%)")
    private Double feeToGrossPct;

    @Schema(description = "手续费 / 平仓成交额 (%)，反映真实交易费率")
    private Double feeToNotionalPct;

    @Schema(description = "资金费 / |毛盈亏| (%)")
    private Double fundingToGrossPct;

    @Schema(description = "净盈亏 / |毛盈亏| (%)")
    private Double netToGrossPct;

    @Schema(description = "平均每笔手续费 USDT")
    private BigDecimal avgFeePerTrade;

    @Schema(description = "平均每笔资金费 USDT")
    private BigDecimal avgFundingPerTrade;

    @Schema(description = "平均每笔净盈亏 USDT")
    private BigDecimal avgNetPnlPerTrade;

    @Schema(description = "胜率 (%)")
    private Double winRatePct;

    @Schema(description = "盈亏因子 (总盈利 / 总亏损)")
    private Double profitFactor;
}
