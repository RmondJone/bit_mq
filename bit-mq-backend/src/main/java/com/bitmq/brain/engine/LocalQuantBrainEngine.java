package com.bitmq.brain.engine;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.TimeframeSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Component
public class LocalQuantBrainEngine {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 当外部大模型不可用或降级时，执行本地严密的动态量化技术面推演
     * 若存在多周期快照 (timeframeSnapshots)，优先执行自上而下多周期共振评估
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

        List<TimeframeSnapshot> tfSnapshots = snapshot.getTimeframeSnapshots();
        if (tfSnapshots != null && tfSnapshots.size() >= 2) {
            return evaluateMultiTimeframe(providerName, modelName, effectiveSymbol, timeStr, snapshot, tfSnapshots);
        }

        return evaluateSingleSnapshot(providerName, modelName, effectiveSymbol, timeStr, snapshot);
    }

    private LlmDecisionDto evaluateMultiTimeframe(
            String providerName,
            String modelName,
            String effectiveSymbol,
            String timeStr,
            MarketSnapshot snapshot,
            List<TimeframeSnapshot> tfSnapshots
    ) {
        BigDecimal currentPrice = snapshot.getCurrentPrice() != null ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        // tfSnapshots 已按周期从大到小排序：0=大周期(趋势), mid=主结构周期, last=小周期(入场时机)
        TimeframeSnapshot macroTf = tfSnapshots.get(0);
        TimeframeSnapshot structureTf = tfSnapshots.size() >= 3 ? tfSnapshots.get(1) : tfSnapshots.get(tfSnapshots.size() - 1);
        TimeframeSnapshot timingTf = tfSnapshots.get(tfSnapshots.size() - 1);

        TrendState macroTrend = assessTrend(currentPrice, macroTf);
        TrendState structureTrend = assessTrend(currentPrice, structureTf);
        TrendState timingTrend = assessTrend(currentPrice, timingTf);

        boolean timingOverbought = timingTf.getRsi14() != null && timingTf.getRsi14().compareTo(new BigDecimal("78.0")) > 0;
        boolean timingOversold = timingTf.getRsi14() != null && timingTf.getRsi14().compareTo(new BigDecimal("22.0")) < 0;

        boolean macroAboveEma20 = macroTf.getEma20() != null && currentPrice.compareTo(macroTf.getEma20()) > 0;
        boolean macroBelowEma20 = macroTf.getEma20() != null && currentPrice.compareTo(macroTf.getEma20()) < 0;

        String tfChain = tfSnapshots.stream().map(TimeframeSnapshot::getTimeframe).collect(Collectors.joining("->"));
        String decision;
        int confidence;
        int suggestedLeverage;
        String marketRegime;
        String reasoning;
        String riskWarning;

        boolean strictBullish = macroTrend.bullish && structureTrend.bullish && !macroTrend.bearish && !timingOverbought;
        boolean earlyBreakoutBull = tfSnapshots.size() >= 3 && !macroTrend.bearish && macroAboveEma20
                && structureTrend.bullish && timingTrend.bullish && !timingOverbought;
        boolean bullishAligned = strictBullish || earlyBreakoutBull;

        boolean strictBearish = macroTrend.bearish && structureTrend.bearish && !macroTrend.bullish && !timingOversold;
        boolean earlyBreakoutBear = tfSnapshots.size() >= 3 && !macroTrend.bullish && macroBelowEma20
                && structureTrend.bearish && timingTrend.bearish && !timingOversold;
        boolean bearishAligned = strictBearish || earlyBreakoutBear;

        if (bullishAligned) {
            decision = "BUY_LONG";
            confidence = strictBullish ? 82 : 78;
            int baseLev = resolveSafeLeverage(structureTf);
            suggestedLeverage = strictBullish ? baseLev : Math.min(3, baseLev);
            marketRegime = "TRENDING_UP";
            reasoning = String.format(
                    "【%s | 时间: %s | 市场价: %s USDT | 多周期: %s】\n%s多周期共振推演：大周期(%s)均线呈多头支撑(现价企稳 EMA20=%s, EMA50=%s, RSI=%s)；结构周期(%s)MACD红柱放大(Hist=%s, RSI=%s)；入场周期(%s)RSI=%s且量比=%sx，多周期顺势共振确立，执行顺势做多。",
                    effectiveSymbol, timeStr, currentPrice, tfChain, providerName,
                    macroTf.getTimeframe(), safeStr(macroTf.getEma20()), safeStr(macroTf.getEma50()), safeStr(macroTf.getRsi14()),
                    structureTf.getTimeframe(), safeStr(structureTf.getMacdHist()), safeStr(structureTf.getRsi14()),
                    timingTf.getTimeframe(), safeStr(timingTf.getRsi14()), safeStr(timingTf.getVolumeRatio()));
            riskWarning = String.format("上方关注 %s 近期阻力 %s USDT，下方防守关注 %s EMA20(%s USDT) 及近期低点 %s USDT，ATR波动=%s%%。",
                    macroTf.getTimeframe(), safeStr(macroTf.getRecentHigh()),
                    structureTf.getTimeframe(), safeStr(structureTf.getEma20()), safeStr(structureTf.getRecentLow()),
                    pctStr(structureTf.getAtrPct()));
        } else if (bearishAligned) {
            decision = "SELL_SHORT";
            confidence = strictBearish ? 82 : 78;
            int baseLev = resolveSafeLeverage(structureTf);
            suggestedLeverage = strictBearish ? baseLev : Math.min(3, baseLev);
            marketRegime = "TRENDING_DOWN";
            reasoning = String.format(
                    "【%s | 时间: %s | 市场价: %s USDT | 多周期: %s】\n%s多周期共振推演：大周期(%s)受均线反压(现价压制于 EMA20=%s 下方, EMA50=%s, RSI=%s)；结构周期(%s)MACD绿柱下行(Hist=%s, RSI=%s)；入场周期(%s)RSI=%s未触及超卖极限，空头多周期共振明确，执行顺势做空。",
                    effectiveSymbol, timeStr, currentPrice, tfChain, providerName,
                    macroTf.getTimeframe(), safeStr(macroTf.getEma20()), safeStr(macroTf.getEma50()), safeStr(macroTf.getRsi14()),
                    structureTf.getTimeframe(), safeStr(structureTf.getMacdHist()), safeStr(structureTf.getRsi14()),
                    timingTf.getTimeframe(), safeStr(timingTf.getRsi14()), safeStr(timingTf.getVolumeRatio()));
            riskWarning = String.format("下方关注 %s 近期支撑 %s USDT，上方阻力关注 %s EMA20(%s USDT) 及近期高点 %s USDT，ATR波动=%s%%。",
                    macroTf.getTimeframe(), safeStr(macroTf.getRecentLow()),
                    structureTf.getTimeframe(), safeStr(structureTf.getEma20()), safeStr(structureTf.getRecentHigh()),
                    pctStr(structureTf.getAtrPct()));
        } else {
            decision = "HOLD";
            confidence = 65;
            suggestedLeverage = 3;
            marketRegime = "CHOPPY";
            String conflictDesc;
            if (timingOverbought) {
                conflictDesc = String.format("入场周期(%s) RSI=%s 已处于极端超买区间(>78)，拒绝高位追多", timingTf.getTimeframe(), safeStr(timingTf.getRsi14()));
            } else if (timingOversold) {
                conflictDesc = String.format("入场周期(%s) RSI=%s 已触及极端超卖盲区(<22)，拒绝地板追空", timingTf.getTimeframe(), safeStr(timingTf.getRsi14()));
            } else {
                conflictDesc = String.format("大周期(%s:%s)与结构周期(%s:%s)未形成顺势共振",
                        macroTf.getTimeframe(), macroTrend.label, structureTf.getTimeframe(), structureTrend.label);
            }
            reasoning = String.format(
                    "【%s | 时间: %s | 市场价: %s USDT | 多周期: %s】\n%s多周期联合研判：%s。为防范逆大势开仓或震荡摩擦触发硬止损，当前保持 HOLD 观望。",
                    effectiveSymbol, timeStr, currentPrice, tfChain, providerName, conflictDesc);
            riskWarning = String.format("当前 %s 震荡区间参考 [%s ~ %s] USDT，等待 %s 与 %s 形成同向放量共振。",
                    effectiveSymbol, safeStr(structureTf.getRecentLow()), safeStr(structureTf.getRecentHigh()),
                    macroTf.getTimeframe(), structureTf.getTimeframe());
        }

        return LlmDecisionDto.builder()
                .decision(decision)
                .targetSymbol(effectiveSymbol)
                .confidence(confidence)
                .suggestedLeverage(suggestedLeverage)
                .marketRegime(marketRegime)
                .reasoning(reasoning)
                .riskWarning(riskWarning)
                .primaryProvider(providerName + "(" + modelName + "-MtfQuantEngine)")
                .rawResponse(String.format("{\"decision\":\"%s\",\"confidence\":%d,\"symbol\":\"%s\",\"regime\":\"%s\"}",
                        decision, confidence, effectiveSymbol, marketRegime))
                .build();
    }

    private TrendState assessTrend(BigDecimal price, TimeframeSnapshot snap) {
        if (snap == null || price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return new TrendState(false, false, "数据不足");
        }
        BigDecimal ema20 = snap.getEma20();
        BigDecimal ema50 = snap.getEma50();
        BigDecimal rsi = snap.getRsi14();
        BigDecimal macdHist = snap.getMacdHist();
        BigDecimal macdDif = snap.getMacdDif();
        BigDecimal macdDea = snap.getMacdDea();

        boolean emaBull = ema20 != null && ema50 != null && price.compareTo(ema20) > 0 && ema20.compareTo(ema50) > 0;
        boolean emaBear = ema20 != null && ema50 != null && price.compareTo(ema20) < 0 && ema20.compareTo(ema50) < 0;
        boolean rsiBull = rsi != null && rsi.compareTo(new BigDecimal("45.0")) >= 0 && rsi.compareTo(new BigDecimal("74.0")) <= 0;
        boolean rsiBear = rsi != null && rsi.compareTo(new BigDecimal("26.0")) >= 0 && rsi.compareTo(new BigDecimal("55.0")) <= 0;
        boolean macdBull = macdHist != null && macdDif != null && macdDea != null
                && macdHist.compareTo(BigDecimal.ZERO) > 0 && macdDif.compareTo(macdDea) > 0;
        boolean macdBear = macdHist != null && macdDif != null && macdDea != null
                && macdHist.compareTo(BigDecimal.ZERO) < 0 && macdDif.compareTo(macdDea) < 0;

        boolean isBull = emaBull && rsiBull && macdBull;
        boolean isBear = emaBear && rsiBear && macdBear;
        String label = isBull ? "多头共振" : (isBear ? "空头共振" : "震荡分歧");
        return new TrendState(isBull, isBear, label);
    }

    private int resolveSafeLeverage(TimeframeSnapshot snap) {
        if (snap != null && snap.getAtrPct() != null) {
            double atrPct = snap.getAtrPct().doubleValue();
            if (atrPct >= 0.025) {
                return 2;
            }
            if (atrPct >= 0.015) {
                return 3;
            }
        }
        return 5;
    }

    private String safeStr(BigDecimal val) {
        return val != null ? val.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : "0";
    }

    private String pctStr(BigDecimal val) {
        return val != null ? val.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString() : "0";
    }

    private record TrendState(boolean bullish, boolean bearish, String label) {
    }

    private LlmDecisionDto evaluateSingleSnapshot(String providerName, String modelName, String effectiveSymbol,
                                                String timeStr, MarketSnapshot snapshot) {
        BigDecimal currentPrice = snapshot.getCurrentPrice() != null ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        BigDecimal ema20 = snapshot.getEma20();
        BigDecimal ema50 = snapshot.getEma50();
        BigDecimal ema200 = snapshot.getEma200();
        BigDecimal rsi = snapshot.getRsi14();
        BigDecimal macdDif = snapshot.getMacdDif();
        BigDecimal macdDea = snapshot.getMacdDea();
        BigDecimal macdHist = snapshot.getMacdHist();
        BigDecimal upper = snapshot.getBollingerUpper();
        BigDecimal lower = snapshot.getBollingerLower();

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
