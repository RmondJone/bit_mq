package com.bitmq.strategy;

import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.scanner.CandidateCoinScanner;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

public class CandidateCoinScannerTest {

    private MarketDataService marketDataService;
    private CandidateCoinScanner scanner;

    @BeforeEach
    public void setup() {
        marketDataService = Mockito.mock(MarketDataService.class);
        scanner = new CandidateCoinScanner(marketDataService);
    }

    @Test
    @DisplayName("测试当存在极具空头顺势机会的标的时，选币器能平等选中该空头标的")
    public void testSelectBestCandidateBearishMomentum() {
        // 币种 A: 震荡纠缠，缺乏方向
        MarketSnapshot choppyCoin = MarketSnapshot.builder()
                .symbol("CHOPPY_COIN")
                .currentPrice(new BigDecimal("100.00"))
                .ema20(new BigDecimal("100.00"))
                .ema50(new BigDecimal("100.00"))
                .ema200(new BigDecimal("100.00"))
                .rsi14(new BigDecimal("50.00"))
                .macdDif(BigDecimal.ZERO)
                .macdDea(BigDecimal.ZERO)
                .macdHist(BigDecimal.ZERO)
                .change24hPct(BigDecimal.ZERO)
                .build();

        // 币种 B: 强力单边下破破位，绝佳空头标的
        MarketSnapshot dumpingCoin = MarketSnapshot.builder()
                .symbol("DUMPING_COIN")
                .currentPrice(new BigDecimal("50.00"))
                .ema20(new BigDecimal("55.00"))
                .ema50(new BigDecimal("60.00"))
                .ema200(new BigDecimal("70.00"))
                .rsi14(new BigDecimal("38.00")) // 空头下行通道
                .macdDif(new BigDecimal("-3.00"))
                .macdDea(new BigDecimal("-1.50"))
                .macdHist(new BigDecimal("-3.00")) // 绿柱放量
                .change24hPct(new BigDecimal("-0.1200"))
                .build();

        Mockito.when(marketDataService.getSnapshot("CHOPPY_COIN")).thenReturn(choppyCoin);
        Mockito.when(marketDataService.getSnapshot("DUMPING_COIN")).thenReturn(dumpingCoin);

        String best = scanner.selectBestCandidate(List.of("CHOPPY_COIN", "DUMPING_COIN"), Collections.emptySet());
        Assertions.assertEquals("DUMPING_COIN", best, "选币引擎必须能够识别强空头标的并选中它！");
    }

    @Test
    @DisplayName("测试多周期联合选币时，大中小周期同向共振标的优先于周期冲突标的")
    public void testSelectBestCandidateMultiTimeframeResonance() {
        List<KlineTimeframe> tfs = List.of(KlineTimeframe.M15, KlineTimeframe.H1, KlineTimeframe.H4);

        // 冲突标的：4h 空头，15m 短线反弹
        MultiTimeframeMarketContext conflictCtx = MultiTimeframeMarketContext.builder()
                .symbol("CONFLICT_COIN")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("CONFLICT_COIN")
                        .currentPrice(new BigDecimal("100"))
                        .change24hPct(new BigDecimal("-0.01"))
                        .build())
                .timeframeSnapshots(List.of(
                        TimeframeSnapshot.builder()
                                .timeframe("4h")
                                .ema20(new BigDecimal("105")).ema50(new BigDecimal("110")).ema200(new BigDecimal("115"))
                                .rsi14(new BigDecimal("40")).macdDif(new BigDecimal("-2")).macdDea(new BigDecimal("-1")).macdHist(new BigDecimal("-1"))
                                .volumeRatio(new BigDecimal("1.0"))
                                .build(),
                        TimeframeSnapshot.builder()
                                .timeframe("15m")
                                .ema20(new BigDecimal("98")).ema50(new BigDecimal("97")).ema200(new BigDecimal("96"))
                                .rsi14(new BigDecimal("55")).macdDif(new BigDecimal("1")).macdDea(new BigDecimal("0.5")).macdHist(new BigDecimal("0.5"))
                                .volumeRatio(new BigDecimal("1.0"))
                                .build()
                ))
                .build();

        // 共振标的：4h + 15m 全面多头共振放量
        MultiTimeframeMarketContext alignedCtx = MultiTimeframeMarketContext.builder()
                .symbol("ALIGNED_COIN")
                .baseSnapshot(MarketSnapshot.builder()
                        .symbol("ALIGNED_COIN")
                        .currentPrice(new BigDecimal("110"))
                        .change24hPct(new BigDecimal("0.05"))
                        .build())
                .timeframeSnapshots(List.of(
                        TimeframeSnapshot.builder()
                                .timeframe("4h")
                                .ema20(new BigDecimal("105")).ema50(new BigDecimal("100")).ema200(new BigDecimal("95"))
                                .rsi14(new BigDecimal("58")).macdDif(new BigDecimal("2")).macdDea(new BigDecimal("1")).macdHist(new BigDecimal("1.5"))
                                .volumeRatio(new BigDecimal("1.5"))
                                .build(),
                        TimeframeSnapshot.builder()
                                .timeframe("15m")
                                .ema20(new BigDecimal("108")).ema50(new BigDecimal("106")).ema200(new BigDecimal("102"))
                                .rsi14(new BigDecimal("56")).macdDif(new BigDecimal("1")).macdDea(new BigDecimal("0.5")).macdHist(new BigDecimal("0.8"))
                                .volumeRatio(new BigDecimal("1.4"))
                                .build()
                ))
                .build();

        Mockito.when(marketDataService.getMultiTimeframeContext("CONFLICT_COIN", tfs)).thenReturn(conflictCtx);
        Mockito.when(marketDataService.getMultiTimeframeContext("ALIGNED_COIN", tfs)).thenReturn(alignedCtx);

        String best = scanner.selectBestCandidate(List.of("CONFLICT_COIN", "ALIGNED_COIN"), Collections.emptySet(), tfs);
        Assertions.assertEquals("ALIGNED_COIN", best, "多周期同向共振标的应胜出");
    }
}
