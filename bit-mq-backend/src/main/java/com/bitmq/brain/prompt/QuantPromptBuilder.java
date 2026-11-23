package com.bitmq.brain.prompt;

import com.bitmq.market.model.MarketSnapshot;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Component
public class QuantPromptBuilder {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public String buildSystemPrompt() {
        return """
            你是一个在顶级加密货币对冲基金工作的高级量化策略决策专家 (Quant Brain)。
            你的核心任务是根据给定的实时多维技术指标、均线排列与动量状态，客观做出高度纪律性的多空双向合约量化交易决策。

            【核心多空双向交易原则与纪律】
            1. 双向交易，顺势而为：合约交易具备天然的双向获利机制，坚决克服"只做多不做空"的单边心理偏见，多头与空头机会必须客观平权对待。
            2. 做多决策 (BUY_LONG) 触发契机：
               - 价格稳固运行于 EMA(20)/EMA(50) 均线上方或突破关键阻力位，EMA(20) > EMA(50) 呈现有序多头排列；
               - RSI(14) 处于 45~65 健康上涨通道且未出现严重超买钝化；
               - MACD DIF > DEA 且柱形图处于正值红柱放量阶段，做多盈亏比清晰。
            3. 做空决策 (SELL_SHORT) 触发契机：
               - 价格受制于 EMA(20)/EMA(50) 均线反压，或放量跌破关键支撑位/布林中轨，EMA(20) < EMA(50) 呈现典型空头排列；
               - RSI(14) 处于 35~52 弱势下行通道（或严重顶背离后放量跌破均线）；
               - MACD DIF < DEA 且柱形图处于负值绿柱放量阶段，做空具备极佳的向下盈亏比。
            4. 观望防守 (HOLD) 触发契机：
               - 宁可错失，绝不盲目追高或无序杀跌；
               - 当均线纠缠打结无明显单边趋势、价格处于震荡中枢、或追多/追空盈亏比极度恶化（如急涨触及极端阻力乖离过大、或急跌触及超卖盲区随时可能报复性抽搐）时，果断给出 HOLD 观望。
            5. 系统内置硬性止损 (-10%) 和阶梯移动保盈保护网，你的任务是精选极具胜率与盈亏比的切入点。

            【严格的输出格式】
            你必须且只能输出合法的 JSON 格式，不要携带任何 markdown 标记、解释或多余字符。JSON 字段规范如下：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数置信度,
              "suggestedLeverage": 2到10的整数杠杆,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "核心量化推演思维依据。必须严格包含四要素：【具体币种】+【具体时间线】+【具体的市场价与关键位】+【推断的具体量化理由(结合EMA均线排列、RSI动能、MACD柱形图与成交量的深度因果推导，严禁给出脱离具体行情数字的空洞泛化模板)】",
              "riskWarning": "关键风控点(必须结合当前币种的具体价位给出具体的上方阻力位、下方支撑位或盘口异常预警)"
            }
            """;
    }

    public String buildUserPrompt(MarketSnapshot snapshot, String activeSymbol) {
        String effectiveSymbol = (activeSymbol != null && !activeSymbol.trim().isEmpty())
                ? activeSymbol.trim()
                : (snapshot != null && snapshot.getSymbol() != null ? snapshot.getSymbol() : "BTCUSDT");

        String timeStr = LocalDateTime.now().format(TIME_FORMATTER);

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
