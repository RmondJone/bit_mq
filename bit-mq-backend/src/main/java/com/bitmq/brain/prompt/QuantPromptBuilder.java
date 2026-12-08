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

    public static final double MIN_STRONG_SPACE_RATIO = 0.005; // 开仓方向距最近[强]阻击位至少 0.5% 空间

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
        int cappedMaxLev = maxLeverage > 0 ? Math.max(1, Math.min(QuantBrainService.MAX_LEVERAGE_LIMIT, maxLeverage)) : 5;

        return String.format("""
            你是顶级加密货币对冲基金的多周期量化决策专家 (Quant Brain)。请基于“自上而下 (Top-Down)”多周期（%s）分析法，结合已收盘结构与代码预计算空间，客观且果断地输出合法 JSON 决策。

            【分析与开仓准则】
            1. 大中周期定方向：以大周期与中周期识别主趋势及支撑/阻力带。仅当大周期与中周期均线及动能方向明显互相冲突、无序缠绕时，才判定为震荡市（CHOPPY）并输出 HOLD。允许小周期出现顺大势的短暂缩量回踩或刚转强启动，严禁因小周期单根回调阴/阳线或 MACD 微幅滞后就机械判定“未共振”而长期观望！
            2. 果断开仓标准（confidence >= %d，严格多空平权）：①~④ 同时满足就必须果断给出 BUY_LONG 或 SELL_SHORT，置信度直接打 80~92 分，严禁因“怕回撤”“等更多确认”而压成 HOLD：
               ① 大周期与中周期趋势方向一致（或大周期中性企稳/走平、中周期已放量突破均线确立方向），非无序 CHOPPY 或 EXTREME_VOLATILE；
               ② 小周期处于顺大势回踩企稳或启动突破阶段，未出现放量长反向影线反转；
               ③ 代码预计算的开仓方向空间（距下一未突破 [强] 阻击位）必须满足「空间与触发预计算」中的动态最小要求（= max(0.5%%, 止损价距 × 1.2)）；
               ④ 拒绝极限追单：做多时中周期 RSI14 <= 72；做空时中周期 RSI14 >= 28。
            3. 纪律观望（HOLD，confidence < %d）：只有以下三种情形才允许输出 HOLD——(a) 大中周期方向互相矛盾且均线缠绕（CHOPPY）；(b) 极端波动（EXTREME_VOLATILE）；(c) 预计算空间未达到动态最小要求。除此之外的犹豫、等回调、等确认一律不构成 HOLD 理由；逆大周期单边趋势与结构周期 RSI 超买/超卖由代码风控二次拦截，不应由你提前压成 HOLD。
            4. 未收盘 K 线与术语规范（关键）：
               - 所有均线站上/跌破及高低点结构必须以“上根已收盘”为准；标有“进行中未收盘”的数据仅作盘中动态参考，严禁把盘中上冲/下探误述为已站上/已破位，周期名称须与输入一致。
               - MACD 一律以“正柱/负柱”描述，严禁使用“红柱/绿柱”。
            5. 止损与杠杆：系统内置保证金净亏损硬止损（严格按面板配置的净亏损线执行，未到止损线绝不提前平仓）+ +5%% 起阶梯双轨锁盈（5%% 首档止盈线为 5%%，10%% 及以上档位为 max(锁定档位 - 1%%, 历史峰值 - 2%%)）；已取消 +5%%→+4%% 提前保本。杠杆由系统按面板净值止损与当前波动率自动校验可行性（最高不超过面板倍数），你不要再主动降杠杆。

            【严格的输出格式】
            仅输出合法 JSON，严禁携带 markdown 标记或多余文本；禁止在思考中逐根复述或心算历史 K 线，直接基于已收盘结构与预计算触发价快速输出：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数(满足开仓条件与动态最小空间时给80~92；HOLD时严格<%d),
              "suggestedLeverage": %d,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "建议160字内。必须包含【币种】【时间线】【现价】，自上而下依次点明大/中/小周期上根已收盘K线形态/影线、EMA、RSI、MACD(正/负柱)、量能及趋势依据",
              "riskWarning": "建议180字内。严格忠实引用「跨周期关键价位」给出的支撑/阻力真实数字（不得跳过近端[强]带）及ATR；若为HOLD，直接引用「空间与触发预计算」中的达标右侧触发价，禁止自行心算篡改"
            }
            """, tfDesc, threshold, threshold, threshold, cappedMaxLev);
    }

    public String buildMultiTimeframeUserPrompt(MultiTimeframeMarketContext context, String activeSymbol) {
        return buildMultiTimeframeUserPrompt(context, activeSymbol, MIN_STRONG_SPACE_RATIO);
    }

    public String buildMultiTimeframeUserPrompt(MultiTimeframeMarketContext context, String activeSymbol, double minSpaceRatio) {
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

        appendCrossTimeframeKeyLevels(sb, tfSnapshots, currentPrice, minSpaceRatio);

        sb.append(String.format("""
            【快速输出要求】：targetSymbol 必须为 "%s"；reasoning 须含【%s】【%s】【%s USDT】及 %s 各周期已收盘结构共振推导；若 HOLD 请直接引用上述预计算触发价，仅输出标准 JSON。
            """, effectiveSymbol, effectiveSymbol, timeStr, currentPrice, tfSummary));

        return sb.toString();
    }

    private void appendTimeframeSection(StringBuilder sb, TimeframeSnapshot tf) {
        BigDecimal liveEma20Pct = tf.getPriceVsEma20Pct() != null
                ? tf.getPriceVsEma20Pct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal atrPct = tf.getAtrPct() != null
                ? tf.getAtrPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        String sourceTag = tf.isRealKline() ? "交易所真实K线" : "兜底合成K线";

        List<KlineBar> bars = tf.getRecentBars();
        KlineBar lastClosed = findLastClosedBar(bars);
        String ema20Desc;
        if (lastClosed != null && lastClosed.getClose() != null
                && tf.getEma20() != null && tf.getEma20().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal closedEma20Pct = lastClosed.getClose().subtract(tf.getEma20())
                    .divide(tf.getEma20(), 4, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(2, RoundingMode.HALF_UP);
            ema20Desc = String.format("%s(上根收盘偏离%s%%, 盘中偏离%s%%)",
                    safeDec(tf.getEma20()), formatSignedPct(closedEma20Pct), formatSignedPct(liveEma20Pct));
        } else {
            ema20Desc = String.format("%s(盘中偏离%s%%)", safeDec(tf.getEma20()), formatSignedPct(liveEma20Pct));
        }

        sb.append(String.format(
                "=== [%s 周期 | 定位: %s | 数据源: %s (样本%d根)] ===\n"
                        + "指标: EMA20=%s, EMA50=%s, EMA200=%s | RSI14=%s | MACD(DIF=%s, DEA=%s, Hist=%s)\n"
                        + "波动与结构: ATR=%s(%s%%) | 布林[上=%s, 中=%s, 下=%s] | 上根已收盘量比=%sx | 展示区间=[%s ~ %s]\n",
                tf.getTimeframe(),
                tf.getRoleDescription() != null ? tf.getRoleDescription() : "周期结构",
                sourceTag,
                tf.getTotalBars(),
                ema20Desc, safeDec(tf.getEma50()), safeDec(tf.getEma200()),
                safeDec(tf.getRsi14()), safeDec(tf.getMacdDif()), safeDec(tf.getMacdDea()), safeDec(tf.getMacdHist()),
                safeDec(tf.getAtr()), atrPct,
                safeDec(tf.getBollingerUpper()), safeDec(tf.getBollingerMiddle()), safeDec(tf.getBollingerLower()),
                safeDec(tf.getVolumeRatio()), safeDec(tf.getRecentLow()), safeDec(tf.getRecentHigh())
        ));

        if (bars != null && !bars.isEmpty()) {
            appendStructureSummary(sb, bars, tf);
            sb.append("近期K线(时间|开|高|低|收|成交额USDT|涨跌%|状态):\n");
            for (KlineBar bar : bars) {
                String barTime = Instant.ofEpochMilli(bar.getOpenTime())
                        .atZone(CHINA_ZONE)
                        .format(BAR_TIME_FORMATTER);
                BigDecimal chgPct = calculateBarChangePct(bar);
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

    private KlineBar findLastClosedBar(List<KlineBar> bars) {
        if (bars == null || bars.isEmpty()) {
            return null;
        }
        for (int i = bars.size() - 1; i >= 0; i--) {
            KlineBar bar = bars.get(i);
            if (bar != null && bar.isClosed()) {
                return bar;
            }
        }
        return null;
    }

    private String formatSignedPct(BigDecimal pct) {
        if (pct == null) {
            return "0.00";
        }
        String sign = pct.compareTo(BigDecimal.ZERO) > 0 ? "+" : "";
        return sign + pct.toPlainString();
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

        // 0. 上根已收盘价相对 EMA20/EMA50 位置与阴阳涨跌锚点，防止 LLM 把未收盘实时价误判为“上根已收盘破位/突破/阴线”
        KlineBar lastClosed = closedBars.get(closedBars.size() - 1);
        if (lastClosed.getClose() != null && tf != null) {
            String candleDesc = formatClosedCandleDirection(lastClosed);
            String posDesc = formatClosedEmaPosition(lastClosed.getClose(), tf.getEma20(), tf.getEma50());
            StringBuilder detail = new StringBuilder();
            if (!candleDesc.isEmpty()) {
                detail.append(candleDesc);
            }
            if (!posDesc.isEmpty()) {
                if (detail.length() > 0) {
                    detail.append(",");
                }
                detail.append(posDesc);
            }
            parts.add("上根已收盘=" + safePrice(lastClosed.getClose()) + (detail.isEmpty() ? "" : "(" + detail + ")"));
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
                String ratioStr = body / range > 0.03 ? String.format("%.1fx", upperWick / body) : "十字";
                wickSignals.add(new WickSignal(i, volume, upperWick / range, barTime + "长上影受阻(" + ratioStr + ")"));
            } else if (lowerDominant) {
                String ratioStr = body / range > 0.03 ? String.format("%.1fx", lowerWick / body) : "十字";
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

    private BigDecimal calculateBarChangePct(KlineBar bar) {
        if (bar == null || bar.getOpen() == null || bar.getClose() == null || bar.getOpen().compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return bar.getClose().subtract(bar.getOpen())
                .divide(bar.getOpen(), 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private String formatClosedCandleDirection(KlineBar bar) {
        if (bar == null || bar.getOpen() == null || bar.getClose() == null || bar.getOpen().compareTo(BigDecimal.ZERO) <= 0) {
            return "";
        }
        BigDecimal chgPct = calculateBarChangePct(bar);
        int cmp = bar.getClose().compareTo(bar.getOpen());
        String dir = cmp > 0 ? "阳线" : (cmp < 0 ? "阴线" : "平盘");
        return formatSignedPct(chgPct) + "%" + dir;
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
     * 聚合多周期均线、布林轨与近期高低点，按距现价由近到远聚类输出支撑/阻力带，并预计算动态最小空间与右侧触发线
     */
    private void appendCrossTimeframeKeyLevels(StringBuilder sb, List<TimeframeSnapshot> tfSnapshots,
                                               BigDecimal currentPrice, double minSpaceRatio) {
        if (currentPrice == null || currentPrice.compareTo(BigDecimal.ZERO) <= 0 || tfSnapshots == null || tfSnapshots.isEmpty()) {
            return;
        }
        double price = currentPrice.doubleValue();
        List<PriceLevelPoint> resistances = new ArrayList<>();
        List<PriceLevelPoint> supports = new ArrayList<>();
        collectKeyLevelPoints(tfSnapshots, price, resistances, supports);

        resistances.sort(Comparator.comparingDouble(PriceLevelPoint::price));
        supports.sort(Comparator.comparingDouble(PriceLevelPoint::price).reversed());

        List<LevelCluster> allResClusters = buildClusters(resistances, price, true);
        List<LevelCluster> allSupClusters = buildClusters(supports, price, false);
        List<String> resClusters = formatLimitedClusters(allResClusters);
        List<String> supClusters = formatLimitedClusters(allSupClusters);

        if (resClusters.isEmpty() && supClusters.isEmpty()) {
            return;
        }
        sb.append("=== [跨周期关键价位距现价参考 | 由近到远聚合 | 强=大周期关键位/中周期EMA200, 短=中短周期参考] ===\n");
        if (!resClusters.isEmpty()) {
            sb.append("- 上方阻力: ").append(String.join(" | ", resClusters)).append("\n");
        }
        if (!supClusters.isEmpty()) {
            sb.append("- 下方支撑: ").append(String.join(" | ", supClusters)).append("\n");
        }
        appendSpaceAndTriggerSummary(sb, price, currentPrice, allResClusters, allSupClusters,
                resistances, supports, minSpaceRatio);
        sb.append("\n");
    }

    private void appendSpaceAndTriggerSummary(StringBuilder sb, double price, BigDecimal currentPrice,
                                               List<LevelCluster> allResClusters, List<LevelCluster> allSupClusters,
                                               List<PriceLevelPoint> resistances, List<PriceLevelPoint> supports,
                                               double minSpaceRatio) {
        PriceLevelPoint nearestStrongRes = findFirstStrongPoint(resistances);
        PriceLevelPoint nearestStrongSup = findFirstStrongPoint(supports);

        double longSpace = nearestStrongRes != null ? (nearestStrongRes.price() - price) / price : -1.0;
        double shortSpace = nearestStrongSup != null ? (price - nearestStrongSup.price()) / price : -1.0;
        String minSpaceLabel = String.format("%.2f%%", minSpaceRatio * 100.0);

        String longStatus = nearestStrongRes == null
                ? "8%内无[强]阻力(空间充足)"
                : String.format("最近[强]阻力 %s(+%.2f%%, %s)",
                        safePrice(nearestStrongRes.raw()), longSpace * 100.0,
                        longSpace >= minSpaceRatio ? ">=" + minSpaceLabel + "达标" : "<" + minSpaceLabel + "不达标");
        String shortStatus = nearestStrongSup == null
                ? "8%内无[强]支撑(空间充足)"
                : String.format("最近[强]支撑 %s(-%.2f%%, %s)",
                        safePrice(nearestStrongSup.raw()), shortSpace * 100.0,
                        shortSpace >= minSpaceRatio ? ">=" + minSpaceLabel + "达标" : "<" + minSpaceLabel + "不达标");

        sb.append("=== [空间与触发预计算 | 代码直出，严禁心算篡改 | 最小空间 = max(0.5%, 止损价距×1.2)] ===\n");
        sb.append("- 现价净空间: 做多->").append(longStatus).append(" | 做空->").append(shortStatus).append("\n");

        if ((nearestStrongRes != null && longSpace < minSpaceRatio)
                || (nearestStrongSup != null && shortSpace < minSpaceRatio)) {
            String longTrigger = buildLongRightSideTrigger(nearestStrongRes, longSpace, allResClusters, resistances, minSpaceRatio);
            String shortTrigger = buildShortRightSideTrigger(currentPrice, nearestStrongSup, shortSpace, allSupClusters, supports, nearestStrongRes, minSpaceRatio);
            sb.append("- 达标右侧触发线: ").append(longTrigger).append(" | ").append(shortTrigger).append("\n");
        }
    }

    private PriceLevelPoint findFirstStrongPoint(List<PriceLevelPoint> sortedPoints) {
        for (PriceLevelPoint point : sortedPoints) {
            if (point.isStrong()) {
                return point;
            }
        }
        return null;
    }

    private String buildLongRightSideTrigger(PriceLevelPoint nearestStrongRes, double longSpace,
                                             List<LevelCluster> allResClusters, List<PriceLevelPoint> resistances,
                                             double minSpaceRatio) {
        String minSpaceLabel = String.format("%.2f%%", minSpaceRatio * 100.0);
        if (nearestStrongRes == null || longSpace >= minSpaceRatio) {
            return "做多空间已达标(>=" + minSpaceLabel + ")";
        }
        for (LevelCluster cluster : allResClusters) {
            if (!cluster.isStrong()) {
                continue;
            }
            PriceLevelPoint nextStrong = null;
            for (PriceLevelPoint p : resistances) {
                if (p.isStrong() && p.price() > cluster.maxPrice() * 1.0001) {
                    nextStrong = p;
                    break;
                }
            }
            if (nextStrong == null) {
                return String.format("做多须放量突破并站稳 %s(上方8%%内无[强]阻力)", safePrice(cluster.maxRaw()));
            }
            double nextSpace = (nextStrong.price() - cluster.maxPrice()) / cluster.maxPrice();
            if (nextSpace >= minSpaceRatio) {
                return String.format("做多须放量突破并站稳 %s(距下一[强]阻力 %s 约+%.2f%%)",
                        safePrice(cluster.maxRaw()), safePrice(nextStrong.raw()), nextSpace * 100.0);
            }
        }
        return String.format("做多须突破并站稳 %s 上方", safePrice(nearestStrongRes.raw()));
    }

    private String buildShortRightSideTrigger(BigDecimal currentPrice, PriceLevelPoint nearestStrongSup, double shortSpace,
                                              List<LevelCluster> allSupClusters, List<PriceLevelPoint> supports,
                                              PriceLevelPoint nearestStrongRes, double minSpaceRatio) {
        String minSpaceLabel = String.format("%.2f%%", minSpaceRatio * 100.0);
        if (nearestStrongSup == null || shortSpace >= minSpaceRatio) {
            return "做空空间已达标(>=" + minSpaceLabel + ")";
        }
        LevelCluster blockingCluster = null;
        for (LevelCluster cluster : allSupClusters) {
            if (cluster.isStrong()) {
                blockingCluster = cluster;
                break;
            }
        }
        BigDecimal supHighRaw = nearestStrongSup.raw();
        BigDecimal supLowRaw = blockingCluster != null ? blockingCluster.minRaw() : nearestStrongSup.raw();
        double supLowVal = blockingCluster != null ? blockingCluster.minPrice() : nearestStrongSup.price();

        int scale = Math.max(2, Math.min(6, Math.max(supHighRaw.stripTrailingZeros().scale(), currentPrice.stripTrailingZeros().scale())));
        BigDecimal reboundTrigger = supHighRaw.divide(BigDecimal.valueOf(1.0 - minSpaceRatio), scale, RoundingMode.CEILING);
        String minSpaceTwoDec = String.format("%.2f%%", minSpaceRatio * 100.0);
        String reboundNote = (nearestStrongRes != null && reboundTrigger.doubleValue() > nearestStrongRes.price())
                ? String.format("做空须反抽>=%s假突破受阻(距%s留足%s)", safePrice(reboundTrigger), safePrice(supHighRaw), minSpaceTwoDec)
                : String.format("做空须反抽>=%s受阻(距%s留足%s)", safePrice(reboundTrigger), safePrice(supHighRaw), minSpaceTwoDec);

        PriceLevelPoint nextStrongBelow = null;
        for (PriceLevelPoint p : supports) {
            if (p.isStrong() && p.price() < supLowVal * 0.9999) {
                nextStrongBelow = p;
                break;
            }
        }
        if (nextStrongBelow == null) {
            return reboundNote + String.format("或放量跌破 %s(下方8%%内无[强]支撑)", safePrice(supLowRaw));
        }
        double nextSpace = (supLowVal - nextStrongBelow.price()) / supLowVal;
        if (nextSpace >= minSpaceRatio) {
            return reboundNote + String.format("或放量跌破 %s(距下一[强]支撑 %s 约-%.2f%%)",
                    safePrice(supLowRaw), safePrice(nextStrongBelow.raw()), nextSpace * 100.0);
        }
        return reboundNote;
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

            // 仅最大周期的 EMA20/EMA50 与大中周期的 EMA200 标为 [强] 阻击位；中周期 EMA20/EMA50 与最小周期均线标为 [短] 参考，避免贴脸误拦截顺势回踩开仓
            classifyLevel(resistances, supports, price, tf.getEma20(), code + " EMA20", tfWeight, isLargestTf);
            classifyLevel(resistances, supports, price, tf.getEma50(), code + " EMA50", tfWeight, isLargestTf);
            classifyLevel(resistances, supports, price, tf.getEma200(), code + " EMA200", tfWeight, !isSmallestTf);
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

    private List<LevelCluster> buildClusters(List<PriceLevelPoint> sortedPoints, double currentPrice, boolean isResistance) {
        List<LevelCluster> clusters = new ArrayList<>();
        if (sortedPoints.isEmpty()) {
            return clusters;
        }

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
                clusters.add(createCluster(bucket, currentPrice, isResistance));
                bucket = new ArrayList<>();
                bucket.add(curr);
            }
        }
        if (!bucket.isEmpty()) {
            clusters.add(createCluster(bucket, currentPrice, isResistance));
        }
        return clusters;
    }

    private List<String> formatLimitedClusters(List<LevelCluster> allClusters) {
        List<String> formatted = new ArrayList<>();
        int strongCount = 0;
        for (LevelCluster cluster : allClusters) {
            if (cluster.isStrong()) {
                strongCount++;
            }
            formatted.add(cluster.formattedText());
            if (formatted.size() >= 5 || (formatted.size() >= 4 && strongCount >= 3)) {
                break;
            }
        }
        return formatted;
    }

    private LevelCluster createCluster(List<PriceLevelPoint> bucket, double currentPrice, boolean isResistance) {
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
        String formattedText;
        if (bucket.size() == 1 || minBd.compareTo(maxBd) == 0) {
            formattedText = String.format("%s%s (%s%.2f%%: %s)", tierTag, safePrice(minBd), sign, pctA, String.join("/", labels));
        } else {
            double nearPct = isResistance ? pctA : pctB;
            double farPct = isResistance ? pctB : pctA;
            formattedText = String.format("%s%s~%s (%s%.2f%%~%s%.2f%%: %s)",
                    tierTag,
                    safePrice(minBd), safePrice(maxBd),
                    sign, nearPct, sign, farPct,
                    String.join("/", labels));
        }
        return new LevelCluster(minVal, maxVal, minBd, maxBd, hasStrong, formattedText);
    }

    private record LevelCluster(double minPrice, double maxPrice, BigDecimal minRaw, BigDecimal maxRaw,
                                boolean isStrong, String formattedText) {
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
