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
        Assertions.assertTrue(systemPrompt.contains("①~④ 同时满足"));
        Assertions.assertTrue(systemPrompt.contains("上根已收盘"));
        Assertions.assertTrue(systemPrompt.contains("正柱/负柱"));
        Assertions.assertTrue(systemPrompt.contains("0.5%"));
        Assertions.assertTrue(systemPrompt.contains("confidence >= 80"));
        Assertions.assertTrue(systemPrompt.contains("confidence < 80"));
        Assertions.assertTrue(systemPrompt.contains("空间与触发预计算"));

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

    @Test
    public void testBreakoutUnclosedSpikeDoesNotBecomeStrongResistance() {
        QuantPromptBuilder builder = new QuantPromptBuilder();
        String systemPrompt = builder.buildMultiTimeframeSystemPrompt(List.of(KlineTimeframe.M15, KlineTimeframe.H1, KlineTimeframe.H4));
        Assertions.assertTrue(systemPrompt.contains("严禁把盘中上冲/下探误述为已站上/已破位"));

        // 构造真实突破场景：前几根已收盘最高 61040，当前进行中未收盘K线放量拉升打出 61879.7 高点，现价 61609.8
        List<KlineBar> h4Bars = List.of(
                KlineBar.builder().openTime(1732579200000L).open(new BigDecimal("60400")).high(new BigDecimal("61040"))
                        .low(new BigDecimal("60300")).close(new BigDecimal("60750")).volume(new BigDecimal("300000000")).closed(true).build(),
                KlineBar.builder().openTime(1732593600000L).open(new BigDecimal("60750")).high(new BigDecimal("60990"))
                        .low(new BigDecimal("60360")).close(new BigDecimal("60550")).volume(new BigDecimal("320000000")).closed(true).build(),
                KlineBar.builder().openTime(1732608000000L).open(new BigDecimal("60550")).high(new BigDecimal("61879.7"))
                        .low(new BigDecimal("60442.9")).close(new BigDecimal("61609.8")).volume(new BigDecimal("810000000")).closed(false).build()
        );

        TimeframeSnapshot h4 = TimeframeSnapshot.builder()
                .timeframe("4h")
                .roleDescription("中期趋势方向与支撑阻力")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("60410"))
                .ema50(new BigDecimal("61357"))
                .ema200(new BigDecimal("69378"))
                .priceVsEma20Pct(new BigDecimal("0.0199"))
                .rsi14(new BigDecimal("59.3"))
                .macdDif(new BigDecimal("29"))
                .macdDea(new BigDecimal("-205"))
                .macdHist(new BigDecimal("469"))
                .atr(new BigDecimal("1141"))
                .atrPct(new BigDecimal("0.0185"))
                .bollingerUpper(new BigDecimal("61782.96"))
                .bollingerMiddle(new BigDecimal("60109"))
                .bollingerLower(new BigDecimal("58435"))
                .volumeRatio(new BigDecimal("0.34"))
                .recentHigh(new BigDecimal("61879.7"))
                .recentLow(new BigDecimal("60300"))
                .recentBars(h4Bars)
                .build();

        TimeframeSnapshot h1 = TimeframeSnapshot.builder()
                .timeframe("1h")
                .roleDescription("主波段结构与强弱")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("60670"))
                .ema50(new BigDecimal("60395"))
                .ema200(new BigDecimal("61233"))
                .priceVsEma20Pct(new BigDecimal("0.0155"))
                .rsi14(new BigDecimal("69.9"))
                .macdDif(new BigDecimal("196"))
                .macdDea(new BigDecimal("173"))
                .macdHist(new BigDecimal("45"))
                .atr(new BigDecimal("445"))
                .atrPct(new BigDecimal("0.0072"))
                .bollingerUpper(new BigDecimal("61206"))
                .bollingerMiddle(new BigDecimal("60707"))
                .bollingerLower(new BigDecimal("60208"))
                .volumeRatio(new BigDecimal("0.58"))
                .recentHigh(new BigDecimal("61879.7"))
                .recentLow(new BigDecimal("60300"))
                .recentBars(h4Bars)
                .build();

        List<KlineBar> m15Bars = List.of(
                KlineBar.builder().openTime(1732608000000L).open(new BigDecimal("60708.8")).high(new BigDecimal("61463.3"))
                        .low(new BigDecimal("60708.8")).close(new BigDecimal("61236.8")).volume(new BigDecimal("293692445")).closed(true).build(),
                KlineBar.builder().openTime(1732608900000L).open(new BigDecimal("61236.8")).high(new BigDecimal("61879.7"))
                        .low(new BigDecimal("61150")).close(new BigDecimal("61504.2")).volume(new BigDecimal("258827374")).closed(true).build(),
                KlineBar.builder().openTime(1732609800000L).open(new BigDecimal("61504.1")).high(new BigDecimal("61710"))
                        .low(new BigDecimal("61483.3")).close(new BigDecimal("61609.2")).volume(new BigDecimal("44872273")).closed(false).build()
        );

        TimeframeSnapshot m15 = TimeframeSnapshot.builder()
                .timeframe("15m")
                .roleDescription("中短期波段结构")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("60855"))
                .ema50(new BigDecimal("60715"))
                .ema200(new BigDecimal("60344"))
                .priceVsEma20Pct(new BigDecimal("0.0124"))
                .rsi14(new BigDecimal("77.9"))
                .macdDif(new BigDecimal("171"))
                .macdDea(new BigDecimal("63"))
                .macdHist(new BigDecimal("215"))
                .atr(new BigDecimal("238"))
                .atrPct(new BigDecimal("0.0039"))
                .bollingerUpper(new BigDecimal("61383"))
                .bollingerMiddle(new BigDecimal("60732"))
                .bollingerLower(new BigDecimal("60080"))
                .volumeRatio(new BigDecimal("6.72"))
                .recentHigh(new BigDecimal("61879.7"))
                .recentLow(new BigDecimal("60708.8"))
                .recentBars(m15Bars)
                .build();

        MultiTimeframeMarketContext ctx = MultiTimeframeMarketContext.builder()
                .symbol("BTCUSDT")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("BTCUSDT")
                        .currentPrice(new BigDecimal("61609.8"))
                        .markPrice(new BigDecimal("61606.3"))
                        .spreadPct(new BigDecimal("0.000002"))
                        .change24hPct(new BigDecimal("0.0119"))
                        .volume24h(new BigDecimal("4580000000"))
                        .fundingRate(new BigDecimal("0.000064"))
                        .build())
                .timeframeSnapshots(List.of(h4, h1, m15))
                .build();

        String userPrompt = builder.buildMultiTimeframeUserPrompt(ctx, "BTCUSDT");
        // 未收盘尖刺 61879.7 与 4h布林上 61782.96 只能是 [短] 参考，绝不能标为 [强] 阻力堵死突破
        Assertions.assertTrue(userPrompt.contains("- 上方阻力: [短]61782.96~61879.7"),
                "上方阻力不应被未收盘新高或布林上轨标记为[强]: " + userPrompt);
        Assertions.assertTrue(userPrompt.contains("盘中实时量比(对比前2根已收盘)="),
                "大周期进行中显著放量时应提示盘中实时量比");
    }

    @Test
    public void testClosedVsLiveEmaAndPrecomputedTriggerSpace() {
        QuantPromptBuilder builder = new QuantPromptBuilder();

        List<KlineBar> h4Bars = List.of(
                KlineBar.builder().openTime(1732752000000L).open(new BigDecimal("1650")).high(new BigDecimal("1672.23"))
                        .low(new BigDecimal("1640")).close(new BigDecimal("1647.48")).volume(new BigDecimal("400000000")).closed(true).build(),
                KlineBar.builder().openTime(1732766400000L).open(new BigDecimal("1647.48")).high(new BigDecimal("1649.24"))
                        .low(new BigDecimal("1636.87")).close(new BigDecimal("1646.71")).volume(new BigDecimal("180000000")).closed(true).build(),
                KlineBar.builder().openTime(1732780800000L).open(new BigDecimal("1646.71")).high(new BigDecimal("1647.35"))
                        .low(new BigDecimal("1637.06")).close(new BigDecimal("1645.77")).volume(new BigDecimal("116000000")).closed(false).build()
        );

        TimeframeSnapshot h4 = TimeframeSnapshot.builder()
                .timeframe("4h")
                .roleDescription("中期趋势方向与支撑阻力")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("1670.5242"))
                .ema50(new BigDecimal("1700.8151"))
                .ema200(new BigDecimal("1955.2342"))
                .priceVsEma20Pct(new BigDecimal("-0.0148"))
                .rsi14(new BigDecimal("39.33"))
                .macdDif(new BigDecimal("-13.5433"))
                .macdDea(new BigDecimal("-9.578"))
                .macdHist(new BigDecimal("-7.9307"))
                .atr(new BigDecimal("29.9102"))
                .atrPct(new BigDecimal("0.0182"))
                .bollingerUpper(new BigDecimal("1735.9546"))
                .bollingerMiddle(new BigDecimal("1680.4735"))
                .bollingerLower(new BigDecimal("1624.9924"))
                .volumeRatio(new BigDecimal("0.21"))
                .recentHigh(new BigDecimal("1672.23"))
                .recentLow(new BigDecimal("1636.87"))
                .recentBars(h4Bars)
                .build();

        List<KlineBar> m15Bars = List.of(
                KlineBar.builder().openTime(1732784400000L).open(new BigDecimal("1641.63")).high(new BigDecimal("1642.73"))
                        .low(new BigDecimal("1637.06")).close(new BigDecimal("1641.62")).volume(new BigDecimal("44833807")).closed(true).build(),
                KlineBar.builder().openTime(1732785300000L).open(new BigDecimal("1640.20")).high(new BigDecimal("1642.73"))
                        .low(new BigDecimal("1639.96")).close(new BigDecimal("1641.62")).volume(new BigDecimal("7755406")).closed(true).build(),
                KlineBar.builder().openTime(1732786200000L).open(new BigDecimal("1641.62")).high(new BigDecimal("1647.35"))
                        .low(new BigDecimal("1641.62")).close(new BigDecimal("1645.77")).volume(new BigDecimal("15947985")).closed(false).build()
        );

        TimeframeSnapshot m15 = TimeframeSnapshot.builder()
                .timeframe("15m")
                .roleDescription("中短期波段结构")
                .realKline(true)
                .totalBars(300)
                .ema20(new BigDecimal("1643.2438"))
                .ema50(new BigDecimal("1645.7307"))
                .ema200(new BigDecimal("1666.9717"))
                .priceVsEma20Pct(new BigDecimal("0.0015"))
                .rsi14(new BigDecimal("54.38"))
                .macdDif(new BigDecimal("-1.0193"))
                .macdDea(new BigDecimal("-1.1033"))
                .macdHist(new BigDecimal("0.168"))
                .atr(new BigDecimal("3.6799"))
                .atrPct(new BigDecimal("0.0022"))
                .bollingerUpper(new BigDecimal("1648.8059"))
                .bollingerMiddle(new BigDecimal("1643.218"))
                .bollingerLower(new BigDecimal("1637.6301"))
                .volumeRatio(new BigDecimal("0.61"))
                .recentHigh(new BigDecimal("1649.24"))
                .recentLow(new BigDecimal("1636.87"))
                .recentBars(m15Bars)
                .build();

        MultiTimeframeMarketContext ctx = MultiTimeframeMarketContext.builder()
                .symbol("ETHUSDT")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("ETHUSDT")
                        .currentPrice(new BigDecimal("1645.77"))
                        .markPrice(new BigDecimal("1645.75"))
                        .spreadPct(new BigDecimal("0.000006"))
                        .change24hPct(new BigDecimal("-0.0139"))
                        .volume24h(new BigDecimal("2387952933.41"))
                        .fundingRate(new BigDecimal("0.000067"))
                        .build())
                .timeframeSnapshots(List.of(h4, m15))
                .build();

        // 注释：用 0.8% 空间门槛复现右侧触发价，默认 0.5% 门槛下该方向已达标不输出触发线
        String userPrompt = builder.buildMultiTimeframeUserPrompt(ctx, "ETHUSDT", 0.008);
        Assertions.assertTrue(userPrompt.contains("上根已收盘=1641.62(+0.09%阳线,在EMA20/50之下)"),
                "上根已收盘应直接标明阴阳涨跌与均线位置: " + userPrompt);
        Assertions.assertTrue(userPrompt.contains("上根收盘偏离-0.10%, 盘中偏离+0.15%"),
                "15m 应同时展示上根收盘负偏离与盘中正偏离，防止误判站上EMA20: " + userPrompt);
        Assertions.assertTrue(userPrompt.contains("长下影承接(十字)"),
                "极小实体十字星应标为十字而非夸张倍数: " + userPrompt);
        Assertions.assertTrue(userPrompt.contains("空间与触发预计算"),
                "应包含预计算空间块: " + userPrompt);
        Assertions.assertTrue(userPrompt.contains("做空须反抽>=1650.08"),
                "应精确算出满足0.80%空间的做空反抽触发价 1650.08: " + userPrompt);
    }
}
