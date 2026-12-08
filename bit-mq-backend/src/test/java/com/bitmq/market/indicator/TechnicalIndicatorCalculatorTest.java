package com.bitmq.market.indicator;

import com.bitmq.market.model.KlineBar;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class TechnicalIndicatorCalculatorTest {

    private TechnicalIndicatorCalculator calculator;

    @BeforeEach
    public void setup() {
        calculator = new TechnicalIndicatorCalculator();
    }

    @Test
    @DisplayName("测试EMA(200)不会退化为直接等于最后一根K线的现价")
    public void testEma200NotEqualToLastPrice() {
        List<KlineBar> bars = new ArrayList<>();
        long now = System.currentTimeMillis();
        // 模拟价格从 100 匀速上涨到 150 (共 60 根K线)
        for (int i = 0; i < 60; i++) {
            BigDecimal price = BigDecimal.valueOf(100.0 + (50.0 * i / 59.0));
            bars.add(KlineBar.builder()
                    .openTime(now - (60 - i) * 60000L)
                    .open(price)
                    .high(price)
                    .low(price)
                    .close(price)
                    .volume(BigDecimal.valueOf(100))
                    .closeTime(now - (60 - i) * 60000L + 59999L)
                    .build());
        }

        BigDecimal lastPrice = bars.get(bars.size() - 1).getClose();
        BigDecimal ema200 = calculator.calculateEma(bars, 200);

        // 最后一根价格应为 150
        Assertions.assertEquals(0, new BigDecimal("150.0000").compareTo(lastPrice));
        // EMA(200) 应该充分平滑历史均价，显著低于 150，绝对不能等于 150
        Assertions.assertTrue(ema200.compareTo(new BigDecimal("140.0000")) < 0,
                "EMA(200) 应显著低于当前急速冲高价格 150，实际为: " + ema200);
        Assertions.assertNotEquals(0, lastPrice.compareTo(ema200),
                "EMA(200) 绝对不能恒等于当前价格！");
    }

    @Test
    @DisplayName("测试标准MACD在死叉与下行趋势中正确输出负值绿柱")
    public void testMacdDownTrendNegativeHistogram() {
        List<KlineBar> bars = new ArrayList<>();
        long now = System.currentTimeMillis();
        // 模拟价格从 200 持续单边暴跌到 100 (共 100 根K线)
        for (int i = 0; i < 100; i++) {
            BigDecimal price = BigDecimal.valueOf(200.0 - (100.0 * i / 99.0));
            bars.add(KlineBar.builder()
                    .openTime(now - (100 - i) * 60000L)
                    .open(price)
                    .high(price)
                    .low(price)
                    .close(price)
                    .volume(BigDecimal.valueOf(100))
                    .closeTime(now - (100 - i) * 60000L + 59999L)
                    .build());
        }

        TechnicalIndicatorCalculator.MacdResult macd = calculator.calculateMacd(bars);
        Assertions.assertNotNull(macd);
        // 下跌趋势中 DIF 应小于 DEA，且 Histogram 为负
        Assertions.assertTrue(macd.getDif().compareTo(BigDecimal.ZERO) < 0, "下行趋势中 DIF 应为负数");
        Assertions.assertTrue(macd.getDif().compareTo(macd.getDea()) < 0, "下行趋势中 DIF 应小于 DEA");
        Assertions.assertTrue(macd.getHistogram().compareTo(BigDecimal.ZERO) < 0, "死叉下行柱形图应为负数绿柱");
    }

    @Test
    @DisplayName("测试微价币(SHIB)指标不会因固定小数位被四舍五入成 0")
    public void testMicroPriceIndicatorsNotRoundedToZero() {
        List<KlineBar> bars = new ArrayList<>();
        long now = System.currentTimeMillis();
        BigDecimal base = new BigDecimal("0.000003300");
        for (int i = 0; i < 60; i++) {
            BigDecimal price = base.add(new BigDecimal("0.0000000010").multiply(BigDecimal.valueOf(i)));
            bars.add(KlineBar.builder()
                    .openTime(now + i * 900000L)
                    .open(price)
                    .high(price.add(new BigDecimal("0.0000000010")))
                    .low(price.subtract(new BigDecimal("0.0000000010")))
                    .close(price)
                    .volume(BigDecimal.valueOf(1000))
                    .closeTime(now + (i + 1) * 900000L - 1)
                    .build());
        }

        BigDecimal ema20 = calculator.calculateEma(bars, 20);
        BigDecimal atr = calculator.calculateAtr(bars, 14);
        BigDecimal bollingerUpper = calculator.calculateBollingerBand(bars, 20, 2.0, true);
        BigDecimal bollingerLower = calculator.calculateBollingerBand(bars, 20, 2.0, false);
        TechnicalIndicatorCalculator.MacdResult macd = calculator.calculateMacd(bars);

        Assertions.assertTrue(ema20.compareTo(BigDecimal.ZERO) > 0, "微价币 EMA20 不得为 0，实际: " + ema20);
        Assertions.assertTrue(atr.compareTo(BigDecimal.ZERO) > 0, "微价币 ATR 不得为 0，实际: " + atr);
        Assertions.assertTrue(bollingerUpper.compareTo(BigDecimal.ZERO) > 0, "微价币布林上轨不得为 0，实际: " + bollingerUpper);
        Assertions.assertTrue(bollingerLower.compareTo(BigDecimal.ZERO) > 0, "微价币布林下轨不得为 0，实际: " + bollingerLower);
        Assertions.assertTrue(bollingerUpper.compareTo(bollingerLower) > 0, "布林上轨必须高于下轨");
        Assertions.assertNotEquals(0, macd.getHistogram().compareTo(BigDecimal.ZERO), "微价币 MACD 柱不得恒为 0");
    }

    @Test
    @DisplayName("测试ATR采用Wilder平滑，对历史极端尖刺平滑衰减而非硬截断")
    public void testAtrUsesWilderSmoothing() {
        List<KlineBar> bars = new ArrayList<>();
        long now = System.currentTimeMillis();
        // 构造 20 根 K 线：前 15 根 TR=2，后 5 根 TR=10
        for (int i = 0; i < 20; i++) {
            BigDecimal high = (i < 15) ? new BigDecimal("102") : new BigDecimal("110");
            BigDecimal low = new BigDecimal("100");
            BigDecimal close = new BigDecimal("100");
            bars.add(KlineBar.builder()
                    .openTime(now + i * 60000L)
                    .open(close)
                    .high(high)
                    .low(low)
                    .close(close)
                    .volume(BigDecimal.valueOf(100))
                    .closeTime(now + (i + 1) * 60000L - 1)
                    .build());
        }

        BigDecimal atr = calculator.calculateAtr(bars, 14);
        // 初始前14根TR均值=2；后续第15根TR=2，第16~20根(5根)TR=10：
        // Wilder ATR 递推约为 4.4776，而不是简单14根均值 (9*2 + 5*10)/14 = 4.8571
        Assertions.assertTrue(atr.compareTo(new BigDecimal("4.3000")) > 0
                        && atr.compareTo(new BigDecimal("4.6000")) < 0,
                "Wilder平滑ATR应约为 4.4776，实际为: " + atr);
    }
}
