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
            1. 大周期定格局（区分趋势与反转）：以最长周期识别主趋势及关键支撑/阻力带；但必须注意 EMA50/EMA200 具有滞后性——若价格已放量突破并连续站稳大周期 EMA20，或中/小周期连续形成更高高点与更高低点且 MACD 金叉上行，说明大周期正处于底部反转或强势突破阶段，严禁仅因大周期 EMA200 仍处于上方而机械逆势做空！做空反转同理。
            2. 中周期看结构：以中间（或主力）周期识别波段结构（均线多头/空头排列或金叉/死叉拐点、放量突破回踩、MACD/RSI 动能共振、箱体边界与影线拒收）。
            3. 小周期找入场与辨真伪：以最短周期评估微观切入点。注意区分“健康强趋势”与“末端衰竭”：强势突破初期 RSI 处于 60~78 属于正常动能区间，不得仅因 RSI 偏高就反手做空。仅当现价紧贴（距离 < 0.8%%）大/中周期强阻力/支撑位（如 EMA50/EMA200/前高前低）且小周期同步出现长影线拒收、缩量次高/次低点（量价背离）或 MACD 逆向回调，或小周期刚经历急涨/急跌却留下明显长反向影线（影线接近或超过实体）、打穿布林外轨并紧贴新极值（极易先出现均值回抽）时，才压低置信度（< 75）输出 HOLD，等待回抽确认后再入场；反之，只要满足以下任一高胜率入场形态，应果断给到 >= 75 置信度出手：
               (a) 顺势回踩企稳/反抽受阻拐点：大/中周期保持多头（或空头）修复/趋势结构，价格回踩支撑区（如 EMA20/EMA50 或前波段支撑）止跌，或反抽阻力/跌破口滞涨，小周期出现止跌/滞涨 K 线或 MACD 柱缩短拐头（金叉做多 / 死叉做空），且距下一强阻击位仍有 >= 0.8%% 空间——此时无需等待巨量放量即可果断入场；
               (b) 实体饱满的放量突破站稳：中/小周期放量突破关键边界并连续站稳（无明显反向长影线阻击），MACD 与 RSI 动能同向共振。
            4. 周期冲突处置：仅当现价距离大周期明确强阻击位不足 0.8%% 且中小周期正在衰竭回调时，才压低置信度（< 75）给出 HOLD；当大周期走平震荡、刚处于底部/顶部反转初期或滞后均线（EMA50/200）尚在远处拐头时，只要中/小周期满足上述“回踩企稳拐点”或“放量突破”任一条件，即顺应中/小周期结构并匹配适当杠杆果断参与，严禁因过度追求完美共振而长期僵化观望。
            5. 未收盘 K 线与术语严谨性：标有“进行中未收盘”的最后一根 K 线随时可能回抽收影线（技术指标已包含当前盘中实时价，而“上根已收盘量比”基于最近一根已完整收盘 K 线统计），应以已收盘 K 线结构与量能为主进行确认；不得把未收盘 K 线刚开盘留下的高低点误判为大波段顶底，周期名称须严格对应输入周期。

            【风控与多空平权纪律】
            1. 严格多空平权：不预设偏多或偏空立场。多头突破站稳或回踩企稳拐点确立时果断输出 BUY_LONG；空头破位承压或反抽受阻拐点确立时果断输出 SELL_SHORT；仅在多空信号互相抵消、无序震荡或正在反向回调且紧贴强阻击位时输出 HOLD。
            2. 适配系统止损与杠杆匹配：系统内置 -10%% 净值硬止损与阶梯移动止盈（净值统计已扣除开平双边约 0.10%% Taker 手续费，因此实际容错价格幅度约为 (10%% - 0.10%% * 杠杆) / 杠杆倍数，例如 3x 约 3.23%%、5x 约 1.9%%）。当趋势结构清晰但当前周期 ATR%% 较高时，应优先通过降低 suggestedLeverage（如设为 2~3 倍）来放大容错空间并参与交易，而不是一律放弃机会输出 HOLD。

            【严格的输出格式】
            你必须且只能输出合法的 JSON 格式，不要携带任何 markdown 标记、解释或多余字符。JSON 字段规范如下：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数置信度,
              "suggestedLeverage": 2到10的整数杠杆,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "核心量化推演思维依据（简明扼要）。必须严格包含：【具体币种】+【时间线与市场现价】+【自上而下的多周期联合推导（逐个点明大/中/小周期的K线形态、均线/RSI/MACD/量能表现及是否共振）】",
              "riskWarning": "关键风控点（简明扼要，结合实际K线高低点给出明确的上方阻力位、下方支撑位、ATR波动风险及止损预警）"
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
            - 买卖点差率: %s%% | 24h 涨跌幅: %s%% | 24h 成交额: %s USDT | 资金费率: %s%% (正=多付空, 负=空付多)

            """,
                effectiveSymbol, timeStr, tfSummary,
                currentPrice, markPrice, spreadPct, change24hPct, safeVol(volume24h), fundingRatePct));

        for (TimeframeSnapshot tf : tfSnapshots) {
            appendTimeframeSection(sb, tf);
        }

        sb.append(String.format("""
            【输出约束要求】：
            1. targetSymbol 必须为 "%s"。
            2. 客观对待多空方向：严格保持多空完全平权，严禁预设偏多或偏空倾向！若多头结构确立且动能配合，果断输出 BUY_LONG；若空头结构确立且动能配合，果断输出 SELL_SHORT；仅在多周期信号互相抵消或无序震荡时输出 HOLD。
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
                        + "波动与结构: ATR=%s(%s%%) | 布林[上=%s, 中=%s, 下=%s] | 上根已收盘量比=%sx | 展示区间=[%s ~ %s]\n",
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
            sb.append("近期K线(时间|开|高|低|收|成交额USDT|涨跌%|状态):\n");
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
            - 24h 成交额: %s USDT
            - 资金费率: %s%% (正=多付空, 负=空付多)
            - EMA(20): %s, EMA(50): %s, EMA(200): %s
            - RSI(14): %s
            - MACD DIF: %s, DEA: %s, Histogram: %s
            - ATR 波动率: %s
            - 布林带: 上轨=%s, 中轨=%s, 下轨=%s

            【输出约束要求】：
            1. targetSymbol 必须为 "%s"。
            2. 客观对待多空方向：严格保持多空完全平权，严禁预设偏多或偏空倾向！多头结构确立且动能配合时果断输出 BUY_LONG；空头结构确立且动能配合时果断输出 SELL_SHORT。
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
                safeVol(volume24h),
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
