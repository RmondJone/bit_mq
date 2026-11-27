package com.bitmq.brain.engine;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.TimeframeSnapshot;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

public class LocalQuantBrainEngineTest {

    private LocalQuantBrainEngine engine;

    @BeforeEach
    public void setup() {
        engine = new LocalQuantBrainEngine();
    }

    @Test
    @DisplayName("测试当标的呈现完美空头排列与动能下行时，引擎果断决策SELL_SHORT开空")
    public void testBearishMarketDecisionSellShort() {
        // 构建典型空头下杀快照: Price(90) < EMA20(94) < EMA50(98) < EMA200(105)
        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("ETHUSDT")
                .currentPrice(new BigDecimal("90.00"))
                .markPrice(new BigDecimal("90.00"))
                .bid1Price(new BigDecimal("89.99"))
                .ask1Price(new BigDecimal("90.01"))
                .spreadPct(new BigDecimal("0.0002"))
                .change24hPct(new BigDecimal("-0.0800"))
                .volume24h(new BigDecimal("500000.00"))
                .fundingRate(new BigDecimal("0.0001"))
                .ema20(new BigDecimal("94.00"))
                .ema50(new BigDecimal("98.00"))
                .ema200(new BigDecimal("105.00"))
                .rsi14(new BigDecimal("42.00")) // 健康空头动能区间 (32~55)
                .macdDif(new BigDecimal("-2.50"))
                .macdDea(new BigDecimal("-1.50"))
                .macdHist(new BigDecimal("-2.00")) // 绿柱放量向下
                .atr(new BigDecimal("1.50"))
                .bollingerUpper(new BigDecimal("100.00"))
                .bollingerMiddle(new BigDecimal("95.00"))
                .bollingerLower(new BigDecimal("88.00"))
                .build();

        LlmDecisionDto decision = engine.evaluate("TEST_PROVIDER", "test-model", "ETHUSDT", snapshot);

        Assertions.assertNotNull(decision);
        Assertions.assertEquals("SELL_SHORT", decision.getDecision(), "空头强共振信号必须判定为 SELL_SHORT");
        Assertions.assertTrue(decision.getConfidence() >= QuantBrainService.CONFIDENCE_THRESHOLD, "开空置信度必须达到开仓门槛 80% 以上");
        Assertions.assertEquals("TRENDING_DOWN", decision.getMarketRegime());
        Assertions.assertTrue(decision.getReasoning().contains("空头排列") || decision.getReasoning().contains("做空"),
                "决策推演依据应明确指出空头做空理由");
    }

    @Test
    @DisplayName("测试多头排列时正常决策BUY_LONG做多")
    public void testBullishMarketDecisionBuyLong() {
        // 构建典型多头上涨快照: Price(115) > EMA20(110) > EMA50(105) > EMA200(95)
        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("BTCUSDT")
                .currentPrice(new BigDecimal("115.00"))
                .markPrice(new BigDecimal("115.00"))
                .bid1Price(new BigDecimal("114.99"))
                .ask1Price(new BigDecimal("115.01"))
                .spreadPct(new BigDecimal("0.0002"))
                .change24hPct(new BigDecimal("0.0600"))
                .volume24h(new BigDecimal("800000.00"))
                .fundingRate(new BigDecimal("0.0001"))
                .ema20(new BigDecimal("110.00"))
                .ema50(new BigDecimal("105.00"))
                .ema200(new BigDecimal("95.00"))
                .rsi14(new BigDecimal("56.00")) // 健康多头区间 (45~68)
                .macdDif(new BigDecimal("2.50"))
                .macdDea(new BigDecimal("1.50"))
                .macdHist(new BigDecimal("2.00")) // 红柱放量
                .atr(new BigDecimal("1.50"))
                .bollingerUpper(new BigDecimal("118.00"))
                .bollingerMiddle(new BigDecimal("108.00"))
                .bollingerLower(new BigDecimal("98.00"))
                .build();

        LlmDecisionDto decision = engine.evaluate("TEST_PROVIDER", "test-model", "BTCUSDT", snapshot);

        Assertions.assertNotNull(decision);
        Assertions.assertEquals("BUY_LONG", decision.getDecision(), "多头强共振信号必须判定为 BUY_LONG");
        Assertions.assertTrue(decision.getConfidence() >= QuantBrainService.CONFIDENCE_THRESHOLD, "开多置信度必须达到开仓门槛 80% 以上");
        Assertions.assertEquals("TRENDING_UP", decision.getMarketRegime());
    }

    @Test
    @DisplayName("测试震荡纠缠时正确输出HOLD防守")
    public void testChoppyMarketDecisionHold() {
        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("SOLUSDT")
                .currentPrice(new BigDecimal("100.00"))
                .markPrice(new BigDecimal("100.00"))
                .ema20(new BigDecimal("100.10"))
                .ema50(new BigDecimal("99.95"))
                .ema200(new BigDecimal("100.05"))
                .rsi14(new BigDecimal("50.00"))
                .macdDif(new BigDecimal("0.05"))
                .macdDea(new BigDecimal("0.04"))
                .macdHist(new BigDecimal("0.02"))
                .build();

        LlmDecisionDto decision = engine.evaluate("TEST_PROVIDER", "test-model", "SOLUSDT", snapshot);

        Assertions.assertNotNull(decision);
        Assertions.assertEquals("HOLD", decision.getDecision());
        Assertions.assertEquals("CHOPPY", decision.getMarketRegime());
    }

    @Test
    @DisplayName("测试多周期联合推演：大周期空头而小周期反弹时，禁止逆势开多并输出HOLD")
    public void testMultiTimeframeConflictHold() {
        TimeframeSnapshot h4Bear = TimeframeSnapshot.builder()
                .timeframe("4h")
                .ema20(new BigDecimal("105"))
                .ema50(new BigDecimal("110"))
                .rsi14(new BigDecimal("42"))
                .macdDif(new BigDecimal("-2.0"))
                .macdDea(new BigDecimal("-1.0"))
                .macdHist(new BigDecimal("-1.5"))
                .recentHigh(new BigDecimal("112"))
                .recentLow(new BigDecimal("96"))
                .build();

        TimeframeSnapshot m15Bull = TimeframeSnapshot.builder()
                .timeframe("15m")
                .ema20(new BigDecimal("99"))
                .ema50(new BigDecimal("98"))
                .rsi14(new BigDecimal("58"))
                .macdDif(new BigDecimal("0.6"))
                .macdDea(new BigDecimal("0.3"))
                .macdHist(new BigDecimal("0.5"))
                .recentHigh(new BigDecimal("102"))
                .recentLow(new BigDecimal("97"))
                .build();

        MarketSnapshot snapshot = MarketSnapshot.builder()
                .symbol("ETHUSDT")
                .currentPrice(new BigDecimal("100"))
                .timeframeSnapshots(List.of(h4Bear, m15Bull))
                .build();

        LlmDecisionDto decision = engine.evaluate("TEST", "test", "ETHUSDT", snapshot);
        Assertions.assertEquals("HOLD", decision.getDecision(), "跨周期冲突应拦截为 HOLD");
    }
}
