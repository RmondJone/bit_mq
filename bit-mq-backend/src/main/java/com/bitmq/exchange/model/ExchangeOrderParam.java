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
@Schema(description = "统一交易所下单参数")
public class ExchangeOrderParam {

    @Schema(description = "交易对代码，如 BTCUSDT")
    private String symbol;

    @Schema(description = "买卖方向: BUY, SELL")
    private String side;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String positionSide;

    @Schema(description = "操作动作: OPEN, CLOSE")
    private String action;

    @Schema(description = "订单类型: MARKET, LIMIT, STOP_MARKET")
    private String orderType;

    @Schema(description = "下单数量 (币数)")
    private BigDecimal quantity;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "保证金模式: ISOLATED, CROSS")
    private String marginMode;

    @Schema(description = "委托价格 (限价单必填)")
    private BigDecimal price;

    @Schema(description = "触发价格 (止损单使用)")
    private BigDecimal triggerPrice;

    @Schema(description = "开仓同步止损触发价格")
    private BigDecimal stopLossPrice;

    @Schema(description = "开仓硬止损比例 (如 0.10 代表 10%)")
    private BigDecimal stopLossPct;

    @Schema(description = "自定义客户端订单ID")
    private String clientOrderId;

    @Schema(description = "平仓/下单触发原因")
    private String triggerReason;
}
