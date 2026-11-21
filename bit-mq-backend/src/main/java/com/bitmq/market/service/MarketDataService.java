package com.bitmq.market.service;

import com.bitmq.market.indicator.TechnicalIndicatorCalculator;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.MarketSnapshot;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Service
@RequiredArgsConstructor
public class MarketDataService {

    private final TechnicalIndicatorCalculator indicatorCalculator;

    private final Map<String, BigDecimal> currentPrices = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> markPrices = new ConcurrentHashMap<>();
    private final Map<String, List<KlineBar>> klineHistory = new ConcurrentHashMap<>();

    private static final Map<String, BigDecimal> DEFAULT_BASE_PRICES = Map.of(
            "BTCUSDT", new BigDecimal("60000.00"),
            "ETHUSDT", new BigDecimal("2500.00"),
            "SOLUSDT", new BigDecimal("68.00"),
            "BNBUSDT", new BigDecimal("600.00"),
            "DOGEUSDT", new BigDecimal("0.1500")
    );

    @PostConstruct
    public void init() {
        // 初始化基准预设价格
        DEFAULT_BASE_PRICES.forEach(this::initSymbol);
    }

    public synchronized void resetSymbolWithRealPrice(String symbol, BigDecimal realPrice) {
        if (realPrice == null || realPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        initSymbol(symbol, realPrice);
        log.info("币种 {} 市场基准行情已更新为真实价格: {}", symbol, realPrice);
    }

    private void initSymbol(String symbol, BigDecimal basePrice) {
        currentPrices.put(symbol, basePrice);
        markPrices.put(symbol, basePrice);

        List<KlineBar> bars = new CopyOnWriteArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 60; i >= 0; i--) {
            BigDecimal noise = BigDecimal.valueOf((Math.random() - 0.49) * 0.005).multiply(basePrice);
            BigDecimal price = basePrice.add(noise).setScale(4, RoundingMode.HALF_UP);
            bars.add(KlineBar.builder()
                    .openTime(now - i * 60000L)
                    .open(price)
                    .high(price.multiply(new BigDecimal("1.002")).setScale(4, RoundingMode.HALF_UP))
                    .low(price.multiply(new BigDecimal("0.998")).setScale(4, RoundingMode.HALF_UP))
                    .close(price)
                    .volume(new BigDecimal("150.00"))
                    .closeTime(now - i * 60000L + 59999L)
                    .build());
        }
        klineHistory.put(symbol, bars);
    }

    public void updatePrice(String symbol, BigDecimal price) {
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) return;
        currentPrices.put(symbol, price);
        markPrices.put(symbol, price);

        List<KlineBar> bars = klineHistory.computeIfAbsent(symbol, k -> new CopyOnWriteArrayList<>());
        if (!bars.isEmpty()) {
            KlineBar last = bars.get(bars.size() - 1);
            last.setClose(price);
            if (price.compareTo(last.getHigh()) > 0) last.setHigh(price);
            if (price.compareTo(last.getLow()) < 0) last.setLow(price);
        } else {
            initSymbol(symbol, price);
        }
    }

    public BigDecimal getCurrentPrice(String symbol) {
        return currentPrices.getOrDefault(symbol, DEFAULT_BASE_PRICES.getOrDefault(symbol, new BigDecimal("60000.00")));
    }

    public BigDecimal getMarkPrice(String symbol) {
        return markPrices.getOrDefault(symbol, getCurrentPrice(symbol));
    }

    public List<KlineBar> getKlineHistory(String symbol) {
        return klineHistory.getOrDefault(symbol, new ArrayList<>());
    }

    public MarketSnapshot getSnapshot(String symbol) {
        BigDecimal price = getCurrentPrice(symbol);
        BigDecimal mark = getMarkPrice(symbol);
        List<KlineBar> bars = getKlineHistory(symbol);

        BigDecimal bid1 = price.multiply(new BigDecimal("0.9999")).setScale(4, RoundingMode.HALF_UP);
        BigDecimal ask1 = price.multiply(new BigDecimal("1.0001")).setScale(4, RoundingMode.HALF_UP);
        BigDecimal spreadPct = ask1.subtract(bid1).divide(bid1, 6, RoundingMode.HALF_UP);

        BigDecimal ema20 = indicatorCalculator.calculateEma(bars, 20);
        BigDecimal ema50 = indicatorCalculator.calculateEma(bars, 50);
        BigDecimal ema200 = indicatorCalculator.calculateEma(bars, 200);
        BigDecimal rsi14 = indicatorCalculator.calculateRsi(bars, 14);
        BigDecimal atr = indicatorCalculator.calculateAtr(bars, 14);
        BigDecimal upper = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, true);
        BigDecimal lower = indicatorCalculator.calculateBollingerBand(bars, 20, 2.0, false);
        BigDecimal middle = upper.add(lower).divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);

        BigDecimal macdDif = ema20.subtract(ema50);
        BigDecimal macdDea = macdDif.multiply(new BigDecimal("0.8")).setScale(4, RoundingMode.HALF_UP);
        BigDecimal macdHist = macdDif.subtract(macdDea).multiply(BigDecimal.valueOf(2)).setScale(4, RoundingMode.HALF_UP);

        return MarketSnapshot.builder()
                .symbol(symbol)
                .currentPrice(price)
                .markPrice(mark)
                .bid1Price(bid1)
                .ask1Price(ask1)
                .spreadPct(spreadPct)
                .change24hPct(new BigDecimal("0.0245")) // +2.45%
                .volume24h(new BigDecimal("28450.5"))
                .fundingRate(new BigDecimal("0.0001"))  // 0.01%
                .ema20(ema20)
                .ema50(ema50)
                .ema200(ema200)
                .rsi14(rsi14)
                .macdDif(macdDif)
                .macdDea(macdDea)
                .macdHist(macdHist)
                .atr(atr)
                .bollingerUpper(upper)
                .bollingerMiddle(middle)
                .bollingerLower(lower)
                .timestamp(System.currentTimeMillis())
                .build();
    }
}
