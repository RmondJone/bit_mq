package com.bitmq.strategy.service;

import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.client.MarketWebSocketClient;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class LivePositionSyncService {

    private static final long SYNC_CACHE_TTL_MS = 1200L;
    private static final long FAILURE_COOLDOWN_MS = 5000L;
    private static final long EXTERNAL_CLOSE_GRACE_SECONDS = 5L;
    private static final int EXTERNAL_CLOSE_MISS_THRESHOLD = 2;

    private final TradingPositionMapper tradingPositionMapper;
    private final PositionPnLCalculator pnlCalculator;
    private final MarketDataService marketDataService;
    private final MarketWebSocketClient marketWebSocketClient;

    private record CachedPositions(List<ExchangePositionInfo> positions, long fetchedAtMs) {
    }

    private record MissState(int count, long lastFetchedAtMs) {
    }

    private final ConcurrentHashMap<String, CachedPositions> cacheByExchange = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> failureCooldownUntilMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastSuccessFetchMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> exchangeFetchLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, MissState> missStates = new ConcurrentHashMap<>();

    /**
     * 开仓或平仓后立即使缓存失效，确保下次读取拿到交易所最新真实持仓
     */
    public void invalidateCache(String exchangeType) {
        if (exchangeType != null) {
            String key = exchangeType.toUpperCase();
            cacheByExchange.remove(key);
            failureCooldownUntilMs.remove(key);
        }
    }

    /**
     * 将实盘交易所真实持仓快照同步到本地活动持仓实体
     *
     * @return positionId -> 保证金模式 (ISOLATED / CROSS)
     */
    public Map<Long, String> syncPositions(ExchangeGateway gateway, List<TradingPosition> dbPositions, boolean persistChanges) {
        if (gateway == null || "PAPER".equalsIgnoreCase(gateway.getExchangeType())
                || dbPositions == null || dbPositions.isEmpty()) {
            return Collections.emptyMap();
        }

        Optional<CachedPositions> liveOpt = fetchCachedSnapshot(gateway);
        if (liveOpt.isEmpty()) {
            return Collections.emptyMap();
        }

        CachedPositions snapshot = liveOpt.get();
        List<ExchangePositionInfo> liveList = snapshot.positions();
        String gatewayExchange = gateway.getExchangeType();
        Map<Long, String> marginModeMap = new HashMap<>();

        for (TradingPosition pos : dbPositions) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus())
                    || "PAPER".equalsIgnoreCase(pos.getExchangeType())) {
                continue;
            }
            if (pos.getExchangeType() != null && gatewayExchange != null
                    && !pos.getExchangeType().equalsIgnoreCase(gatewayExchange)) {
                continue;
            }

            ExchangePositionInfo matched = findMatchingLivePosition(pos, liveList);
            if (matched != null) {
                if (pos.getId() != null) {
                    missStates.remove(pos.getId());
                }
                boolean changed = applyExchangeSnapshot(pos, matched);
                if (pos.getId() != null && matched.getMarginMode() != null) {
                    marginModeMap.put(pos.getId(), matched.getMarginMode());
                }
                if (persistChanges && changed) {
                    tradingPositionMapper.updateById(pos);
                }
            } else if (persistChanges && pos.getId() != null && isPastOpenGracePeriod(pos)) {
                MissState updated = missStates.compute(pos.getId(), (id, prev) -> {
                    if (prev != null && prev.lastFetchedAtMs() == snapshot.fetchedAtMs()) {
                        return prev;
                    }
                    int nextCount = (prev != null ? prev.count() : 0) + 1;
                    return new MissState(nextCount, snapshot.fetchedAtMs());
                });
                if (updated != null && updated.count() >= EXTERNAL_CLOSE_MISS_THRESHOLD) {
                    pos.setStatus("CLOSED");
                    pos.setCloseTime(LocalDateTime.now());
                    tradingPositionMapper.updateById(pos);
                    missStates.remove(pos.getId());
                    log.warn("【实盘持仓对账】交易所 {} 已无 {} ({}) 活动持仓，本地状态同步更新为 CLOSED",
                            gatewayExchange, pos.getSymbol(), pos.getSide());
                }
            }
        }

        return marginModeMap;
    }

    /**
     * 统一组装前端与 WebSocket 推送所需的活动持仓 DTO 列表
     */
    public List<LivePositionResponseDto> buildLivePositionDtos(
            List<TradingPosition> posList,
            StrategyConfig config,
            ExchangeGateway gateway,
            boolean registerMarketWs
    ) {
        if (posList == null || posList.isEmpty()) {
            return Collections.emptyList();
        }

        boolean isPaper = config != null && Integer.valueOf(1).equals(config.getIsPaperMode());
        // 实盘展示层也执行持久化对账，确保策略暂停期间在交易所手工/强平的仓位能及时同步隐藏
        Map<Long, String> marginModeMap = !isPaper
                ? syncPositions(gateway, posList, true)
                : Collections.emptyMap();

        String defaultMarginMode = (config != null && config.getMarginMode() != null && !config.getMarginMode().isBlank())
                ? config.getMarginMode().toUpperCase()
                : "ISOLATED";

        List<LivePositionResponseDto> dtoList = new ArrayList<>(posList.size());
        for (TradingPosition pos : posList) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus())) {
                continue;
            }
            if (registerMarketWs) {
                marketWebSocketClient.registerSymbols(Collections.singletonList(pos.getSymbol()));
            }

            boolean isPosPaper = isPaper || "PAPER".equalsIgnoreCase(pos.getExchangeType());
            PositionPnLCalculator.EvaluationResult eval;

            if (isPosPaper) {
                BigDecimal currentPrice = marketDataService.getCurrentPrice(pos.getSymbol());
                pos.setMarkPrice(currentPrice);
                MarketSnapshot snapshot = marketDataService.getSnapshot(pos.getSymbol());
                BigDecimal fundingRate = (snapshot != null && snapshot.getFundingRate() != null)
                        ? snapshot.getFundingRate()
                        : BigDecimal.ZERO;
                eval = pnlCalculator.evaluatePosition(pos, currentPrice, fundingRate);
            } else {
                if (pos.getMarkPrice() == null || pos.getMarkPrice().compareTo(BigDecimal.ZERO) <= 0) {
                    pos.setMarkPrice(marketDataService.getMarkPrice(pos.getSymbol()));
                }
                eval = pnlCalculator.evaluateLivePosition(pos);
            }

            pos.setUnrealizedPnl(eval.getGrossPnl());
            pos.setUnrealizedPnlPct(eval.getGrossPnlPct());
            pos.setNetUnrealizedPnl(eval.getNetPnl());
            pos.setNetUnrealizedPnlPct(eval.getNetPnlPct());

            String marginMode = pos.getId() != null
                    ? marginModeMap.getOrDefault(pos.getId(), defaultMarginMode)
                    : defaultMarginMode;

            dtoList.add(LivePositionResponseDto.builder()
                    .id(pos.getId())
                    .exchangeType(pos.getExchangeType())
                    .symbol(pos.getSymbol())
                    .side(pos.getSide())
                    .entryPrice(pos.getEntryPrice())
                    .markPrice(pos.getMarkPrice())
                    .quantity(pos.getQuantity())
                    .marginAmount(pos.getMarginAmount())
                    .openFee(eval.getOpenFee())
                    .estimatedCloseFee(eval.getEstimatedCloseFee())
                    .accumulatedFundingFee(eval.getAccumulatedFundingFee())
                    .leverage(pos.getLeverage())
                    .marginMode(marginMode)
                    .liquidationPrice(pos.getLiquidationPrice())
                    .unrealizedPnl(eval.getGrossPnl())
                    .unrealizedPnlPct(eval.getGrossPnlPct())
                    .netUnrealizedPnl(eval.getNetPnl())
                    .netUnrealizedPnlPct(eval.getNetPnlPct())
                    .peakPnlPct(pos.getPeakPnlPct())
                    .highestLadderTier(pos.getHighestLadderTier())
                    .retraceCount(pos.getRetraceCount())
                    .status(pos.getStatus())
                    .openTime(pos.getOpenTime())
                    .openReason(pos.getOpenReason())
                    .llmProvider(pos.getLlmProvider())
                    .confidence(pos.getConfidence())
                    .marketRegime(pos.getMarketRegime())
                    .riskWarning(pos.getRiskWarning())
                    .build());
        }
        return dtoList;
    }

    /**
     * 规范化合约交易对名称 (如 BTC-USDT-SWAP -> BTCUSDT)
     */
    public String normalizeSymbol(String symbol) {
        if (symbol == null) {
            return "";
        }
        String upper = symbol.trim().toUpperCase();
        if (upper.endsWith("-USDT-SWAP")) {
            return upper.substring(0, upper.length() - "-USDT-SWAP".length()) + "USDT";
        }
        if (upper.endsWith("-USDT")) {
            return upper.substring(0, upper.length() - "-USDT".length()) + "USDT";
        }
        return upper.replace("-", "");
    }

    private Optional<CachedPositions> fetchCachedSnapshot(ExchangeGateway gateway) {
        String key = gateway.getExchangeType() != null ? gateway.getExchangeType().toUpperCase() : "LIVE";
        long now = System.currentTimeMillis();
        CachedPositions cached = cacheByExchange.get(key);
        if (cached != null && (now - cached.fetchedAtMs()) < SYNC_CACHE_TTL_MS) {
            return Optional.of(cached);
        }
        Long cooldownUntil = failureCooldownUntilMs.get(key);
        if (cooldownUntil != null && now < cooldownUntil) {
            return Optional.empty();
        }

        Object lock = exchangeFetchLocks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            now = System.currentTimeMillis();
            cached = cacheByExchange.get(key);
            if (cached != null && (now - cached.fetchedAtMs()) < SYNC_CACHE_TTL_MS) {
                return Optional.of(cached);
            }
            cooldownUntil = failureCooldownUntilMs.get(key);
            if (cooldownUntil != null && now < cooldownUntil) {
                return Optional.empty();
            }

            Optional<List<ExchangePositionInfo>> fresh = gateway.fetchAllPositionsSafely();
            if (fresh.isPresent()) {
                long prevTs = lastSuccessFetchMs.getOrDefault(key, 0L);
                long fetchTs = Math.max(System.currentTimeMillis(), prevTs + 1L);
                lastSuccessFetchMs.put(key, fetchTs);
                CachedPositions entry = new CachedPositions(fresh.get(), fetchTs);
                cacheByExchange.put(key, entry);
                failureCooldownUntilMs.remove(key);
                return Optional.of(entry);
            }

            failureCooldownUntilMs.put(key, System.currentTimeMillis() + FAILURE_COOLDOWN_MS);
            return Optional.empty();
        }
    }

    private ExchangePositionInfo findMatchingLivePosition(TradingPosition pos, List<ExchangePositionInfo> liveList) {
        String targetSym = normalizeSymbol(pos.getSymbol());
        String targetSide = pos.getSide() != null ? pos.getSide().toUpperCase() : "";
        for (ExchangePositionInfo info : liveList) {
            String liveSym = normalizeSymbol(info.getSymbol());
            if (targetSym.equalsIgnoreCase(liveSym) && targetSide.equalsIgnoreCase(info.getSide())) {
                return info;
            }
        }
        return null;
    }

    private boolean applyExchangeSnapshot(TradingPosition pos, ExchangePositionInfo live) {
        boolean changed = false;

        if (isPositive(live.getEntryPrice()) && !decimalsEqual(pos.getEntryPrice(), live.getEntryPrice())) {
            pos.setEntryPrice(live.getEntryPrice());
            changed = true;
        }
        if (isPositive(live.getMarkPrice()) && !decimalsEqual(pos.getMarkPrice(), live.getMarkPrice())) {
            pos.setMarkPrice(live.getMarkPrice());
            changed = true;
        }
        if (isPositive(live.getQuantity()) && !decimalsEqual(pos.getQuantity(), live.getQuantity())) {
            pos.setQuantity(live.getQuantity());
            changed = true;
        }
        if (isPositive(live.getMarginAmount()) && !decimalsEqual(pos.getMarginAmount(), live.getMarginAmount())) {
            pos.setMarginAmount(live.getMarginAmount());
            changed = true;
        }
        if (live.getLeverage() != null && live.getLeverage() > 0 && !Objects.equals(pos.getLeverage(), live.getLeverage())) {
            pos.setLeverage(live.getLeverage());
            changed = true;
        }

        BigDecimal liveLiqPx = live.getLiquidationPrice() != null ? live.getLiquidationPrice() : BigDecimal.ZERO;
        if (!decimalsEqual(pos.getLiquidationPrice(), liveLiqPx)) {
            pos.setLiquidationPrice(liveLiqPx);
            changed = true;
        }

        BigDecimal liveUpl = live.getUnrealizedPnl() != null ? live.getUnrealizedPnl() : BigDecimal.ZERO;
        if (!decimalsEqual(pos.getUnrealizedPnl(), liveUpl)) {
            pos.setUnrealizedPnl(liveUpl);
            changed = true;
        }

        BigDecimal liveUplPct = resolveUplPct(live, pos.getMarginAmount(), liveUpl);
        if (!decimalsEqual(pos.getUnrealizedPnlPct(), liveUplPct)) {
            pos.setUnrealizedPnlPct(liveUplPct);
            changed = true;
        }

        PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluateLivePosition(pos);
        if (!decimalsEqual(pos.getNetUnrealizedPnl(), eval.getNetPnl())) {
            pos.setNetUnrealizedPnl(eval.getNetPnl());
            changed = true;
        }
        if (!decimalsEqual(pos.getNetUnrealizedPnlPct(), eval.getNetPnlPct())) {
            pos.setNetUnrealizedPnlPct(eval.getNetPnlPct());
            changed = true;
        }
        return changed;
    }

    private BigDecimal resolveUplPct(ExchangePositionInfo live, BigDecimal marginAmount, BigDecimal liveUpl) {
        if (live.getUnrealizedPnlPct() != null && live.getUnrealizedPnlPct().compareTo(BigDecimal.ZERO) != 0) {
            return live.getUnrealizedPnlPct();
        }
        if (marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0 && liveUpl != null) {
            return liveUpl.divide(marginAmount, 4, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO;
    }

    private boolean isPastOpenGracePeriod(TradingPosition pos) {
        if (pos.getOpenTime() == null) {
            return true;
        }
        return pos.getOpenTime().plusSeconds(EXTERNAL_CLOSE_GRACE_SECONDS).isBefore(LocalDateTime.now());
    }

    private boolean isPositive(BigDecimal val) {
        return val != null && val.compareTo(BigDecimal.ZERO) > 0;
    }

    private boolean decimalsEqual(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }
}
