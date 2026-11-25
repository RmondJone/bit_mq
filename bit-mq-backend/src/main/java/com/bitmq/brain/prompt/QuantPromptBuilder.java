package com.bitmq.brain.prompt;

import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class QuantPromptBuilder {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter BAR_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final ZoneId CHINA_ZONE = ZoneId.of("Asia/Shanghai");

    public String buildSystemPrompt() {
        return buildMultiTimeframeSystemPrompt(KlineTimeframe.defaultList());
    }

    public String buildMultiTimeframeSystemPrompt(List<KlineTimeframe> timeframes) {
        String tfDesc = (timeframes != null && !timeframes.isEmpty())
                ? timeframes.stream().map(KlineTimeframe::getCode).collect(Collectors.joining(" / "))
                : KlineTimeframe.DEFAULT_TIMEFRAMES_STR;

        return String.format("""
            你是一个在顶级加密货币对冲基金工作的高级多周期量化策略决策专家 (Quant Brain)。
            你的核心任务是根据给定的真实交易所多周期 K 线序列（%s）及对应技术指标，采用“自上而下 (Top-Down)”多周期共振分析法，客观做出高度纪律性的多空双向合约量化交易决策。

            【多周期联合分析方法论 (Top-Down)】
            1. 大周期定方向：以最长的周期判断主趋势（多头/空头/震荡）和关键支撑阻力带，绝不轻易逆大势重仓开单。
            2. 中周期看结构：以中间（或主力）周期识别波段结构（均线排列 EMA20/50/200、放量突破回踩、MACD/RSI 动能共振、箱体边界与影线拒收）。
            3. 小周期找入场与防追高：以最短周期评估当前微观切入点。即使大中周期看涨，若小周期已连续急拉且 RSI > 75 或乖离率过大，应等待回踩而不是高位追多；做空同理。
            4. 周期冲突处置铁律：当大周期与中小周期方向严重背离时，视为逆势反弹/回调或震荡整固，必须压低置信度（< 75）并给出 HOLD 观望。
            5. 未收盘 K 线警惕：标有“进行中未收盘”的最后一根 K 线随时可能回抽收影线，不得仅凭单根未收盘插针直接下重仓结论。

            【风控与止损适配纪律】
            1. 双向交易平权：坚决克服只做多的偏见，空头破位与空头排列时果断输出 SELL_SHORT。
            2. 适配系统硬止损：系统内置 -10%% 净值硬止损和阶梯移动止盈保护网（例如 5x 杠杆下价格反向波动约 2%% 即触发止损）。请务必结合各周期 ATR%% 评估：若短期波动极大、正常洗盘就会打穿止损，应主动降低 suggestedLeverage（如 2~3）或输出 HOLD 观望。

            【严格的输出格式】
            你必须且只能输出合法的 JSON 格式，不要携带任何 markdown 标记、解释或多余字符。JSON 字段规范如下：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数置信度,
              "suggestedLeverage": 2到10的整数杠杆,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "核心量化推演思维依据。必须严格包含：【具体币种】+【时间线与市场现价】+【自上而下的多周期联合推导（逐个点明大/中/小周期的K线形态、均线/RSI/MACD/量能表现及是否共振）】",
              "riskWarning": "关键风控点(结合实际K线高低点给出明确的上方阻力位、下方支撑位、ATR波动风险及止损预警)"
            }
            """, tfDesc);
    }

    public String buildMultiTimeframeUserPrompt(MultiTimeframeMarketContext context, String activeSymbol) {
        if (context == null) {
            return buildUserPrompt((MarketSnapshot) null, activeSymbol);
        }
        MarketSnapshot snapshot = context.getBaseSnapshot();
        List<TimeframeSnapshot> tfSnapshots = context.getTimeframeSnapshots();
        if (tfSnapshots == null || tfSnapshots.isEmpty()) {
            return buildUserPrompt(snapshot, activeSymbol);
        }

        String effectiveSymbol = (activeSymbol != null && !activeSymbol.trim().isEmpty())
                ? activeSymbol.trim()
                : (context.getSymbol() != null ? context.getSymbol() : "BTCUSDT");
        String timeStr = LocalDateTime.now(CHINA_ZONE).format(TIME_FORMATTER);

        BigDecimal currentPrice = (snapshot != null && snapshot.getCurrentPrice() != null) ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        BigDecimal markPrice = (snapshot != null && snapshot.getMarkPrice() != null) ? snapshot.getMarkPrice() : currentPrice;
        BigDecimal spreadPct = (snapshot != null && snapshot.getSpreadPct() != null)
                ? snapshot.getSpreadPct().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal change24hPct = (snapshot != null && snapshot.getChange24hPct() != null)
                ? snapshot.getChange24hPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal volume24h = (snapshot != null && snapshot.getVolume24h() != null) ? snapshot.getVolume24h() : BigDecimal.ZERO;
        BigDecimal fundingRatePct = (snapshot != null && snapshot.getFundingRate() != null)
                ? snapshot.getFundingRate().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        String tfSummary = tfSnapshots.stream()
                .map(TimeframeSnapshot::getTimeframe)
                .collect(Collectors.joining(" -> "));

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("""
            请基于以下实时盘口与自上而下的多周期真实 K 线序列进行联合研判：
            - 目标交易对: %s
            - 推演时间线: %s (UTC+8)
            - 多周期分析链 (从大到小): %s
            - 最新成交价: %s USDT | 标记价格: %s USDT
            - 买卖点差率: %s%% | 24h 涨跌幅: %s%% | 24h 成交量: %s | 资金费率: %s%%

            """,
                effectiveSymbol, timeStr, tfSummary,
                currentPrice, markPrice, spreadPct, change24hPct, volume24h, fundingRatePct));

        for (TimeframeSnapshot tf : tfSnapshots) {
            appendTimeframeSection(sb, tf);
        }

        sb.append(String.format("""
            【输出约束要求】：
            1. targetSymbol 必须为 "%s"。
            2. 客观对待多空方向：不要有单向只做多的偏好！若大中周期空头排列或跌破支撑，果断输出 SELL_SHORT；若多周期分歧或盈亏比恶化，果断输出 HOLD。
            3. reasoning 必须包含【%s】、【%s】、【%s USDT】，并按上述多周期（%s）自上而下依次阐述 K 线形态、EMA、RSI、MACD 与量能是否形成共振。
            4. riskWarning 必须结合上述各周期近期高低点（支撑/阻力位）与 ATR 波动幅度给出风控说明。

            请严格按照要求返回标准 JSON 决策。
            """, effectiveSymbol, effectiveSymbol, timeStr, currentPrice, tfSummary));

        return sb.toString();
    }

    private void appendTimeframeSection(StringBuilder sb, TimeframeSnapshot tf) {
        BigDecimal ema20Pct = tf.getPriceVsEma20Pct() != null
                ? tf.getPriceVsEma20Pct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal atrPct = tf.getAtrPct() != null
                ? tf.getAtrPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        String sourceTag = tf.isRealKline() ? "交易所真实K线" : "兜底合成K线";

        sb.append(String.format(
                "=== [%s 周期 | 定位: %s | 数据源: %s (样本%d根)] ===\n"
                        + "指标: EMA20=%s(偏离%s%%), EMA50=%s, EMA200=%s | RSI14=%s | MACD(DIF=%s, DEA=%s, Hist=%s)\n"
                        + "波动与结构: ATR=%s(%s%%) | 布林[上=%s, 中=%s, 下=%s] | 量比=%sx | 近期区间=[%s ~ %s]\n",
                tf.getTimeframe(),
                tf.getRoleDescription() != null ? tf.getRoleDescription() : "周期结构",
                sourceTag,
                tf.getTotalBars(),
                safeDec(tf.getEma20()), ema20Pct, safeDec(tf.getEma50()), safeDec(tf.getEma200()),
                safeDec(tf.getRsi14()), safeDec(tf.getMacdDif()), safeDec(tf.getMacdDea()), safeDec(tf.getMacdHist()),
                safeDec(tf.getAtr()), atrPct,
                safeDec(tf.getBollingerUpper()), safeDec(tf.getBollingerMiddle()), safeDec(tf.getBollingerLower()),
                safeDec(tf.getVolumeRatio()), safeDec(tf.getRecentLow()), safeDec(tf.getRecentHigh())
        ));

        List<KlineBar> bars = tf.getRecentBars();
        if (bars != null && !bars.isEmpty()) {
            sb.append("近期K线(时间|开|高|低|收|成交量|涨跌%|状态):\n");
            for (KlineBar bar : bars) {
                String barTime = Instant.ofEpochMilli(bar.getOpenTime())
                        .atZone(CHINA_ZONE)
                        .format(BAR_TIME_FORMATTER);
                BigDecimal chgPct = BigDecimal.ZERO;
                if (bar.getOpen() != null && bar.getOpen().compareTo(BigDecimal.ZERO) > 0 && bar.getClose() != null) {
                    chgPct = bar.getClose().subtract(bar.getOpen())
                            .divide(bar.getOpen(), 4, RoundingMode.HALF_UP)
                            .multiply(BigDecimal.valueOf(100))
                            .setScale(2, RoundingMode.HALF_UP);
                }
                String chgSign = chgPct.compareTo(BigDecimal.ZERO) > 0 ? "+" : "";
                String state = bar.isClosed() ? "已收盘" : "进行中未收盘";
                sb.append(String.format("%s|%s|%s|%s|%s|%s|%s%s%%|%s\n",
                        barTime,
                        safePrice(bar.getOpen()),
                        safePrice(bar.getHigh()),
                        safePrice(bar.getLow()),
                        safePrice(bar.getClose()),
                        safeVol(bar.getVolume()),
                        chgSign,
                        chgPct,
                        state));
            }
        }
        sb.append("\n");
    }

    private String safeDec(BigDecimal val) {
        return val != null ? val.stripTrailingZeros().toPlainString() : "0";
    }

    private String safePrice(BigDecimal val) {
        return val != null ? val.stripTrailingZeros().toPlainString() : "0";
    }

    private String safeVol(BigDecimal val) {
        return val != null ? val.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : "0";
    }

    public String buildUserPrompt(MarketSnapshot snapshot, String activeSymbol) {
        String effectiveSymbol = (activeSymbol != null && !activeSymbol.trim().isEmpty())
                ? activeSymbol.trim()
                : (snapshot != null && snapshot.getSymbol() != null ? snapshot.getSymbol() : "BTCUSDT");

        String timeStr = LocalDateTime.now(CHINA_ZONE).format(TIME_FORMATTER);

        BigDecimal currentPrice = (snapshot != null && snapshot.getCurrentPrice() != null) ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        BigDecimal markPrice = (snapshot != null && snapshot.getMarkPrice() != null) ? snapshot.getMarkPrice() : currentPrice;
        BigDecimal spreadPct = (snapshot != null && snapshot.getSpreadPct() != null)
                ? snapshot.getSpreadPct().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal change24hPct = (snapshot != null && snapshot.getChange24hPct() != null)
                ? snapshot.getChange24hPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal volume24h = (snapshot != null && snapshot.getVolume24h() != null) ? snapshot.getVolume24h() : BigDecimal.ZERO;
        BigDecimal fundingRatePct = (snapshot != null && snapshot.getFundingRate() != null)
                ? snapshot.getFundingRate().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        BigDecimal ema20 = (snapshot != null && snapshot.getEma20() != null) ? snapshot.getEma20() : BigDecimal.ZERO;
        BigDecimal ema50 = (snapshot != null && snapshot.getEma50() != null) ? snapshot.getEma50() : BigDecimal.ZERO;
        BigDecimal ema200 = (snapshot != null && snapshot.getEma200() != null) ? snapshot.getEma200() : BigDecimal.ZERO;
        BigDecimal rsi14 = (snapshot != null && snapshot.getRsi14() != null) ? snapshot.getRsi14() : BigDecimal.ZERO;
        BigDecimal macdDif = (snapshot != null && snapshot.getMacdDif() != null) ? snapshot.getMacdDif() : BigDecimal.ZERO;
        BigDecimal macdDea = (snapshot != null && snapshot.getMacdDea() != null) ? snapshot.getMacdDea() : BigDecimal.ZERO;
        BigDecimal macdHist = (snapshot != null && snapshot.getMacdHist() != null) ? snapshot.getMacdHist() : BigDecimal.ZERO;
        BigDecimal atr = (snapshot != null && snapshot.getAtr() != null) ? snapshot.getAtr() : BigDecimal.ZERO;
        BigDecimal upper = (snapshot != null && snapshot.getBollingerUpper() != null) ? snapshot.getBollingerUpper() : BigDecimal.ZERO;
        BigDecimal middle = (snapshot != null && snapshot.getBollingerMiddle() != null) ? snapshot.getBollingerMiddle() : BigDecimal.ZERO;
        BigDecimal lower = (snapshot != null && snapshot.getBollingerLower() != null) ? snapshot.getBollingerLower() : BigDecimal.ZERO;

        return String.format("""
            请分析以下实时加密货币行情快照并做出客观的多空量化决策：
            - 目标交易对: %s
            - 推演时间线: %s (UTC+8)
            - 周期基准: 分钟级别高频量化K线序列
            - 最新成交价: %s USDT
            - 标记价格: %s USDT
            - 买卖点差率: %s%%
            - 24h 涨跌幅: %s%%
            - 24h 成交量: %s
            - 资金费率: %s%%
            - EMA(20): %s, EMA(50): %s, EMA(200): %s
            - RSI(14): %s
            - MACD DIF: %s, DEA: %s, Histogram: %s
            - ATR 波动率: %s
            - 布林带: 上轨=%s, 中轨=%s, 下轨=%s

            【输出约束要求】：
            1. targetSymbol 必须为 "%s"。
            2. 客观对待多空方向：不要有单向只做多的偏好！若行情符合空头承压或破位下行，果断输出 SELL_SHORT。
            3. reasoning 必须清晰包含具体币种【%s】、具体时间线【%s】、具体市场价【%s USDT】，并结合上述 EMA(20/50/200)、RSI(14)、MACD 等技术指标具体数值深入推导因果逻辑，严禁给出与当前行情脱节的模糊通用模板！
            4. riskWarning 必须结合该币种实际点位(如现价 %s 附近的阻力位与支撑位)给出明确止损与风控说明。

            请严格按照要求返回标准 JSON 决策。
            """,
                effectiveSymbol,
                timeStr,
                currentPrice,
                markPrice,
                spreadPct,
                change24hPct,
                volume24h,
                fundingRatePct,
                ema20, ema50, ema200,
                rsi14,
                macdDif, macdDea, macdHist,
                atr,
                upper, middle, lower,
                effectiveSymbol,
                effectiveSymbol,
                timeStr,
                currentPrice,
                currentPrice
        );
    }
}
