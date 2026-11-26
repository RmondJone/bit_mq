package com.bitmq.brain.prompt;

import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

public class QuantPromptBuilderTest {

    @Test
    public void testBuildTopDownMultiTimeframePrompt() {
        QuantPromptBuilder builder = new QuantPromptBuilder();
        List<KlineTimeframe> tfs = List.of(KlineTimeframe.M15, KlineTimeframe.H1, KlineTimeframe.H4);

        String systemPrompt = builder.buildMultiTimeframeSystemPrompt(tfs);
        Assertions.assertTrue(systemPrompt.contains("15m / 1h / 4h"));
        Assertions.assertTrue(systemPrompt.contains("进行中未收盘"));
        Assertions.assertTrue(systemPrompt.contains("量价背离"));
        Assertions.assertTrue(systemPrompt.contains("顺势回踩企稳"));
        Assertions.assertTrue(systemPrompt.contains("均值回抽"));
        Assertions.assertTrue(systemPrompt.contains("3.23%"));
        Assertions.assertTrue(systemPrompt.contains("0.8%"));
        Assertions.assertTrue(systemPrompt.contains("无需等待巨量放量"));
        Assertions.assertTrue(systemPrompt.contains("长期僵化观望"));

        TimeframeSnapshot h4 = TimeframeSnapshot.builder()
                .timeframe("4h")
                .roleDescription("中期趋势方向与支撑阻力")
                .realKline(true)
                .totalBars(240)
                .ema20(new BigDecimal("94000"))
                .ema50(new BigDecimal("92500"))
                .ema200(new BigDecimal("88000"))
                .priceVsEma20Pct(new BigDecimal("0.012"))
                .rsi14(new BigDecimal("58.5"))
                .macdDif(new BigDecimal("420"))
                .macdDea(new BigDecimal("350"))
                .macdHist(new BigDecimal("140"))
                .atr(new BigDecimal("850"))
                .atrPct(new BigDecimal("0.0089"))
                .bollingerUpper(new BigDecimal("96500"))
                .bollingerMiddle(new BigDecimal("94000"))
                .bollingerLower(new BigDecimal("91500"))
                .volumeRatio(new BigDecimal("1.45"))
                .recentHigh(new BigDecimal("95800"))
                .recentLow(new BigDecimal("92100"))
                .recentBars(List.of(
                        KlineBar.builder()
                                .openTime(1732521600000L)
                                .open(new BigDecimal("94500"))
                                .high(new BigDecimal("95300"))
                                .low(new BigDecimal("94300"))
                                .close(new BigDecimal("95150"))
                                .volume(new BigDecimal("12500000"))
                                .closed(false)
                                .build()
                ))
                .build();

        MultiTimeframeMarketContext ctx = MultiTimeframeMarketContext.builder()
                .symbol("BTCUSDT")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("BTCUSDT")
                        .currentPrice(new BigDecimal("95150"))
                        .markPrice(new BigDecimal("95140"))
                        .spreadPct(new BigDecimal("0.0002"))
                        .change24hPct(new BigDecimal("0.035"))
                        .volume24h(new BigDecimal("800000"))
                        .fundingRate(new BigDecimal("0.0001"))
                        .build())
                .timeframeSnapshots(List.of(h4))
                .build();

