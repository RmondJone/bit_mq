package com.bitmq.market.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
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
@Schema(description = "多维市场行情快照")
public class MarketSnapshot {

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "最新成交价")
    private BigDecimal currentPrice;

    @Schema(description = "标记价格")
    private BigDecimal markPrice;

    @Schema(description = "买一价")
    private BigDecimal bid1Price;

    @Schema(description = "卖一价")
    private BigDecimal ask1Price;

    @Schema(description = "买卖点差百分比")
    private BigDecimal spreadPct;

    @Schema(description = "24h 涨跌幅百分比")
    private BigDecimal change24hPct;

    @Schema(description = "24h 成交量")
    private BigDecimal volume24h;

    @Schema(description = "资金费率")
    private BigDecimal fundingRate;

    @Schema(description = "EMA(20)")
    private BigDecimal ema20;

    @Schema(description = "EMA(50)")
    private BigDecimal ema50;

    @Schema(description = "EMA(200)")
    private BigDecimal ema200;

    @Schema(description = "RSI(14)")
    private BigDecimal rsi14;

    @Schema(description = "MACD DIF")
    private BigDecimal macdDif;

    @Schema(description = "MACD DEA (Signal)")
    private BigDecimal macdDea;

    @Schema(description = "MACD Histogram")
    private BigDecimal macdHist;

    @Schema(description = "ATR (真实波幅)")
    private BigDecimal atr;

    @Schema(description = "布林带上轨")
    private BigDecimal bollingerUpper;

    @Schema(description = "布林带中轨")
    private BigDecimal bollingerMiddle;

    @Schema(description = "布林带下轨")
    private BigDecimal bollingerLower;

    @Schema(description = "快照时间戳")
    private long timestamp;

    @JsonIgnore
    private List<TimeframeSnapshot> timeframeSnapshots;
}
