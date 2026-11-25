package com.bitmq.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "多周期综合行情上下文")
public class MultiTimeframeMarketContext {

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "基础实时盘口与ticker快照")
    private MarketSnapshot baseSnapshot;

    @Schema(description = "自上而下排列的多周期K线与指标切片 (从大周期到小周期)")
    @Builder.Default
    private List<TimeframeSnapshot> timeframeSnapshots = Collections.emptyList();
}
