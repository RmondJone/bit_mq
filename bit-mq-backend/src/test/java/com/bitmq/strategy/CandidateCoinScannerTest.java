package com.bitmq.strategy;

import com.bitmq.market.model.MarketSnapshot;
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
}
