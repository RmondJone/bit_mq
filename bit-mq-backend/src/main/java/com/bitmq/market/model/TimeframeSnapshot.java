package com.bitmq.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "单周期 K 线结构化指标与紧凑序列快照")
public class TimeframeSnapshot {

    @Schema(description = "K线周期标识: 1m, 5m, 15m, 1h, 4h, 1d")
    private String timeframe;

    @Schema(description = "该周期在多周期决策中的定位说明")
    private String roleDescription;

    @Schema(description = "是否为真实交易所历史K线数据")
    private boolean realKline;

    @Schema(description = "用于指标计算的总K线根数")
    private int totalBars;

    @Schema(description = "EMA(20)")
    private BigDecimal ema20;

    @Schema(description = "EMA(50)")
    private BigDecimal ema50;

    @Schema(description = "EMA(200)")
    private BigDecimal ema200;

    @Schema(description = "最新价相对 EMA(20) 的偏离百分比 (如 0.0150 表示 +1.5%)")
    private BigDecimal priceVsEma20Pct;

    @Schema(description = "RSI(14)")
    private BigDecimal rsi14;

    @Schema(description = "MACD DIF")
    private BigDecimal macdDif;

    @Schema(description = "MACD DEA")
    private BigDecimal macdDea;

    @Schema(description = "MACD Histogram")
    private BigDecimal macdHist;

    @Schema(description = "ATR(14) 真实波幅")
    private BigDecimal atr;

    @Schema(description = "ATR 占当前价格百分比 (如 0.0080 表示 0.8%)")
    private BigDecimal atrPct;

    @Schema(description = "布林带上轨")
    private BigDecimal bollingerUpper;

    @Schema(description = "布林带中轨")
    private BigDecimal bollingerMiddle;

    @Schema(description = "布林带下轨")
    private BigDecimal bollingerLower;

    @Schema(description = "最新K线成交量与近20周期均量的比值")
    private BigDecimal volumeRatio;

    @Schema(description = "近期窗口最高价 (局部阻力参考)")
    private BigDecimal recentHigh;

    @Schema(description = "近期窗口最低价 (局部支撑参考)")
    private BigDecimal recentLow;

    @Schema(description = "截取喂给大模型的近期紧凑K线序列 (按时间升序)")
    private List<KlineBar> recentBars;
}
