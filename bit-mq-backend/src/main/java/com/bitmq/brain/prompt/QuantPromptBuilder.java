package com.bitmq.brain.prompt;

import com.bitmq.market.model.MarketSnapshot;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Component
public class QuantPromptBuilder {

    public String buildSystemPrompt() {
        return """
            你是一个在华尔街和加密货币顶级对冲基金工作的高级量化策略决策专家 (Quant Brain)。
            你的核心任务是根据给定的实时市场技术指标、盘口深度与多周期走势，做出高度纪律性的合约量化交易决策。

            【交易原则与纪律】
            1. 宁可错失，绝不追高被套；在震荡市 (CHOPPY) 或高风险无明显形态时，果断给出 HOLD 观望。
            2. 顺大势逆小势，关注 EMA(20)/EMA(50)/EMA(200) 多头或空头排列，结合 RSI 超买超卖与 MACD 柱形图动能背离。
            3. 系统拥有硬性止损 (-10%) 和阶梯保盈 (+10%/+20%/+30% 回撤) 保护网，你的任务是精选高胜率切入点。

            【严格的输出格式】
            你必须且只能输出合法的 JSON 格式，不要携带任何 markdown 标记、解释或多余字符。JSON 字段规范如下：
            {
              "decision": "BUY_LONG" | "SELL_SHORT" | "HOLD" | "CLOSE",
              "targetSymbol": "币种代码例如 BTCUSDT",
              "confidence": 0到100的整数置信度,
              "suggestedLeverage": 2到10的整数杠杆,
              "marketRegime": "TRENDING_UP" | "TRENDING_DOWN" | "CHOPPY" | "EXTREME_VOLATILE",
              "reasoning": "简明扼要的专业技术面依据(100字以内)",
              "riskWarning": "关键风控点(如盘口背离、上方阻力位)"
            }
            """;
    }

    public String buildUserPrompt(MarketSnapshot snapshot, String activeSymbol) {
        return String.format("""
            请分析以下实时加密货币行情快照并给出量化决策：
            - 目标交易对: %s
            - 最新成交价: %s USDT
            - 标记价格: %s USDT
            - 买卖点差率: %s%%
            - 24h 涨跌幅: %s%%
            - 24h 成交量: %s
            - EMA(20): %s, EMA(50): %s, EMA(200): %s
            - RSI(14): %s
            - MACD DIF: %s, DEA: %s, Histogram: %s
            - ATR 波动率: %s
            - 布林带: 上轨=%s, 中轨=%s, 下轨=%s

            请严格按照要求返回标准 JSON 决策。
            """,
                snapshot.getSymbol(),
                snapshot.getCurrentPrice(),
                snapshot.getMarkPrice(),
                snapshot.getSpreadPct().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_UP),
                snapshot.getChange24hPct().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                snapshot.getVolume24h(),
                snapshot.getEma20(), snapshot.getEma50(), snapshot.getEma200(),
                snapshot.getRsi14(),
                snapshot.getMacdDif(), snapshot.getMacdDea(), snapshot.getMacdHist(),
                snapshot.getAtr(),
                snapshot.getBollingerUpper(), snapshot.getBollingerMiddle(), snapshot.getBollingerLower()
        );
    }
}
