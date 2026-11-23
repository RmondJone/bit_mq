package com.bitmq.brain.engine;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.market.model.MarketSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Slf4j
@Component
public class LocalQuantBrainEngine {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 当外部大模型不可用或降级时，执行本地严密的动态量化技术面推演
     * 严禁使用硬编码假数据，必须根据传入的具体币种、具体时间线、真实价格及各项指标生成具体的因果推断理由
     */
    public LlmDecisionDto evaluate(String providerName, String modelName, String symbol, MarketSnapshot snapshot) {
        String effectiveSymbol = (symbol != null && !symbol.trim().isEmpty())
                ? symbol.trim().toUpperCase()
                : (snapshot != null && snapshot.getSymbol() != null ? snapshot.getSymbol().trim().toUpperCase() : "BTCUSDT");

        String timeStr = LocalDateTime.now().format(TIME_FORMATTER);

        if (snapshot == null) {
            String fallbackReasoning = String.format("【%s | 时间: %s | 市场价: 暂未就绪】\n%s量化推演：由于底层行情盘口快照尚未同步完成，缺乏足够的技术指标支撑高胜率研判，系统执行严格风控纪律，保持 HOLD 观望防守。",
                    effectiveSymbol, timeStr, providerName);
            return LlmDecisionDto.builder()
                    .decision("HOLD")
                    .targetSymbol(effectiveSymbol)
                    .confidence(60)
                    .suggestedLeverage(3)
                    .marketRegime("CHOPPY")
                    .reasoning(fallbackReasoning)
                    .riskWarning("行情快照加载中，防范流动性盲区")
                    .primaryProvider(providerName + "(" + modelName + "-LocalEngine)")
                    .rawResponse("{\"decision\":\"HOLD\",\"confidence\":60,\"symbol\":\"" + effectiveSymbol + "\"}")
                    .build();
        }

        BigDecimal currentPrice = snapshot.getCurrentPrice() != null ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        BigDecimal markPrice = snapshot.getMarkPrice() != null ? snapshot.getMarkPrice() : currentPrice;
        BigDecimal ema20 = snapshot.getEma20();
        BigDecimal ema50 = snapshot.getEma50();
        BigDecimal ema200 = snapshot.getEma200();
        BigDecimal rsi = snapshot.getRsi14();
        BigDecimal macdDif = snapshot.getMacdDif();
        BigDecimal macdDea = snapshot.getMacdDea();
        BigDecimal macdHist = snapshot.getMacdHist();
        BigDecimal upper = snapshot.getBollingerUpper();
        BigDecimal middle = snapshot.getBollingerMiddle();
        BigDecimal lower = snapshot.getBollingerLower();
        BigDecimal atr = snapshot.getAtr();

        // 1. 判断均线排列趋势
        boolean hasEma = ema20 != null && ema50 != null && ema200 != null && currentPrice.compareTo(BigDecimal.ZERO) > 0;
        boolean isBullishEma = hasEma
                && currentPrice.compareTo(ema20) > 0
                && ema20.compareTo(ema50) > 0
                && (ema50.compareTo(ema200) > 0 || currentPrice.compareTo(ema200) > 0);
        boolean isBearishEma = hasEma
                && currentPrice.compareTo(ema20) < 0
                && ema20.compareTo(ema50) < 0
                && (ema50.compareTo(ema200) < 0 || currentPrice.compareTo(ema200) < 0);

        // 2. 判断 RSI 动能区间
        boolean isRsiHealthyBull = rsi != null && rsi.compareTo(new BigDecimal("45.0")) >= 0 && rsi.compareTo(new BigDecimal("68.0")) <= 0;
        boolean isRsiHealthyBear = rsi != null && rsi.compareTo(new BigDecimal("32.0")) >= 0 && rsi.compareTo(new BigDecimal("55.0")) <= 0;
        boolean isRsiOverbought = rsi != null && rsi.compareTo(new BigDecimal("70.0")) > 0;
        boolean isRsiOversold = rsi != null && rsi.compareTo(new BigDecimal("30.0")) < 0;

        // 3. 判断 MACD 动能共振
        boolean hasMacd = macdHist != null && macdDif != null && macdDea != null;
        boolean isMacdBullish = hasMacd && macdHist.compareTo(BigDecimal.ZERO) > 0 && macdDif.compareTo(macdDea) > 0;
        boolean isMacdBearish = hasMacd && macdHist.compareTo(BigDecimal.ZERO) < 0 && macdDif.compareTo(macdDea) < 0;

        String decision;
        int confidence;
        int suggestedLeverage;
        String marketRegime;
        String reasoning;
        String riskWarning;

        if (isBullishEma && isRsiHealthyBull && isMacdBullish && !isRsiOverbought) {
            // 多头强共振信号
            decision = "BUY_LONG";
            confidence = 82;
            suggestedLeverage = 5;
            marketRegime = "TRENDING_UP";

            String upperStr = upper != null ? upper.setScale(4, RoundingMode.HALF_UP).toString() : currentPrice.multiply(new BigDecimal("1.03")).setScale(4, RoundingMode.HALF_UP).toString();
            String ema20Str = ema20.setScale(4, RoundingMode.HALF_UP).toString();
            String ema50Str = ema50.setScale(4, RoundingMode.HALF_UP).toString();
            String ema200Str = ema200.setScale(4, RoundingMode.HALF_UP).toString();
            String rsiStr = rsi != null ? rsi.setScale(2, RoundingMode.HALF_UP).toString() : "适中";
            String histStr = macdHist != null ? macdHist.setScale(4, RoundingMode.HALF_UP).toString() : "正值";

            reasoning = String.format("【%s | 时间: %s | 市场价: %s USDT】\n%s量化推演依据：当前成交价(%s)稳固企稳于均线组上方，EMA(20: %s > 50: %s > 200: %s)呈现典型多头有序排列；RSI(14)=%s处于健康上升通道且无超买钝化风险；MACD柱形图(%s)维持红柱放量，买盘动能显著占优。多周期动量与均线形态共振确立，符合顺势做多胜率要求。",
                    effectiveSymbol, timeStr, currentPrice, providerName, currentPrice, ema20Str, ema50Str, ema200Str, rsiStr, histStr);
            riskWarning = String.format("基于%s当前现价 %s，上方布林上轨压力带约为 %s USDT，下方防守回撤依托 EMA20(%s USDT)，严格遵循-10%%硬止损风控。",
                    effectiveSymbol, currentPrice, upperStr, ema20Str);

        } else if (isBearishEma && isRsiHealthyBear && isMacdBearish && !isRsiOversold) {
            // 空头强共振信号
            decision = "SELL_SHORT";
            confidence = 82;
            suggestedLeverage = 5;
            marketRegime = "TRENDING_DOWN";

            String lowerStr = lower != null ? lower.setScale(4, RoundingMode.HALF_UP).toString() : currentPrice.multiply(new BigDecimal("0.97")).setScale(4, RoundingMode.HALF_UP).toString();
            String ema20Str = ema20.setScale(4, RoundingMode.HALF_UP).toString();
            String ema50Str = ema50.setScale(4, RoundingMode.HALF_UP).toString();
            String ema200Str = ema200.setScale(4, RoundingMode.HALF_UP).toString();
            String rsiStr = rsi != null ? rsi.setScale(2, RoundingMode.HALF_UP).toString() : "适中";
            String histStr = macdHist != null ? macdHist.setScale(4, RoundingMode.HALF_UP).toString() : "负值";

            reasoning = String.format("【%s | 时间: %s | 市场价: %s USDT】\n%s量化推演依据：当前成交价(%s)受制于均线组反压，EMA(20: %s < 50: %s < 200: %s)呈现典型空头排列；RSI(14)=%s指示空头抛压主导；MACD柱形图(%s)绿柱持续放大。多周期动量共振下行，空头趋势明朗，符合顺势做空胜率要求。",
                    effectiveSymbol, timeStr, currentPrice, providerName, currentPrice, ema20Str, ema50Str, ema200Str, rsiStr, histStr);
            riskWarning = String.format("基于%s当前现价 %s，下方布林下轨支撑带约为 %s USDT，上方阻力位关注 EMA20(%s USDT)，严格遵循硬止损纪律防范假跌破急抽。",
                    effectiveSymbol, currentPrice, lowerStr, ema20Str);

        } else {
            // 震荡整理或指标背离 -> 严格 HOLD 防守，置信度在 75% 以下
            decision = "HOLD";
            confidence = 68;
            suggestedLeverage = 3;
            marketRegime = "CHOPPY";

            String emaDetails = hasEma
                    ? String.format("EMA(20)=%s, EMA(50)=%s, EMA(200)=%s",
                    ema20.setScale(4, RoundingMode.HALF_UP), ema50.setScale(4, RoundingMode.HALF_UP), ema200.setScale(4, RoundingMode.HALF_UP))
                    : "均线数据不全";
            String rsiVal = rsi != null ? rsi.setScale(2, RoundingMode.HALF_UP).toString() : "N/A";
            String macdVal = macdHist != null ? macdHist.setScale(4, RoundingMode.HALF_UP).toString() : "N/A";

            String divergeDetail;
            if (isRsiOverbought) {
                divergeDetail = String.format("RSI(14)=%s 进入极端超买危险区(>70)，追高盈亏比极其恶化，拒绝盲目做多", rsiVal);
            } else if (isRsiOversold) {
                divergeDetail = String.format("RSI(14)=%s 触及超卖盲区(<30)，地板价追空极易遭受急抽反扑，拒绝盲目做空", rsiVal);
            } else {
                divergeDetail = String.format("均线形态纠缠无明确单边排列(%s)，RSI(%s)与MACD柱(%s)缺乏趋势共振", emaDetails, rsiVal, macdVal);
            }

            reasoning = String.format("【%s | 时间: %s | 市场价: %s USDT】\n%s量化推演依据：当前成交价(%s)处于震荡整理中枢。技术面研判显示：%s。当前胜率与盈亏比不达开仓标准，执行纪律性 HOLD 观望以规避磨损。",
                    effectiveSymbol, timeStr, currentPrice, providerName, currentPrice, divergeDetail);

            String lowerStr = lower != null ? lower.setScale(4, RoundingMode.HALF_UP).toString() : currentPrice.multiply(new BigDecimal("0.98")).setScale(4, RoundingMode.HALF_UP).toString();
            String upperStr = upper != null ? upper.setScale(4, RoundingMode.HALF_UP).toString() : currentPrice.multiply(new BigDecimal("1.02")).setScale(4, RoundingMode.HALF_UP).toString();
            riskWarning = String.format("当前%s处于震荡箱体中枢，关注布林上下轨区间 [%s ~ %s] USDT 的放量突破信号，切勿在震荡区内频繁开仓。",
                    effectiveSymbol, lowerStr, upperStr);
        }

        return LlmDecisionDto.builder()
                .decision(decision)
                .targetSymbol(effectiveSymbol)
                .confidence(confidence)
                .suggestedLeverage(suggestedLeverage)
                .marketRegime(marketRegime)
                .reasoning(reasoning)
                .riskWarning(riskWarning)
                .primaryProvider(providerName + "(" + modelName + "-DynamicQuantEngine)")
                .rawResponse(String.format("{\"decision\":\"%s\",\"confidence\":%d,\"symbol\":\"%s\",\"regime\":\"%s\"}",
                        decision, confidence, effectiveSymbol, marketRegime))
                .build();
    }
}