        String userPrompt = builder.buildMultiTimeframeUserPrompt(ctx, "BTCUSDT");
        Assertions.assertTrue(userPrompt.contains("4h 周期"));
        Assertions.assertTrue(userPrompt.contains("交易所真实K线"));
        Assertions.assertTrue(userPrompt.contains("进行中未收盘"));
        Assertions.assertTrue(userPrompt.contains("95150"));
        Assertions.assertTrue(userPrompt.contains("24h 成交额: 800000 USDT"));
        Assertions.assertTrue(userPrompt.contains("正=多付空, 负=空付多"));
        Assertions.assertTrue(userPrompt.contains("上根已收盘量比=1.45x"));
        Assertions.assertTrue(userPrompt.contains("展示区间=[92100 ~ 95800]"));
        Assertions.assertTrue(userPrompt.contains("成交额USDT"));
        Assertions.assertTrue(userPrompt.contains("跨周期关键价位距现价参考"));
        Assertions.assertTrue(userPrompt.contains("上方阻力"));
        Assertions.assertTrue(userPrompt.contains("下方支撑"));
    }

    @Test
    public void testStructureSummaryAndCrossTimeframeKeyLevels() {
        QuantPromptBuilder builder = new QuantPromptBuilder();

        // 构造 4h K 线序列：第 3 根带显著长上影线，且近 3 根高点下移、局部放量
        List<KlineBar> h4Bars = List.of(
                KlineBar.builder().openTime(1732579200000L).open(new BigDecimal("60000")).high(new BigDecimal("60500"))
                        .low(new BigDecimal("59900")).close(new BigDecimal("60400")).volume(new BigDecimal("100000000")).closed(true).build(),
                KlineBar.builder().openTime(1732593600000L).open(new BigDecimal("60400")).high(new BigDecimal("61620"))
                        .low(new BigDecimal("60340")).close(new BigDecimal("60750")).volume(new BigDecimal("100000000")).closed(true).build(),
                KlineBar.builder().openTime(1732608000000L).open(new BigDecimal("60750")).high(new BigDecimal("61120"))
                        .low(new BigDecimal("60600")).close(new BigDecimal("60700")).volume(new BigDecimal("100000000")).closed(true).build(),
                KlineBar.builder().openTime(1732622400000L).open(new BigDecimal("60700")).high(new BigDecimal("60800"))
                        .low(new BigDecimal("60343")).close(new BigDecimal("60520")).volume(new BigDecimal("204000000")).closed(true).build(),
                KlineBar.builder().openTime(1732636800000L).open(new BigDecimal("60520")).high(new BigDecimal("60580"))
                        .low(new BigDecimal("60400")).close(new BigDecimal("60505.7")).volume(new BigDecimal("35000000")).closed(false).build()
        );

        TimeframeSnapshot h4 = TimeframeSnapshot.builder()
                .timeframe("4h")
                .roleDescription("中期趋势方向与支撑阻力")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("60116.11"))
                .ema50(new BigDecimal("61472.02"))
                .ema200(new BigDecimal("69793.78"))
                .priceVsEma20Pct(new BigDecimal("0.0065"))
                .rsi14(new BigDecimal("51.35"))
                .macdDif(new BigDecimal("-302.74"))
                .macdDea(new BigDecimal("-452.08"))
                .macdHist(new BigDecimal("298.68"))
                .atr(new BigDecimal("1263.04"))
                .atrPct(new BigDecimal("0.0209"))
                .bollingerUpper(new BigDecimal("62475.57"))
                .bollingerMiddle(new BigDecimal("60312.27"))
                .bollingerLower(new BigDecimal("58148.96"))
                .volumeRatio(new BigDecimal("0.84"))
                .recentHigh(new BigDecimal("61620"))
                .recentLow(new BigDecimal("59900"))
                .recentBars(h4Bars)
                .build();

        TimeframeSnapshot h1 = TimeframeSnapshot.builder()
                .timeframe("1h")
                .roleDescription("主波段结构与强弱")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("60167.73"))
                .ema50(new BigDecimal("60015.43"))
                .ema200(new BigDecimal("61413.80"))
                .priceVsEma20Pct(new BigDecimal("0.0056"))
                .rsi14(new BigDecimal("57.75"))
                .macdDif(new BigDecimal("344.61"))
                .macdDea(new BigDecimal("262.59"))
                .macdHist(new BigDecimal("164.04"))
                .atr(new BigDecimal("561.29"))
                .atrPct(new BigDecimal("0.0093"))
                .bollingerUpper(new BigDecimal("61766.01"))
                .bollingerMiddle(new BigDecimal("59878.55"))
                .bollingerLower(new BigDecimal("57991.08"))
                .volumeRatio(new BigDecimal("0.65"))
                .recentHigh(new BigDecimal("61620"))
                .recentLow(new BigDecimal("60341.9"))
                .recentBars(h4Bars)
                .build();

        MultiTimeframeMarketContext ctx = MultiTimeframeMarketContext.builder()
                .symbol("BTCUSDT")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("BTCUSDT")
                        .currentPrice(new BigDecimal("60505.7"))
                        .markPrice(new BigDecimal("60508.2"))
                        .spreadPct(new BigDecimal("0.000002"))
                        .change24hPct(new BigDecimal("0.023"))
                        .volume24h(new BigDecimal("1000000000"))
                        .fundingRate(new BigDecimal("0.000059"))
                        .build())
                .timeframeSnapshots(List.of(h4, h1))
                .build();

        String userPrompt = builder.buildMultiTimeframeUserPrompt(ctx, "BTCUSDT");
        Assertions.assertTrue(userPrompt.contains("局部量比(对比前3根)=2.04x"));
        Assertions.assertTrue(userPrompt.contains("近3收高点下移(61620->61120->60800)"));
        Assertions.assertTrue(userPrompt.contains("长上影受阻"));
        Assertions.assertTrue(userPrompt.contains("1h EMA200"));
        Assertions.assertTrue(userPrompt.contains("4h EMA50"));
        Assertions.assertTrue(userPrompt.contains("4h EMA20"));
        Assertions.assertTrue(userPrompt.contains("1h EMA20"));
    }
}
