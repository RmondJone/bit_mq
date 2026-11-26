package com.bitmq.market.indicator;

import com.bitmq.market.model.KlineBar;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Component
public class TechnicalIndicatorCalculator {

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MacdResult {
        private BigDecimal dif;
        private BigDecimal dea;
        private BigDecimal histogram;
    }

    public BigDecimal calculateEma(List<KlineBar> bars, int period) {
        if (bars == null || bars.isEmpty() || period <= 0) {
            return BigDecimal.ZERO;
        }
        int count = bars.size();
        BigDecimal multiplier = BigDecimal.valueOf(2.0 / (period + 1.0));
        BigDecimal ema;
        int startIdx;
        if (count >= period) {
            BigDecimal sum = BigDecimal.ZERO;
            for (int i = 0; i < period; i++) {
                sum = sum.add(bars.get(i).getClose());
            }
            ema = sum.divide(BigDecimal.valueOf(period), 8, RoundingMode.HALF_UP);
            startIdx = period;
        } else {
            ema = bars.get(0).getClose();
            startIdx = 1;
        }

        for (int i = startIdx; i < count; i++) {
            BigDecimal close = bars.get(i).getClose();
            ema = close.subtract(ema).multiply(multiplier).add(ema);
        }
        return ema.setScale(4, RoundingMode.HALF_UP);
    }

