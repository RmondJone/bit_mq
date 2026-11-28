package com.bitmq.brain.prompt;

import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class QuantPromptBuilder {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter BAR_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final ZoneId CHINA_ZONE = ZoneId.of("Asia/Shanghai");

    public String buildSystemPrompt() {
        return buildMultiTimeframeSystemPrompt(KlineTimeframe.defaultList(), 10);
    }

    public String buildMultiTimeframeSystemPrompt(List<KlineTimeframe> timeframes) {
        return buildMultiTimeframeSystemPrompt(timeframes, 10);
    }

    public String buildMultiTimeframeSystemPrompt(List<KlineTimeframe> timeframes, int maxLeverage) {
        String tfDesc = (timeframes != null && !timeframes.isEmpty())
                ? timeframes.stream().map(KlineTimeframe::getCode).collect(Collectors.joining(" / "))
                : KlineTimeframe.DEFAULT_TIMEFRAMES_STR;
        int threshold = QuantBrainService.CONFIDENCE_THRESHOLD;
        int cappedMaxLev = maxLeverage > 0 ? Math.max(1, Math.min(10, maxLeverage)) : 5;

        return String.format("""
            你是一个在顶级加密货币对冲基金工作的高级多周期量化策略决策专家 (Quant Brain)。
            你的核心任务是根据给定的真实交易所多周期 K 线序列（%s）及对应技术指标，采用“自上而下 (Top-Down)”多周期共振分析法，客观做出高胜率、严风控的多空双向合约量化交易决策。

            【多周期联合分析方法论 (Top-Down)】
            1. 大周期定格局（禁止逆主趋势硬开单）：以最长周期识别主趋势及关键支撑/阻力带。当大周期均线与中周期均线方向相互矛盾、交叉走平时，判定为震荡市（CHOPPY），必须输出 HOLD 等待明确方向，严禁仅因最小周期单根波动就开仓。
            2. 中周期看结构：以中间周期（如 1h）识别波段结构、高低点排列、MACD/RSI 动能与量能配合，确认中周期与大周期方向一致或不冲突。
            3. 小周期找入场（宁缺毋滥，严禁贴脸阻击位追单）：
               - 高胜率开仓（置信度 >= %d）：必须同时满足以下全部条件——
                 ① 大、中、小周期方向一致（多头共振或空头共振），非 CHOPPY 震荡格局；
                 ② 入场空间充足：无论是回踩企稳还是放量突破，开仓方向距离下一尚未突破的 [强] 支撑/阻力带空间必须 >= 0.8%%；严禁贴近近端 [强] 支撑做空，或贴近近端 [强] 阻力追多！
                 ③ 拒绝极限超买超卖追单：做多时中周期 RSI14 须 <= 70；做空时中周期 RSI14 须 >= 32，严禁在短线极度超卖时地板追空或极度超买时追高。
               - 纪律观望（HOLD，置信度 < %d）：只要出现以下任一情形，一律输出 HOLD——
                 ① marketRegime 为 CHOPPY（无序震荡）或 EXTREME_VOLATILE；
                 ② 现价距开仓方向下一 [强] 阻击位空间 < 0.8%%；
                 ③ 大周期与中周期趋势背离，或小周期刚留下明显长反向影线、量价背离；
                 ④ 结构周期 RSI 超买(>70)追多或超卖(<32)追空。
            4. 未收盘 K 线与术语：标有“进行中未收盘”的 K 线随时会回抽，须以“上根已收盘”位置及结构为主，严禁把未收盘 K 线盘中下探/上冲误述为“上根已收盘已破位/突破”，周期名称须与输入一致。

            【风控与多空平权纪律】
            1. 严格多空平权：不预设偏多或偏空立场。仅在高胜率共振确立且空间 >= 0.8%% 时输出 BUY_LONG / SELL_SHORT，其余一律输出 HOLD。
            2. 动态 ATR 止损与杠杆匹配：系统内置纯代码 2.0x 结构周期 ATR 动态止损（受 -10%% 净值硬止损封顶保护）、+4%% 移动保本及 +6%% 阶梯锁盈。高 ATR%% 时应主动降杠杆至 2~3x。

            【严格的输出格式】
            你必须且只能输出合法的 JSON 格式，不要携带任何 markdown 标记、解释或多余字符。禁止在思考中逐根复述或验算历史K线，直接基于指标与预计算特征快速输出 JSON：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数(开仓确定性评分：仅在全部高胜率条件与>=0.8%%空间均满足时>=%d；决定HOLD时必须严格<%d，严禁输出HOLD却给>=%d分),
              "suggestedLeverage": 1到%d的整数杠杆(不得超过面板配置上限 %dx),
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "简明扼要(建议180字内)。必须严格包含：【具体币种】+【时间线与市场现价】+【自上而下的多周期联合推导（逐个点明大/中/小周期的K线形态/影线、均线/RSI/MACD/量能及是否共振）】",
              "riskWarning": "简明扼要(建议140字内)。必须严格忠实引用「跨周期关键价位」给出的真实数字按由近到远列出上方阻力与下方支撑（严禁篡改区间上下限，不得跳过近端 [强] 共振带）、说明ATR波动风险；若为HOLD，须写明具体价格级别的多空右侧触发条件，且触发价距下一 [强] 阻击位须留足 >= 0.8%% 空间"
            }
            """, tfDesc, threshold, threshold, threshold, threshold, threshold, cappedMaxLev, cappedMaxLev);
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

        appendCrossTimeframeKeyLevels(sb, tfSnapshots, currentPrice);

        sb.append(String.format("""
            【输出约束要求】：
            1. targetSymbol 必须为 "%s"。
            2. 客观对待多空方向：严格保持多空完全平权！仅在大小周期共振且距开仓方向下一 [强] 阻击位 >= 0.8%%、非 CHOPPY 震荡时输出 BUY_LONG 或 SELL_SHORT；只要存在震荡冲突、贴近 [强] 阻击位(<0.8%%)或结构周期 RSI 超买(>70)/超卖(<32)，一律输出 HOLD。
            3. reasoning 必须包含【%s】、【%s】、【%s USDT】，并按上述多周期（%s）自上而下依次阐述 K 线形态、EMA、RSI、MACD 与量能是否形成共振。
            4. riskWarning 必须严格忠实引用上述「跨周期关键价位」给出的支撑/阻力带真实数字（严禁篡改区间或跳过近端 [强] 共振带）与 ATR 波动幅度；若输出 HOLD，须写明具体触发价位（触发价距下一 [强] 阻击位须 >= 0.8%% 空间）。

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
            appendStructureSummary(sb, bars, tf);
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

    /**
     * 基于近期已收盘 K 线预计算结构特征（上根已收盘均线锚点、局部量比、高低点序列、显著长影线），减少 LLM 算数开销并防误判
     */
    private void appendStructureSummary(StringBuilder sb, List<KlineBar> bars, TimeframeSnapshot tf) {
        List<KlineBar> closedBars = new ArrayList<>();
        for (KlineBar bar : bars) {
            if (bar != null && bar.isClosed()) {
                closedBars.add(bar);
            }
        }
        if (closedBars.size() < 2) {
            return;
        }

        List<String> parts = new ArrayList<>(4);

        // 0. 上根已收盘价相对 EMA20/EMA50 位置锚点，防止 LLM 把未收盘实时价误判为“上根已收盘破位/突破”
        KlineBar lastClosed = closedBars.get(closedBars.size() - 1);
        if (lastClosed.getClose() != null && tf != null) {
            String posDesc = formatClosedEmaPosition(lastClosed.getClose(), tf.getEma20(), tf.getEma50());
            parts.add("上根已收盘=" + safePrice(lastClosed.getClose()) + (posDesc.isEmpty() ? "" : "(" + posDesc + ")"));
        }

        // 1. 局部量比：最新已收盘 K 线相对前 3 根已收盘均值，防止 20 期均值被旧巨量拉偏
        if (lastClosed.getVolume() != null && lastClosed.getVolume().compareTo(BigDecimal.ZERO) > 0) {
            int start = Math.max(0, closedBars.size() - 4);
            BigDecimal sum = BigDecimal.ZERO;
            int cnt = 0;
            for (int i = start; i < closedBars.size() - 1; i++) {
                BigDecimal vol = closedBars.get(i).getVolume();
                if (vol != null && vol.compareTo(BigDecimal.ZERO) > 0) {
                    sum = sum.add(vol);
                    cnt++;
                }
            }
            if (cnt > 0 && sum.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal avg = sum.divide(BigDecimal.valueOf(cnt), 6, RoundingMode.HALF_UP);
                BigDecimal localRatio = lastClosed.getVolume().divide(avg, 2, RoundingMode.HALF_UP);
                parts.add("局部量比(对比前" + cnt + "根)=" + localRatio.stripTrailingZeros().toPlainString() + "x");
            }
        }

        // 1.5 进行中未收盘 K 线实时量能（仅当显著放量时补充展示，防止大周期早盘缩量旧K线掩盖当前放量突破）
        KlineBar latestBar = bars.get(bars.size() - 1);
        if (latestBar != null && !latestBar.isClosed()
                && latestBar.getVolume() != null && latestBar.getVolume().compareTo(BigDecimal.ZERO) > 0) {
            int start = Math.max(0, closedBars.size() - 3);
            BigDecimal sum = BigDecimal.ZERO;
            int cnt = 0;
            for (int i = start; i < closedBars.size(); i++) {
                BigDecimal vol = closedBars.get(i).getVolume();
                if (vol != null && vol.compareTo(BigDecimal.ZERO) > 0) {
                    sum = sum.add(vol);
                    cnt++;
                }
            }
            if (cnt > 0 && sum.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal avg = sum.divide(BigDecimal.valueOf(cnt), 6, RoundingMode.HALF_UP);
                BigDecimal liveRatio = latestBar.getVolume().divide(avg, 2, RoundingMode.HALF_UP);
                if (liveRatio.compareTo(BigDecimal.ONE) >= 0) {
                    parts.add("盘中实时量比(对比前" + cnt + "根已收盘)=" + liveRatio.stripTrailingZeros().toPlainString() + "x");
                }
            }
        }

        // 2. 近 3 根已收盘高低点趋势
        if (closedBars.size() >= 3) {
            KlineBar b1 = closedBars.get(closedBars.size() - 3);
            KlineBar b2 = closedBars.get(closedBars.size() - 2);
            KlineBar b3 = closedBars.get(closedBars.size() - 1);
            if (b1.getHigh() != null && b2.getHigh() != null && b3.getHigh() != null) {
                if (b1.getHigh().compareTo(b2.getHigh()) < 0 && b2.getHigh().compareTo(b3.getHigh()) < 0) {
                    parts.add(String.format("近3收高点抬高(%s->%s->%s)", safePrice(b1.getHigh()), safePrice(b2.getHigh()), safePrice(b3.getHigh())));
                } else if (b1.getHigh().compareTo(b2.getHigh()) > 0 && b2.getHigh().compareTo(b3.getHigh()) > 0) {
                    parts.add(String.format("近3收高点下移(%s->%s->%s)", safePrice(b1.getHigh()), safePrice(b2.getHigh()), safePrice(b3.getHigh())));
                }
            }
            if (b1.getLow() != null && b2.getLow() != null && b3.getLow() != null) {
                if (b1.getLow().compareTo(b2.getLow()) < 0 && b2.getLow().compareTo(b3.getLow()) < 0) {
                    parts.add(String.format("近3收低点抬高(%s->%s->%s)", safePrice(b1.getLow()), safePrice(b2.getLow()), safePrice(b3.getLow())));
                } else if (b1.getLow().compareTo(b2.getLow()) > 0 && b2.getLow().compareTo(b3.getLow()) > 0) {
                    parts.add(String.format("近3收低点下移(%s->%s->%s)", safePrice(b1.getLow()), safePrice(b2.getLow()), safePrice(b3.getLow())));
                }
            }
        }

        // 3. 近 12 根已收盘显著长影线与十字星识别（要求单边影线明显占优，防止十字星误判，并优先保留高成交额核心避雷针）
        int wickStart = Math.max(0, closedBars.size() - 12);
        List<WickSignal> wickSignals = new ArrayList<>();
        for (int i = wickStart; i < closedBars.size(); i++) {
            KlineBar bar = closedBars.get(i);
            if (bar.getOpen() == null || bar.getHigh() == null || bar.getLow() == null || bar.getClose() == null) {
                continue;
            }
            double high = bar.getHigh().doubleValue();
            double low = bar.getLow().doubleValue();
            double open = bar.getOpen().doubleValue();
            double close = bar.getClose().doubleValue();
            double range = high - low;
            if (range <= 0) {
                continue;
            }
            double body = Math.abs(close - open);
            double upperWick = high - Math.max(open, close);
            double lowerWick = Math.min(open, close) - low;
            double volume = bar.getVolume() != null ? bar.getVolume().doubleValue() : 0.0;
            String barTime = Instant.ofEpochMilli(bar.getOpenTime()).atZone(CHINA_ZONE).format(BAR_TIME_FORMATTER);

            boolean upperDominant = upperWick / range >= 0.45 && (body == 0 || upperWick / body >= 1.5) && upperWick >= lowerWick * 1.5;
            boolean lowerDominant = lowerWick / range >= 0.45 && (body == 0 || lowerWick / body >= 1.5) && lowerWick >= upperWick * 1.5;
            boolean balancedDoji = upperWick / range >= 0.35 && lowerWick / range >= 0.35 && body / range <= 0.18;

            if (upperDominant) {
                String ratioStr = body > 0 ? String.format("%.1fx", upperWick / body) : "十字";
                wickSignals.add(new WickSignal(i, volume, upperWick / range, barTime + "长上影受阻(" + ratioStr + ")"));
            } else if (lowerDominant) {
                String ratioStr = body > 0 ? String.format("%.1fx", lowerWick / body) : "十字";
                wickSignals.add(new WickSignal(i, volume, lowerWick / range, barTime + "长下影承接(" + ratioStr + ")"));
            } else if (balancedDoji) {
                wickSignals.add(new WickSignal(i, volume, Math.max(upperWick, lowerWick) / range, barTime + "十字星震荡"));
            }
        }
        if (!wickSignals.isEmpty()) {
            List<WickSignal> selected = selectKeyWickSignals(wickSignals);
            parts.add("长影线: " + selected.stream().map(WickSignal::text).collect(Collectors.joining(", ")));
        }

        if (!parts.isEmpty()) {
            sb.append("结构特征: ").append(String.join(" | ", parts)).append("\n");
        }
    }

    private List<WickSignal> selectKeyWickSignals(List<WickSignal> signals) {
        if (signals.size() <= 3) {
            return signals;
        }
        // 保留成交额最大的核心信号（如放量避雷针）+ 最近 2 根信号，按时间先后排序去重
        WickSignal maxVolSignal = signals.stream()
                .max(Comparator.comparingDouble(WickSignal::volume).thenComparingDouble(WickSignal::wickRatio))
                .orElse(signals.get(0));
        Set<Integer> keepIndices = new LinkedHashSet<>();
        keepIndices.add(maxVolSignal.barIndex());
        keepIndices.add(signals.get(signals.size() - 2).barIndex());
        keepIndices.add(signals.get(signals.size() - 1).barIndex());
        return signals.stream()
                .filter(s -> keepIndices.contains(s.barIndex()))
                .sorted(Comparator.comparingInt(WickSignal::barIndex))
                .collect(Collectors.toList());
    }

    private String formatClosedEmaPosition(BigDecimal closedPrice, BigDecimal ema20, BigDecimal ema50) {
        boolean has20 = ema20 != null && ema20.compareTo(BigDecimal.ZERO) > 0;
        boolean has50 = ema50 != null && ema50.compareTo(BigDecimal.ZERO) > 0;
        if (!has20 && !has50) {
            return "";
        }
        if (has20 && has50) {
            boolean above20 = closedPrice.compareTo(ema20) >= 0;
            boolean above50 = closedPrice.compareTo(ema50) >= 0;
            if (above20 && above50) {
                return "在EMA20/50之上";
            }
            if (!above20 && !above50) {
                return "在EMA20/50之下";
            }
            return (above20 ? "高于EMA20" : "低于EMA20") + "," + (above50 ? "高于EMA50" : "低于EMA50");
        }
        if (has20) {
            return closedPrice.compareTo(ema20) >= 0 ? "高于EMA20" : "低于EMA20";
        }
        return closedPrice.compareTo(ema50) >= 0 ? "高于EMA50" : "低于EMA50";
    }

    private record WickSignal(int barIndex, double volume, double wickRatio, String text) {
    }

    /**
     * 计算开仓方向距最近一个 [强] 阻击位（做多看上方阻力，做空看下方支撑）的百分比距离；
     * 若无任何 [强] 阻击位落在 8% 区间内则返回 -1.0
     */
    public double findNearestStrongObstacleDistancePct(MultiTimeframeMarketContext context, BigDecimal currentPrice, boolean isLong) {
        if (context == null || context.getTimeframeSnapshots() == null || context.getTimeframeSnapshots().isEmpty()
                || currentPrice == null || currentPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return -1.0;
        }
        double price = currentPrice.doubleValue();
        List<PriceLevelPoint> resistances = new ArrayList<>();
        List<PriceLevelPoint> supports = new ArrayList<>();
        collectKeyLevelPoints(context.getTimeframeSnapshots(), price, resistances, supports);

        List<PriceLevelPoint> targetList = isLong ? resistances : supports;
        double minDist = Double.MAX_VALUE;
        for (PriceLevelPoint point : targetList) {
            if (point.isStrong()) {
                double dist = Math.abs(point.price() - price) / price;
                if (dist < minDist) {
                    minDist = dist;
                }
            }
        }
        return minDist == Double.MAX_VALUE ? -1.0 : minDist;
    }

    /**
     * 聚合多周期均线、布林轨与近期高低点，按距现价由近到远聚类输出支撑/阻力带，并标明 [强]/[短] 阻击级别
     */
    private void appendCrossTimeframeKeyLevels(StringBuilder sb, List<TimeframeSnapshot> tfSnapshots, BigDecimal currentPrice) {
        if (currentPrice == null || currentPrice.compareTo(BigDecimal.ZERO) <= 0 || tfSnapshots == null || tfSnapshots.isEmpty()) {
            return;
        }
        double price = currentPrice.doubleValue();
        List<PriceLevelPoint> resistances = new ArrayList<>();
        List<PriceLevelPoint> supports = new ArrayList<>();
        collectKeyLevelPoints(tfSnapshots, price, resistances, supports);

        resistances.sort(Comparator.comparingDouble(PriceLevelPoint::price));
        supports.sort(Comparator.comparingDouble(PriceLevelPoint::price).reversed());

        List<String> resClusters = clusterLevelPoints(resistances, price, true);
        List<String> supClusters = clusterLevelPoints(supports, price, false);

        if (resClusters.isEmpty() && supClusters.isEmpty()) {
            return;
        }
        sb.append("=== [跨周期关键价位距现价参考 | 由近到远聚合 | 强=大/中周期关键位, 短=小周期参考] ===\n");
        if (!resClusters.isEmpty()) {
            sb.append("- 上方阻力: ").append(String.join(" | ", resClusters)).append("\n");
        }
        if (!supClusters.isEmpty()) {
            sb.append("- 下方支撑: ").append(String.join(" | ", supClusters)).append("\n");
        }
        sb.append("\n");
    }

    private void collectKeyLevelPoints(List<TimeframeSnapshot> tfSnapshots, double price,
                                       List<PriceLevelPoint> resistances, List<PriceLevelPoint> supports) {
        int totalTfs = tfSnapshots.size();
        for (int i = 0; i < totalTfs; i++) {
            TimeframeSnapshot tf = tfSnapshots.get(i);
            String code = tf.getTimeframe();
            int tfWeight = totalTfs - i; // 列表从大周期到小周期排列，大周期权重更高
            boolean isSmallestTf = (totalTfs > 1 && i == totalTfs - 1);
            boolean isLargestTf = (i == 0);

            classifyLevel(resistances, supports, price, tf.getEma20(), code + " EMA20", tfWeight, !isSmallestTf);
            classifyLevel(resistances, supports, price, tf.getEma50(), code + " EMA50", tfWeight, !isSmallestTf);
            classifyLevel(resistances, supports, price, tf.getEma200(), code + " EMA200", tfWeight, true);
            // 布林上下轨属动态波动率通道，突破时价格天然沿轨推进，统一标为[短]参考，避免拦截趋势突破
            classifyLevel(resistances, supports, price, tf.getBollingerUpper(), code + "布林上", tfWeight, false);
            classifyLevel(resistances, supports, price, tf.getBollingerLower(), code + "布林下", tfWeight, false);

            // 前高/前低仅采信已收盘K线，防止当前进行中未收盘K线的盘中极值自我阻击；仅最大周期标为[强]，其余周期标为[短]参考
            BigDecimal[] closedExtremes = resolveClosedHighLow(tf);
            classifyLevel(resistances, supports, price, closedExtremes[0], code + "前高", tfWeight, isLargestTf);
            classifyLevel(resistances, supports, price, closedExtremes[1], code + "前低", tfWeight, isLargestTf);

            // 提取大/中周期近 6 根已收盘局部波段高低点：仅最长周期(如4h)标为[强]颈线，中间周期(如1h)标为[短]参考
            if (!isSmallestTf && tf.getRecentBars() != null && !tf.getRecentBars().isEmpty()) {
                addRecentSwingLevels(resistances, supports, price, tf, tfWeight, isLargestTf);
            }
        }
    }

    private void addRecentSwingLevels(List<PriceLevelPoint> resistances, List<PriceLevelPoint> supports,
                                      double currentPrice, TimeframeSnapshot tf, int tfWeight, boolean isStrong) {
        List<KlineBar> closed = tf.getRecentBars().stream()
                .filter(b -> b != null && b.isClosed())
                .collect(Collectors.toList());
        if (closed.size() < 3) {
            return;
        }
        int start = Math.max(0, closed.size() - 6);
        BigDecimal swingHigh = null;
        BigDecimal swingLow = null;
        for (int i = start; i < closed.size(); i++) {
            KlineBar bar = closed.get(i);
            if (bar.getHigh() != null && (swingHigh == null || bar.getHigh().compareTo(swingHigh) > 0)) {
                swingHigh = bar.getHigh();
            }
            if (bar.getLow() != null && (swingLow == null || bar.getLow().compareTo(swingLow) < 0)) {
                swingLow = bar.getLow();
            }
        }
        String code = tf.getTimeframe();
        BigDecimal[] closedExtremes = resolveClosedHighLow(tf);
        if (swingHigh != null && (closedExtremes[0] == null || swingHigh.compareTo(closedExtremes[0]) != 0)) {
            classifyLevel(resistances, supports, currentPrice, swingHigh, code + "近期波段高", tfWeight, isStrong);
        }
        if (swingLow != null && (closedExtremes[1] == null || swingLow.compareTo(closedExtremes[1]) != 0)) {
            classifyLevel(resistances, supports, currentPrice, swingLow, code + "近期波段低", tfWeight, isStrong);
        }
    }

    /**
     * 仅基于已收盘 K 线提取前高/前低，避免当前进行中未收盘 K 线的盘中尖刺变成自我阻击阻力/支撑；
     * 若完全没有已收盘样本则回退使用快照中的 recentHigh/recentLow。
     */
    private BigDecimal[] resolveClosedHighLow(TimeframeSnapshot tf) {
        BigDecimal closedHigh = null;
        BigDecimal closedLow = null;
        if (tf.getRecentBars() != null) {
            for (KlineBar bar : tf.getRecentBars()) {
                if (bar == null || !bar.isClosed()) {
                    continue;
                }
                if (bar.getHigh() != null && (closedHigh == null || bar.getHigh().compareTo(closedHigh) > 0)) {
                    closedHigh = bar.getHigh();
                }
                if (bar.getLow() != null && (closedLow == null || bar.getLow().compareTo(closedLow) < 0)) {
                    closedLow = bar.getLow();
                }
            }
        }
        if (closedHigh == null) {
            closedHigh = tf.getRecentHigh();
        }
        if (closedLow == null) {
            closedLow = tf.getRecentLow();
        }
        return new BigDecimal[]{closedHigh, closedLow};
    }

    private void classifyLevel(List<PriceLevelPoint> resistances, List<PriceLevelPoint> supports,
                               double currentPrice, BigDecimal level, String label, int tfWeight, boolean isStrong) {
        if (level == null || level.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        double val = level.doubleValue();
        double distPct = Math.abs(val - currentPrice) / currentPrice;
        if (distPct < 0.0005 || distPct > 0.08) {
            return;
        }
        if (val > currentPrice) {
            resistances.add(new PriceLevelPoint(val, level, label, tfWeight, isStrong));
        } else {
            supports.add(new PriceLevelPoint(val, level, label, tfWeight, isStrong));
        }
    }

    private List<String> clusterLevelPoints(List<PriceLevelPoint> sortedPoints, double currentPrice, boolean isResistance) {
        List<String> clusters = new ArrayList<>();
        if (sortedPoints.isEmpty()) {
            return clusters;
        }

        int strongCount = 0;
        List<PriceLevelPoint> bucket = new ArrayList<>();
        bucket.add(sortedPoints.get(0));
        for (int i = 1; i < sortedPoints.size(); i++) {
            PriceLevelPoint curr = sortedPoints.get(i);
            PriceLevelPoint prev = bucket.get(bucket.size() - 1);
            PriceLevelPoint anchor = bucket.get(0);
            // 兼顾相邻距离与桶总宽度上限，防止链式滚动合并将短线位与大中周期均线带粘连
            boolean nearPrev = Math.abs(curr.price() - prev.price()) / currentPrice <= 0.0030;
            boolean withinSpan = Math.abs(curr.price() - anchor.price()) / currentPrice <= 0.0035;
            if (nearPrev && withinSpan) {
                bucket.add(curr);
            } else {
                if (bucket.stream().anyMatch(PriceLevelPoint::isStrong)) {
                    strongCount++;
                }
                clusters.add(formatCluster(bucket, currentPrice, isResistance));
                if (clusters.size() >= 5 || (clusters.size() >= 4 && strongCount >= 3)) {
                    return clusters;
                }
                bucket = new ArrayList<>();
                bucket.add(curr);
            }
        }
        if (!bucket.isEmpty() && clusters.size() < 5 && !(clusters.size() >= 4 && strongCount >= 3)) {
            clusters.add(formatCluster(bucket, currentPrice, isResistance));
        }
        return clusters;
    }

    private String formatCluster(List<PriceLevelPoint> bucket, double currentPrice, boolean isResistance) {
        PriceLevelPoint first = bucket.get(0);
        PriceLevelPoint last = bucket.get(bucket.size() - 1);
        double minVal = Math.min(first.price(), last.price());
        double maxVal = Math.max(first.price(), last.price());
        BigDecimal minBd = first.price() <= last.price() ? first.raw() : last.raw();
        BigDecimal maxBd = first.price() >= last.price() ? first.raw() : last.raw();

        boolean hasStrong = bucket.stream().anyMatch(PriceLevelPoint::isStrong);
        String tierTag = hasStrong ? "[强]" : "[短]";

        // 按周期权重从大到小排列标签，确保大/中周期核心均线不被小周期挤出展示
        List<PriceLevelPoint> orderedForLabels = bucket.stream()
                .sorted(Comparator.comparingInt(PriceLevelPoint::tfWeight).reversed())
                .collect(Collectors.toList());
        Set<String> labels = new LinkedHashSet<>();
        for (PriceLevelPoint p : orderedForLabels) {
            labels.add(p.label());
            if (labels.size() >= 5) {
                break;
            }
        }

        double pctA = (minVal - currentPrice) / currentPrice * 100.0;
        double pctB = (maxVal - currentPrice) / currentPrice * 100.0;
        String sign = isResistance ? "+" : "";
        if (bucket.size() == 1 || minBd.compareTo(maxBd) == 0) {
            return String.format("%s%s (%s%.2f%%: %s)", tierTag, safePrice(minBd), sign, pctA, String.join("/", labels));
        }
        double nearPct = isResistance ? pctA : pctB;
        double farPct = isResistance ? pctB : pctA;
        return String.format("%s%s~%s (%s%.2f%%~%s%.2f%%: %s)",
                tierTag,
                safePrice(minBd), safePrice(maxBd),
                sign, nearPct, sign, farPct,
                String.join("/", labels));
    }

    private record PriceLevelPoint(double price, BigDecimal raw, String label, int tfWeight, boolean isStrong) {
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

    /**
     * 构建持仓期动态离场复核系统提示词：评估趋势逻辑是否已被破坏，避免硬扛到硬止损
     */
    public String buildPositionExitSystemPrompt() {
        return """
            你是加密货币量化对冲基金的持仓风控评审专家 (Exit Reviewer)。
            系统当前已持有一个实盘合约仓位，因结构周期指标出现走弱/反转信号或持仓时间较长仍未盈利，触发本次动态退出复核。
            你的唯一任务是客观判断：原开仓方向的多周期逻辑是否已经失效？
            - 若大/中周期结构反转（如多单跌破结构均线且 MACD 死叉转负、或空单站回结构均线且 MACD 金叉转正）、或现价受阻于强关键位且动能衰竭，请果断输出 "CLOSE"（confidence >= 75），及时截断亏损或保住剩余利润；
            - 若仅是小级别正常缩量回踩且大/中周期原方向结构依然完好，请输出 "HOLD" 继续持仓。

            你必须且只能输出合法 JSON（不含任何 markdown 标记）：
            {
              "decision": "CLOSE" | "HOLD",
              "targetSymbol": "币种代码",
              "confidence": 0到100的整数(决定CLOSE时>=75；继续持有HOLD时<75或说明持有理由),
              "suggestedLeverage": 2,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "简明扼要(150字内)说明原持仓逻辑是否破坏及各周期最新结构依据",
              "riskWarning": "说明关键防守位与继续持有/平仓的盈亏风险"
            }
            """;
    }

    /**
     * 构建持仓期动态离场复核用户提示词
     */
    public String buildPositionExitUserPrompt(TradingPosition position, MultiTimeframeMarketContext context) {
        String symbol = position.getSymbol() != null ? position.getSymbol() : "BTCUSDT";
        String side = position.getSide() != null ? position.getSide() : "LONG";
        BigDecimal netPct = position.getNetUnrealizedPnlPct() != null
                ? position.getNetUnrealizedPnlPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal peakPct = position.getPeakPnlPct() != null
                ? position.getPeakPnlPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        long heldMinutes = position.getOpenTime() != null
                ? Math.max(0L, Duration.between(position.getOpenTime(), LocalDateTime.now()).toMinutes())
                : 0L;

        String marketSection = context != null
                ? buildMultiTimeframeUserPrompt(context, symbol)
                : "暂无多周期上下文";

        return String.format("""
            【当前持仓状态复核】
            - 交易对: %s | 方向: %s | 杠杆: %sx
            - 开仓均价: %s | 当前标记价: %s | 止损价: %s
            - 已持仓时长: %d 分钟
            - 当前净收益率: %s%% (历史峰值净收益率: %s%%)
            - 开仓当时依据: %s

            【最新多周期行情】
            %s

            请严格基于当前仓位方向 (%s) 与最新多周期结构，判断应立即平仓 (CLOSE) 还是继续持有 (HOLD)。
            """,
                symbol, side, position.getLeverage(),
                safePrice(position.getEntryPrice()), safePrice(position.getMarkPrice()), safePrice(position.getStopLossPrice()),
                heldMinutes, netPct, peakPct,
                position.getOpenReason() != null ? position.getOpenReason() : "未知",
                marketSection, side);
    }
}
