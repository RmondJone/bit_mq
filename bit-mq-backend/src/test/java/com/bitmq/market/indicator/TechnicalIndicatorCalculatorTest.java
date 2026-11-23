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
}