    public MacdResult calculateMacd(List<KlineBar> bars) {
        if (bars == null || bars.isEmpty()) {
            return new MacdResult(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        int count = bars.size();
        BigDecimal fastMult = BigDecimal.valueOf(2.0 / (12.0 + 1.0));
        BigDecimal slowMult = BigDecimal.valueOf(2.0 / (26.0 + 1.0));
        BigDecimal signalMult = BigDecimal.valueOf(2.0 / (9.0 + 1.0));

        BigDecimal emaFast = bars.get(0).getClose();
        BigDecimal emaSlow = bars.get(0).getClose();
        BigDecimal dea = BigDecimal.ZERO;
        BigDecimal dif = BigDecimal.ZERO;

        for (int i = 0; i < count; i++) {
            BigDecimal close = bars.get(i).getClose();
            if (i > 0) {
                emaFast = close.subtract(emaFast).multiply(fastMult).add(emaFast);
                emaSlow = close.subtract(emaSlow).multiply(slowMult).add(emaSlow);
            }
            dif = emaFast.subtract(emaSlow);
            if (i == 0) {
                dea = dif;
            } else {
                dea = dif.subtract(dea).multiply(signalMult).add(dea);
            }
        }

        BigDecimal hist = dif.subtract(dea).multiply(BigDecimal.valueOf(2)).setScale(4, RoundingMode.HALF_UP);
        return new MacdResult(
                dif.setScale(4, RoundingMode.HALF_UP),
                dea.setScale(4, RoundingMode.HALF_UP),
                hist
        );
    }

    public BigDecimal calculateRsi(List<KlineBar> bars, int period) {
        if (bars == null || bars.size() <= period || period <= 0) {
            return new BigDecimal("50.00");
        }

        BigDecimal gainSum = BigDecimal.ZERO;
        BigDecimal lossSum = BigDecimal.ZERO;

        for (int i = 1; i <= period; i++) {
            BigDecimal change = bars.get(i).getClose().subtract(bars.get(i - 1).getClose());
            if (change.compareTo(BigDecimal.ZERO) > 0) {
                gainSum = gainSum.add(change);
            } else {
                lossSum = lossSum.add(change.abs());
            }
        }

        BigDecimal periodDec = BigDecimal.valueOf(period);
        BigDecimal periodMinusOne = BigDecimal.valueOf(period - 1L);
        BigDecimal avgGain = gainSum.divide(periodDec, 8, RoundingMode.HALF_UP);
        BigDecimal avgLoss = lossSum.divide(periodDec, 8, RoundingMode.HALF_UP);

        // Wilder 平滑 RSI（对齐交易所与 TradingView 口径，避免短窗口波动过于剧烈）
        for (int i = period + 1; i < bars.size(); i++) {
            BigDecimal change = bars.get(i).getClose().subtract(bars.get(i - 1).getClose());
            BigDecimal gain = change.compareTo(BigDecimal.ZERO) > 0 ? change : BigDecimal.ZERO;
            BigDecimal loss = change.compareTo(BigDecimal.ZERO) < 0 ? change.abs() : BigDecimal.ZERO;
            avgGain = avgGain.multiply(periodMinusOne).add(gain).divide(periodDec, 8, RoundingMode.HALF_UP);
            avgLoss = avgLoss.multiply(periodMinusOne).add(loss).divide(periodDec, 8, RoundingMode.HALF_UP);
        }

        if (avgLoss.compareTo(BigDecimal.ZERO) == 0) {
            return avgGain.compareTo(BigDecimal.ZERO) == 0 ? new BigDecimal("50.00") : new BigDecimal("100.00");
        }

        BigDecimal rs = avgGain.divide(avgLoss, 8, RoundingMode.HALF_UP);
        BigDecimal rsi = BigDecimal.valueOf(100.0).subtract(
                BigDecimal.valueOf(100.0).divide(BigDecimal.ONE.add(rs), 6, RoundingMode.HALF_UP)
        );
        return rsi.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Wilder 平滑 ATR（对齐交易所与 TradingView 口径）
     */
    public BigDecimal calculateAtr(List<KlineBar> bars, int period) {
        if (bars == null || bars.size() < 2 || period <= 0) {
            return BigDecimal.ZERO;
        }
        int totalTrs = bars.size() - 1;
        int initCount = Math.min(period, totalTrs);
        BigDecimal trSum = BigDecimal.ZERO;

        for (int i = 1; i <= initCount; i++) {
            trSum = trSum.add(calculateTrueRange(bars.get(i), bars.get(i - 1)));
        }

        BigDecimal atr = trSum.divide(BigDecimal.valueOf(initCount), 8, RoundingMode.HALF_UP);
        if (totalTrs <= period) {
            return atr.setScale(4, RoundingMode.HALF_UP);
        }

        BigDecimal periodDec = BigDecimal.valueOf(period);
        BigDecimal periodMinusOne = BigDecimal.valueOf(period - 1L);
        for (int i = period + 1; i < bars.size(); i++) {
            BigDecimal tr = calculateTrueRange(bars.get(i), bars.get(i - 1));
            atr = atr.multiply(periodMinusOne).add(tr).divide(periodDec, 8, RoundingMode.HALF_UP);
        }
        return atr.setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal calculateTrueRange(KlineBar current, KlineBar prev) {
        BigDecimal hl = current.getHigh().subtract(current.getLow());
        BigDecimal hc = current.getHigh().subtract(prev.getClose()).abs();
        BigDecimal lc = current.getLow().subtract(prev.getClose()).abs();
        return hl.max(hc).max(lc);
    }

    public BigDecimal calculateBollingerBand(List<KlineBar> bars, int period, double numStdDev, boolean isUpper) {
        if (bars == null || bars.size() < period) {
            return BigDecimal.ZERO;
        }
        int count = bars.size();
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = count - period; i < count; i++) {
            sum = sum.add(bars.get(i).getClose());
        }
        BigDecimal sma = sum.divide(BigDecimal.valueOf(period), 4, RoundingMode.HALF_UP);

        double variance = 0.0;
        double smaVal = sma.doubleValue();
        for (int i = count - period; i < count; i++) {
            double diff = bars.get(i).getClose().doubleValue() - smaVal;
            variance += diff * diff;
        }
        double stdDev = Math.sqrt(variance / period);
        BigDecimal bandOffset = BigDecimal.valueOf(stdDev * numStdDev).setScale(4, RoundingMode.HALF_UP);

        return isUpper ? sma.add(bandOffset) : sma.subtract(bandOffset);
    }
}
