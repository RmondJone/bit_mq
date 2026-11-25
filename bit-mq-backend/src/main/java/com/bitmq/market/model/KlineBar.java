package com.bitmq.market.model;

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
@Schema(description = "K线柱数据实体")
public class KlineBar {

    @Schema(description = "开盘时间戳")
    private long openTime;

    @Schema(description = "开盘价")
    private BigDecimal open;

    @Schema(description = "最高价")
    private BigDecimal high;

    @Schema(description = "最低价")
    private BigDecimal low;

    @Schema(description = "收盘价")
    private BigDecimal close;

    @Schema(description = "成交量")
    private BigDecimal volume;

    @Schema(description = "收盘时间戳")
    private long closeTime;

    @Builder.Default
    @Schema(description = "是否已收盘: true-已确认收盘, false-当前周期进行中")
    private boolean closed = true;
}
