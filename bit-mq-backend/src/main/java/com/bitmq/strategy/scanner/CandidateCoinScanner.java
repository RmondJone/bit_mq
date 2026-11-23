package com.bitmq.strategy.scanner;

import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class CandidateCoinScanner {

    private final MarketDataService marketDataService;
    private final Map<String, Long> cooldownUntilMap = new ConcurrentHashMap<>();

    public void putCooldown(String symbol, long durationMs, String reason) {
        long expireTime = System.currentTimeMillis() + durationMs;
        cooldownUntilMap.put(symbol, expireTime);
        log.info("币种 {} {}，进入冷却观察池，冷却截止: {} 秒后", symbol, reason, durationMs / 1000);
    }

    public void putCooldown(String symbol, long durationMs) {
        putCooldown(symbol, durationMs, "触发平仓");
    }

    public boolean isCooldown(String symbol) {
        Long expire = cooldownUntilMap.get(symbol);
        if (expire == null) return false;
        if (System.currentTimeMillis() > expire) {
            cooldownUntilMap.remove(symbol);
            return false;
        }
        return true;
    }

    public String selectBestCandidate(List<String> candidateSymbols) {
        return selectBestCandidate(candidateSymbols, Collections.emptySet());
    }

    public String selectBestCandidate(List<String> candidateSymbols, Set<String> holdingSymbols) {
        if (candidateSymbols == null || candidateSymbols.isEmpty()) {
            return null;
        }

        String bestSymbol = null;
        String firstNonCooldown = null;
        double highestScore = -999.0;

        for (String rawSym : candidateSymbols) {
            String sym = rawSym != null ? rawSym.trim() : "";
            if (sym.isEmpty()) continue;

            // 过滤：已持仓的币种直接跳过，避免同币种重复开单
            if (holdingSymbols != null && holdingSymbols.contains(sym)) {
                log.debug("币种 {} 已经持有活动仓位，跳过选币", sym);
                continue;
            }

            if (isCooldown(sym)) {
                log.debug("币种 {} 处于冷却期，跳过扫描", sym);
                continue;
            }

            if (firstNonCooldown == null) {
                firstNonCooldown = sym;
            }

            try {
                MarketSnapshot snapshot = marketDataService.getSnapshot(sym);
                if (snapshot == null) continue;

                double score = evaluateMomentumScore(snapshot);
                log.debug("候选币种 {} 动量综合评分: {}", sym, score);

                if (score > highestScore) {
                    highestScore = score;
                    bestSymbol = sym;
                }
            } catch (Exception e) {
                log.warn("候选币种 {} 动量评分计算异常: {}", sym, e.getMessage());
            }
        }

        if (bestSymbol != null) {
            return bestSymbol;
        }
        return firstNonCooldown;
    }

    private double evaluateMomentumScore(MarketSnapshot snapshot) {
        double score = 50.0;
        BigDecimal price = snapshot.getCurrentPrice();

        // 1. EMA 顺势加分: 价格高于 EMA20 且 EMA20 高于 EMA50
        if (snapshot.getEma20() != null && price.compareTo(snapshot.getEma20()) > 0) {
            score += 15.0;
        }
        if (snapshot.getEma20() != null && snapshot.getEma50() != null &&
                snapshot.getEma20().compareTo(snapshot.getEma50()) > 0) {
            score += 15.0;
        }

        // 2. RSI 状态: 40~65 适中健康上涨区间最佳
        if (snapshot.getRsi14() != null) {
            double rsi = snapshot.getRsi14().doubleValue();
            if (rsi >= 40.0 && rsi <= 65.0) {
                score += 15.0;
            } else if (rsi < 30.0) {
                score += 20.0; // 超卖反弹机会
            } else if (rsi > 75.0) {
                score -= 10.0; // 超买追高风险
            }
        }

        // 3. MACD 红柱扩张
        if (snapshot.getMacdHist() != null && snapshot.getMacdHist().compareTo(BigDecimal.ZERO) > 0) {
            score += 10.0;
        }

        return score;
    }
}
