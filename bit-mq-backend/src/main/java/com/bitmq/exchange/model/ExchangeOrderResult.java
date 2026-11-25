package com.bitmq.exchange.model;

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
@Schema(description = "统一交易所订单成交结果")
public class ExchangeOrderResult {

    @Schema(description = "交易所订单ID")
    private String orderId;

    @Schema(description = "客户端订单ID")
    private String clientOrderId;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "成交均价")
    private BigDecimal avgPrice;

    @Schema(description = "成交数量")
    private BigDecimal executedQty;

    @Schema(description = "成交总金额 (USDT)")
    private BigDecimal cumQuote;

    @Schema(description = "手续费 (USDT)")
    private BigDecimal fee;

    @Schema(description = "平仓产生的已实现盈亏 (USDT)")
    private BigDecimal realizedPnl;

    @Schema(description = "累计结算资金费用 (USDT)")
    private BigDecimal fundingFee;

    @Schema(description = "净实现盈亏 (USDT)")
    private BigDecimal netRealizedPnl;

    @Schema(description = "订单状态: FILLED, PARTIALLY_FILLED, CANCELLED, REJECTED")
    private String status;

    @Schema(description = "是否成功")
    private boolean success;

    @Schema(description = "实际同步至交易所的止损触发价格")
    private BigDecimal stopLossPrice;

    @Schema(description = "交易所止损条件单ID")
    private String stopLossOrderId;

    @Schema(description = "止损单是否已成功同步至交易所")
    private boolean stopLossSynced;

    @Schema(description = "错误消息")
    private String errorMessage;
}
