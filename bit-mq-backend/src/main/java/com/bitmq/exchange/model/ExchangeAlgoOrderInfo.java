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
@Schema(description = "交易所活动止损条件委托单信息")
public class ExchangeAlgoOrderInfo {

    @Schema(description = "交易所名称")
    private String exchangeType;

    @Schema(description = "标准化交易对代码 (如 BTCUSDT)")
    private String symbol;

    @Schema(description = "条件单/策略单ID")
    private String algoId;

    @Schema(description = "触发平仓方向: LONG, SHORT")
    private String positionSide;

    @Schema(description = "委托数量 (币本位)")
    private BigDecimal quantity;

    @Schema(description = "止损触发价格")
    private BigDecimal stopLossPrice;

    @Schema(description = "委托状态: live, effective 等")
    private String state;
}
