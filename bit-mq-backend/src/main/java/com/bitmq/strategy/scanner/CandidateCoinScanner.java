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
        BigDecimal price = snapshot.getCurrentPrice();
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return 0.0;
        }

        double bullishScore = 50.0;
        double bearishScore = 50.0;

        // 1. 均线排列判断 (EMA20, EMA50, EMA200)
        BigDecimal ema20 = snapshot.getEma20();
        BigDecimal ema50 = snapshot.getEma50();
        BigDecimal ema200 = snapshot.getEma200();

        if (ema20 != null) {
            if (price.compareTo(ema20) > 0) {
                bullishScore += 15.0;
            } else if (price.compareTo(ema20) < 0) {
                bearishScore += 15.0;
            }
        }

        if (ema20 != null && ema50 != null) {
            if (ema20.compareTo(ema50) > 0) {
                bullishScore += 15.0;
            } else if (ema20.compareTo(ema50) < 0) {
                bearishScore += 15.0;
            }
        }

        if (ema50 != null && ema200 != null) {
            if (ema50.compareTo(ema200) > 0) {
                bullishScore += 10.0;
            } else if (ema50.compareTo(ema200) < 0) {
                bearishScore += 10.0;
            }
        }

        // 2. RSI 动能区间
        if (snapshot.getRsi14() != null) {
            double rsi = snapshot.getRsi14().doubleValue();
            // 多头动能：健康上升通道 (45~65) 或 极度超卖反弹 (< 25)
            if (rsi >= 45.0 && rsi <= 65.0) {
                bullishScore += 15.0;
            } else if (rsi < 25.0) {
                bullishScore += 15.0;
            }

            // 空头动能：顺势破位下行通道 (35~52) 或 极度超买顶背离/滞涨见顶 (> 75)
            if (rsi >= 35.0 && rsi <= 52.0) {
                bearishScore += 15.0;
            } else if (rsi > 75.0) {
                bearishScore += 15.0;
            }
        }

        // 3. MACD 动能共振
        if (snapshot.getMacdHist() != null && snapshot.getMacdDif() != null && snapshot.getMacdDea() != null) {
            if (snapshot.getMacdHist().compareTo(BigDecimal.ZERO) > 0 && snapshot.getMacdDif().compareTo(snapshot.getMacdDea()) > 0) {
                bullishScore += 15.0;
            } else if (snapshot.getMacdHist().compareTo(BigDecimal.ZERO) < 0 && snapshot.getMacdDif().compareTo(snapshot.getMacdDea()) < 0) {
                bearishScore += 15.0;
            }
        }

        // 4. 24h 涨跌动量
        if (snapshot.getChange24hPct() != null) {
            if (snapshot.getChange24hPct().compareTo(BigDecimal.ZERO) > 0) {
                bullishScore += 5.0;
            } else if (snapshot.getChange24hPct().compareTo(BigDecimal.ZERO) < 0) {
                bearishScore += 5.0;
            }
        }

        // 最终返回单边最强动能得分，无论是多头暴涨还是空头下破，都能平等入选送入大模型研判
        return Math.max(bullishScore, bearishScore);
    }
}
