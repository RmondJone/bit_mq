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
@Schema(description = "交易所历史或挂单订单明细")
public class ExchangeOrderHistoryItem {

    @Schema(description = "交易所名称")
    private String exchangeType;

    @Schema(description = "标准化交易对代码 (如 BTCUSDT)")
    private String symbol;

    @Schema(description = "交易所订单ID")
    private String orderId;

    @Schema(description = "客户端订单ID")
    private String clientOrderId;

    @Schema(description = "买卖方向: BUY, SELL")
    private String side;

    @Schema(description = "持仓方向: LONG, SHORT, NET")
    private String positionSide;

    @Schema(description = "订单类型: MARKET, LIMIT")
    private String orderType;

    @Schema(description = "是否只减仓 (通常表示平仓)")
    private boolean reduceOnly;

    @Schema(description = "成交均价")
    private BigDecimal avgPrice;

    @Schema(description = "委托数量 (币本位)")
    private BigDecimal quantity;

    @Schema(description = "累计成交数量 (币本位)")
    private BigDecimal filledQuantity;

    @Schema(description = "手续费 (正数表示支出金额)")
    private BigDecimal fee;

    @Schema(description = "交易所订单级毛实现盈亏")
    private BigDecimal realizedPnl;

    @Schema(description = "订单状态: FILLED, LIVE, PARTIALLY_FILLED, CANCELED")
    private String status;

    @Schema(description = "最后更新/成交时间")
    private LocalDateTime updateTime;
}
