package com.bitmq.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.indicator.TechnicalIndicatorCalculator;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class MarketDataServiceTest {

    private MarketDataService marketDataService;
    private TradingPositionMapper tradingPositionMapper;

    @BeforeEach
    public void setup() {
        TechnicalIndicatorCalculator calculator = new TechnicalIndicatorCalculator();
        ObjectMapper objectMapper = new ObjectMapper();
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        marketDataService = new MarketDataService(calculator, objectMapper, tradingPositionMapper);
    }

    @Test
    @DisplayName("测试KORUUSDT按需拉取真实OKX行情，绝不脱钩返回10.00")
    public void testKoruRealPriceFetch() {
        BigDecimal price = marketDataService.getCurrentPrice("KORUUSDT");
        Assertions.assertNotNull(price);
        Assertions.assertTrue(price.compareTo(BigDecimal.ZERO) > 0, "KORUUSDT 市场价格应该大于0");
        // 确保价格不是被粗暴写死的 10.00
        Assertions.assertNotEquals(0, new BigDecimal("10.0000").compareTo(price), "KORUUSDT 价格绝不能是错误的 10.00");
        // 且当前实际价格在 4 ~ 7 之间
        Assertions.assertTrue(price.compareTo(new BigDecimal("3.00")) > 0 && price.compareTo(new BigDecimal("8.00")) < 0,
                "KORUUSDT 价格应该在合理市场区间 (当前市场价约 5.2x)，实际为: " + price);
    }

    @Test
    @DisplayName("测试当网络不可用时，系统自动使用历史持仓开仓价作为保底，不脱离市场")
    public void testFallbackToPositionPrice() {
        TradingPosition mockPosition = new TradingPosition();
        mockPosition.setSymbol("UNKNOWNCOINUSDT");
        mockPosition.setEntryPrice(new BigDecimal("5.3100"));
        mockPosition.setMarkPrice(new BigDecimal("5.3100"));

        Mockito.when(tradingPositionMapper.selectOne(Mockito.any(LambdaQueryWrapper.class)))
                .thenReturn(mockPosition);

        BigDecimal price = marketDataService.getCurrentPrice("UNKNOWNCOINUSDT");
        Assertions.assertEquals(0, new BigDecimal("5.3100").compareTo(price), "应该回退到持仓开仓价 5.3100");
    }

    @Test
    @DisplayName("测试OKX K线响应解析按时间升序排列，并正确保留已收盘/未收盘状态与成交额")
    public void testParseOkxCandlesOrderAndClosedState() throws Exception {
        String okxResp = """
                {
                  "code": "0",
                  "data": [
                    ["1732539600000", "95100", "95300", "95050", "95250", "120", "12", "1142000", "0"],
                    ["1732536000000", "94800", "95150", "94750", "95100", "200", "20", "1900000", "1"]
                  ]
                }
                """;
        JsonNode root = new ObjectMapper().readTree(okxResp);
        List<KlineBar> bars = marketDataService.parseOkxCandles(root, KlineTimeframe.H1);

        Assertions.assertEquals(2, bars.size());
        Assertions.assertEquals(1732536000000L, bars.get(0).getOpenTime(), "较早的K线应在前面");
        Assertions.assertTrue(bars.get(0).isClosed(), "confirm=1 应标记为已收盘");
        Assertions.assertEquals(0, new BigDecimal("1900000").compareTo(bars.get(0).getVolume()));

        Assertions.assertEquals(1732539600000L, bars.get(1).getOpenTime(), "最新的K线应在最后");
        Assertions.assertFalse(bars.get(1).isClosed(), "confirm=0 应标记为进行中未收盘");
        Assertions.assertEquals(0, new BigDecimal("95250").compareTo(bars.get(1).getClose()));

        TimeframeSnapshot tfSnap = marketDataService.buildTimeframeSnapshot(
                KlineTimeframe.H1, bars, new BigDecimal("95250"), true);
        Assertions.assertEquals("1h", tfSnap.getTimeframe());
        Assertions.assertTrue(tfSnap.isRealKline());
        Assertions.assertEquals(2, tfSnap.getRecentBars().size());
    }

    @Test
    @DisplayName("测试K线周期组合校验与规范化排序")
    public void testKlineTimeframeValidation() {
        Assertions.assertEquals("15m,1h,4h", KlineTimeframe.validateAndNormalize("4h, 15m, 1H, 15m"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> KlineTimeframe.validateAndNormalize(""));
        Assertions.assertThrows(IllegalArgumentException.class, () -> KlineTimeframe.validateAndNormalize("2h"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> KlineTimeframe.validateAndNormalize("1m,5m,15m,1h,4h"));
    }

    @Test
    @DisplayName("测试OKX ticker 24h成交额换算为USDT口径，与K线成交额量纲一致")
    public void testParseOkxTickerQuoteVolume24h() throws Exception {
        String tickerJson = """
                {
                  "vol24h": "13000000",
                  "volCcy24h": "13000000"
                }
                """;
        JsonNode item = new ObjectMapper().readTree(tickerJson);
        BigDecimal quoteVol = MarketDataService.parseOkxTickerQuoteVolume24h(item, new BigDecimal("70.00"));
        Assertions.assertEquals(0, new BigDecimal("910000000.00").compareTo(quoteVol));

        String fallbackJson = """
                {
                  "vol24h": "500000"
                }
                """;
        JsonNode fallbackItem = new ObjectMapper().readTree(fallbackJson);
        BigDecimal fallbackVol = MarketDataService.parseOkxTickerQuoteVolume24h(fallbackItem, new BigDecimal("70.00"));
        Assertions.assertEquals(0, new BigDecimal("500000").compareTo(fallbackVol));
    }

    @Test
    @DisplayName("测试未收盘K线不参与量比计算且展示区间与近期K线严格对齐")
    public void testVolumeRatioUsesClosedBarAndRecentRangeMatchesVisibleBars() {
        List<KlineBar> bars = new ArrayList<>();
        long baseTs = 1732500000000L;
        // 构造 20 根 4h K 线：第 0 根有极高价 99，但不在 4h 最近 12 根展示区间内
        for (int i = 0; i < 20; i++) {
            boolean isClosed = i < 19;
            BigDecimal high = (i == 0) ? new BigDecimal("99.00") : new BigDecimal("72.00");
            BigDecimal low = new BigDecimal("68.00");
            BigDecimal vol;
            if (i < 18) {
                vol = new BigDecimal("1000");
            } else if (i == 18) {
                // 最近一根已收盘 K 线成交量为 500，相对前面均量 1000 应为 0.50x
                vol = new BigDecimal("500");
            } else {
                // 最后一根未收盘 K 线成交量虽已大于 500，但量比仍应固定采用已收盘的倒数第二根
                vol = new BigDecimal("800");
            }
            bars.add(KlineBar.builder()
                    .openTime(baseTs + i * KlineTimeframe.H4.getDurationMs())
                    .open(new BigDecimal("70.00"))
                    .high(high)
                    .low(low)
                    .close(new BigDecimal("70.50"))
                    .volume(vol)
                    .closeTime(baseTs + (i + 1) * KlineTimeframe.H4.getDurationMs() - 1)
                    .closed(isClosed)
                    .build());
        }

        TimeframeSnapshot h4Snap = marketDataService.buildTimeframeSnapshot(
                KlineTimeframe.H4, bars, new BigDecimal("70.50"), true);

        Assertions.assertEquals(12, h4Snap.getRecentBars().size());
        Assertions.assertEquals(0, new BigDecimal("0.50").compareTo(h4Snap.getVolumeRatio()),
                "存在未收盘K线时，量比应统一以最近已收盘K线计算");
        Assertions.assertEquals(0, new BigDecimal("72.00").compareTo(h4Snap.getRecentHigh()),
                "展示区间高点应与喂给大模型的12根K线一致，不包含区间外极值");
    }
}
