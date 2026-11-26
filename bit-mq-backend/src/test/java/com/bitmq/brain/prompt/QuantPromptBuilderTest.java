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
    }
}
