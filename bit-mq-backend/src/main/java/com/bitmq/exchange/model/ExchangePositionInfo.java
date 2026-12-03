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
@Schema(description = "统一交易所持仓快照信息")
public class ExchangePositionInfo {

    @Schema(description = "交易所名称")
    private String exchangeType;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "持仓方向: LONG, SHORT, BOTH")
    private String side;

    @Schema(description = "开仓均价")
    private BigDecimal entryPrice;

    @Schema(description = "当前标记价格")
    private BigDecimal markPrice;

    @Schema(description = "持仓数量")
    private BigDecimal quantity;

    @Schema(description = "占用保证金 USDT")
    private BigDecimal marginAmount;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "保证金模式: ISOLATED, CROSS")
    private String marginMode;

    @Schema(description = "强平价格")
    private BigDecimal liquidationPrice;

    @Schema(description = "未实现盈亏 USDT")
    private BigDecimal unrealizedPnl;

    @Schema(description = "未实现盈亏率 (如 0.12 表示 12%)")
    private BigDecimal unrealizedPnlPct;

    @Schema(description = "交易所侧仓位开仓时间，用于区分是否为同一笔持仓")
    private LocalDateTime openTime;
}
