package com.bitmq.strategy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangeAlgoOrderInfo;
import com.bitmq.exchange.model.ExchangeOrderHistoryItem;
import com.bitmq.exchange.model.ExchangePositionHistoryItem;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.client.MarketWebSocketClient;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.scanner.CandidateCoinScanner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
public class LivePositionSyncService {

    private static final long SYNC_CACHE_TTL_MS = 1200L;
    private static final long ALGO_CACHE_TTL_MS = 3000L;
    private static final long FAILURE_COOLDOWN_MS = 5000L;
    private static final long EXTERNAL_CLOSE_GRACE_SECONDS = 5L;
    private static final int EXTERNAL_CLOSE_MISS_THRESHOLD = 2;
    // 本地记录与交易所持仓开仓时间相差在此范围内才认定为「同一笔仓位被误关」，否则按新仓建档
    private static final long SAME_POSITION_MAX_OPEN_TIME_DIFF_SECONDS = 120L;

    private final TradingPositionMapper tradingPositionMapper;
    private final PositionPnLCalculator pnlCalculator;
    private final MarketDataService marketDataService;
    private final MarketWebSocketClient marketWebSocketClient;
    private final TradeOrderMapper tradeOrderMapper;
    private final CandidateCoinScanner coinScanner;
    private final ExchangeOrderSyncService exchangeOrderSyncService;

    @Autowired
    public LivePositionSyncService(
            TradingPositionMapper tradingPositionMapper,
            PositionPnLCalculator pnlCalculator,
            MarketDataService marketDataService,
            MarketWebSocketClient marketWebSocketClient,
            TradeOrderMapper tradeOrderMapper,
            CandidateCoinScanner coinScanner,
            ExchangeOrderSyncService exchangeOrderSyncService
    ) {
        this.tradingPositionMapper = tradingPositionMapper;
        this.pnlCalculator = pnlCalculator;
        this.marketDataService = marketDataService;
        this.marketWebSocketClient = marketWebSocketClient;
        this.tradeOrderMapper = tradeOrderMapper;
        this.coinScanner = coinScanner;
        this.exchangeOrderSyncService = exchangeOrderSyncService;
    }

    public LivePositionSyncService(
            TradingPositionMapper tradingPositionMapper,
            PositionPnLCalculator pnlCalculator,
            MarketDataService marketDataService,
            MarketWebSocketClient marketWebSocketClient
    ) {
        this(tradingPositionMapper, pnlCalculator, marketDataService, marketWebSocketClient, null, null, null);
    }

    private record CachedPositions(List<ExchangePositionInfo> positions, long fetchedAtMs) {
    }

    private record CachedAlgoOrders(List<ExchangeAlgoOrderInfo> orders, long fetchedAtMs) {
    }

    private record MissState(int count, long lastFetchedAtMs) {
    }

    private final ConcurrentHashMap<String, CachedPositions> cacheByExchange = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedAlgoOrders> algoCacheByExchange = new ConcurrentHashMap<>();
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
            algoCacheByExchange.remove(key);
            failureCooldownUntilMs.remove(key);
        }
    }

    /**
     * 获取指定交易所最近一次成功同步持仓快照的时间戳 (用于避免 1.2s 缓存内对同一快照重复计入回落次数)
     */
    public long getLastSnapshotFetchedAtMs(ExchangeGateway gateway) {
        if (gateway == null) {
            return 0L;
        }
        String key = gateway.getExchangeType() != null ? gateway.getExchangeType().toUpperCase() : "LIVE";
        CachedPositions cached = cacheByExchange.get(key);
        return cached != null ? cached.fetchedAtMs() : 0L;
    }

    /**
     * 双向对账同步：
     * 1) 将实盘交易所真实持仓快照及活动止损委托同步到本地活动持仓实体；
     * 2) 交易所已消失的本地持仓核实成交或作废后更新状态；
     * 3) 交易所实际存在但本地缺失/误闭仓的持仓自动恢复或补录至本地并纳入监控。
     *
     * @return positionId -> 保证金模式 (ISOLATED / CROSS)
     */
    public Map<Long, String> syncPositions(ExchangeGateway gateway, List<TradingPosition> dbPositions, boolean persistChanges) {
        if (gateway == null || dbPositions == null) {
            return Collections.emptyMap();
        }

        Optional<CachedPositions> liveOpt = fetchCachedSnapshot(gateway);
        if (liveOpt.isEmpty()) {
            return Collections.emptyMap();
        }

        CachedPositions snapshot = liveOpt.get();
        List<ExchangePositionInfo> liveList = snapshot.positions();
        Optional<List<ExchangeAlgoOrderInfo>> activeSlOpt = fetchCachedAlgoOrders(gateway);
        String gatewayExchange = gateway.getExchangeType();
        Map<Long, String> marginModeMap = new HashMap<>();
        List<ExchangePositionInfo> matchedLiveList = new ArrayList<>();

        for (TradingPosition pos : dbPositions) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus())) {
                continue;
            }
            if (pos.getExchangeType() != null && gatewayExchange != null
                    && !pos.getExchangeType().equalsIgnoreCase(gatewayExchange)) {
                continue;
            }

            ExchangePositionInfo matched = findMatchingLivePosition(pos, liveList);
            if (matched != null) {
                matchedLiveList.add(matched);
                if (pos.getId() != null) {
                    missStates.remove(pos.getId());
                }
                boolean changed = applyExchangeSnapshot(pos, matched);
                if (activeSlOpt.isPresent()) {
                    changed |= applyExchangeStopLossSnapshot(pos, activeSlOpt.get());
                }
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
                if (updated != null && updated.count() >= EXTERNAL_CLOSE_MISS_THRESHOLD
                        && missStates.remove(pos.getId()) != null) {
                    handleMissingExchangePosition(gateway, pos);
                }
            }
        }

        // 反向对账：将交易所实际持有但本地遗漏/误关的仓位自动恢复或补录
        if (persistChanges && !liveList.isEmpty()) {
            for (ExchangePositionInfo live : liveList) {
                if (matchedLiveList.contains(live)) {
                    continue;
                }
                TradingPosition restoredOrCreated = restoreOrCreateMissingLocalPosition(gatewayExchange, live, activeSlOpt.orElse(null));
                if (restoredOrCreated != null) {
                    dbPositions.add(restoredOrCreated);
                    if (restoredOrCreated.getId() != null && live.getMarginMode() != null) {
                        marginModeMap.put(restoredOrCreated.getId(), live.getMarginMode());
                    }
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
        List<TradingPosition> mutableList = posList != null ? new ArrayList<>(posList) : new ArrayList<>();

        // 实盘展示层也执行双向持久化对账，确保面板仓位与交易所 100% 同步一致
        Map<Long, String> marginModeMap = syncPositions(gateway, mutableList, true);
        if (mutableList.isEmpty()) {
            return Collections.emptyList();
        }

        String defaultMarginMode = (config != null && config.getMarginMode() != null && !config.getMarginMode().isBlank())
                ? config.getMarginMode().toUpperCase()
                : "ISOLATED";

        List<LivePositionResponseDto> dtoList = new ArrayList<>(mutableList.size());
        for (TradingPosition pos : mutableList) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus())) {
                continue;
            }
            if (registerMarketWs) {
                marketWebSocketClient.registerSymbols(Collections.singletonList(pos.getSymbol()));
            }

            if (pos.getMarkPrice() == null || pos.getMarkPrice().compareTo(BigDecimal.ZERO) <= 0) {
                pos.setMarkPrice(marketDataService.getMarkPrice(pos.getSymbol()));
            }
            PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluateLivePosition(pos);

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
                    .stopLossPrice(pos.getStopLossPrice())
                    .stopLossOrderId(pos.getStopLossOrderId())
                    .exchangeSlSynced(Integer.valueOf(1).equals(pos.getExchangeSlSynced()))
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

    private Optional<List<ExchangeAlgoOrderInfo>> fetchCachedAlgoOrders(ExchangeGateway gateway) {
        String key = gateway.getExchangeType() != null ? gateway.getExchangeType().toUpperCase() : "LIVE";
        long now = System.currentTimeMillis();
        CachedAlgoOrders cached = algoCacheByExchange.get(key);
        if (cached != null && (now - cached.fetchedAtMs()) < ALGO_CACHE_TTL_MS) {
            return Optional.of(cached.orders());
        }
        Optional<List<ExchangeAlgoOrderInfo>> fresh = gateway.fetchActiveStopLossOrders();
        fresh.ifPresent(list -> algoCacheByExchange.put(key, new CachedAlgoOrders(list, System.currentTimeMillis())));
        return fresh;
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

    private boolean applyExchangeStopLossSnapshot(TradingPosition pos, List<ExchangeAlgoOrderInfo> activeOrders) {
        String targetSym = normalizeSymbol(pos.getSymbol());
        String targetSide = pos.getSide() != null ? pos.getSide().toUpperCase() : "";
        ExchangeAlgoOrderInfo matched = null;
        for (ExchangeAlgoOrderInfo info : activeOrders) {
            if (targetSym.equalsIgnoreCase(normalizeSymbol(info.getSymbol()))
                    && targetSide.equalsIgnoreCase(info.getPositionSide())) {
                matched = info;
                break;
            }
        }
        boolean changed = false;
        if (matched != null && isPositive(matched.getStopLossPrice())) {
            if (!decimalsEqual(pos.getStopLossPrice(), matched.getStopLossPrice())) {
                pos.setStopLossPrice(matched.getStopLossPrice());
                changed = true;
            }
            if (!isEmpty(matched.getAlgoId()) && !Objects.equals(pos.getStopLossOrderId(), matched.getAlgoId())) {
                pos.setStopLossOrderId(matched.getAlgoId());
                changed = true;
            }
            if (!Integer.valueOf(1).equals(pos.getExchangeSlSynced())) {
                pos.setExchangeSlSynced(1);
                changed = true;
            }
        } else if (Integer.valueOf(1).equals(pos.getExchangeSlSynced())) {
            pos.setExchangeSlSynced(0);
            pos.setStopLossOrderId(null);
            changed = true;
        }
        return changed;
    }

    private TradingPosition restoreOrCreateMissingLocalPosition(
            String gatewayExchange,
            ExchangePositionInfo live,
            List<ExchangeAlgoOrderInfo> activeSlOrders
    ) {
        String normSymbol = normalizeSymbol(live.getSymbol());
        String side = live.getSide() != null ? live.getSide().toUpperCase() : "LONG";

        // 避免并发重复创建
        TradingPosition existingOpen = tradingPositionMapper.selectOne(
                new LambdaQueryWrapper<TradingPosition>()
                        .eq(TradingPosition::getStatus, "OPEN")
                        .eq(TradingPosition::getSymbol, normSymbol)
                        .eq(TradingPosition::getSide, side)
                        .last("LIMIT 1")
        );
        if (existingOpen != null) {
            return null;
        }

        // 优先查找最近 24 小时内是否存在因卡单等原因误标的 CLOSED 记录，如存在则恢复以保留原始 LLM 溯源
        LocalDateTime cutoff = LocalDateTime.now().minusHours(24);
        TradingPosition recentClosed = tradingPositionMapper.selectOne(
                new LambdaQueryWrapper<TradingPosition>()
                        .eq(TradingPosition::getSymbol, normSymbol)
                        .eq(TradingPosition::getSide, side)
                        .eq(TradingPosition::getStatus, "CLOSED")
                        .ge(TradingPosition::getOpenTime, cutoff)
                        .orderByDesc(TradingPosition::getId)
                        .last("LIMIT 1")
        );

        TradingPosition target;
        boolean canRestoreClosed = recentClosed != null
                && isSameExchangePosition(recentClosed, live)
                && isRecentFalseClose(recentClosed, gatewayExchange);
        if (canRestoreClosed) {
            recentClosed.setStatus("OPEN");
            recentClosed.setCloseTime(null);
            // 仅当确认为同一笔仓位被误关时才恢复记录，且必须重置峰值/阶梯等风控状态，
            // 否则旧仓位的历史峰值会让提前保本规则在新仓位上立刻误触发平仓
            resetRiskStateForRestoredPosition(recentClosed);
            applyExchangeSnapshot(recentClosed, live);
            if (isPositive(recentClosed.getEntryPrice()) && isPositive(recentClosed.getQuantity())) {
                recentClosed.setOpenFee(pnlCalculator.calculateTakerFee(
                        recentClosed.getEntryPrice(), recentClosed.getQuantity()));
            }
            if (activeSlOrders != null) {
                applyExchangeStopLossSnapshot(recentClosed, activeSlOrders);
            }
            tradingPositionMapper.updateById(recentClosed);
            target = recentClosed;
            log.warn("【实盘双向对账】检测到交易所 {} {} ({}) 仍处于真实持仓，已自动恢复本地误关持仓 id={} 并重置峰值风控状态",
                    gatewayExchange, normSymbol, side, recentClosed.getId());
        } else {
            TradingPosition newPos = new TradingPosition();
            newPos.setExchangeType(gatewayExchange != null ? gatewayExchange : live.getExchangeType());
            newPos.setSymbol(normSymbol);
            newPos.setSide(side);
            newPos.setEntryPrice(isPositive(live.getEntryPrice()) ? live.getEntryPrice() : live.getMarkPrice());
            newPos.setMarkPrice(isPositive(live.getMarkPrice()) ? live.getMarkPrice() : newPos.getEntryPrice());
            newPos.setQuantity(live.getQuantity());
            newPos.setMarginAmount(live.getMarginAmount());
            BigDecimal estOpenFee = pnlCalculator.calculateTakerFee(newPos.getEntryPrice(), newPos.getQuantity());
            newPos.setOpenFee(estOpenFee);
            newPos.setAccumulatedFundingFee(BigDecimal.ZERO);
            newPos.setLastFundingTime(LocalDateTime.now(ZoneOffset.UTC));
            newPos.setLeverage(live.getLeverage() != null && live.getLeverage() > 0 ? live.getLeverage() : 5);
            newPos.setPeakPnlPct(BigDecimal.ZERO);
            newPos.setHighestLadderTier(BigDecimal.ZERO);
            newPos.setRetraceCount(0);
            newPos.setStatus("OPEN");
            newPos.setOpenReason("从交易所实时持仓对账同步纳入监控");
            newPos.setOpenTime(LocalDateTime.now());
            newPos.setCreateTime(LocalDateTime.now());
            applyExchangeSnapshot(newPos, live);
            if (activeSlOrders != null) {
                applyExchangeStopLossSnapshot(newPos, activeSlOrders);
            }
            tradingPositionMapper.insert(newPos);
            target = newPos;
            log.warn("【实盘双向对账】发现交易所 {} 存在未托管持仓 {} ({}) qty={}, 已同步建档 id={} 并纳入风控监控",
                    gatewayExchange, normSymbol, side, live.getQuantity(), newPos.getId());
        }
        return target;
    }

    /**
     * 仅当本地记录与交易所持仓的开仓时间足够接近时，才认定为「同一笔仓位被本地误关」。
     * 时间不一致说明是本地漏记的新开仓，必须新建记录，绝不能复用旧仓位的峰值/阶梯状态。
     */
    private boolean isSameExchangePosition(TradingPosition local, ExchangePositionInfo live) {
        if (local == null || live == null || local.getOpenTime() == null || live.getOpenTime() == null) {
            return false;
        }
        long diffSeconds = Math.abs(Duration.between(local.getOpenTime(), live.getOpenTime()).getSeconds());
        return diffSeconds <= SAME_POSITION_MAX_OPEN_TIME_DIFF_SECONDS;
    }

    /**
     * 恢复被误关持仓时重置全部峰值/阶梯风控状态，避免旧仓位历史峰值污染新持仓
     */
    private void resetRiskStateForRestoredPosition(TradingPosition pos) {
        pos.setPeakPnlPct(BigDecimal.ZERO);
        pos.setHighestLadderTier(BigDecimal.ZERO);
        pos.setRetraceCount(0);
        pos.setUnrealizedPnl(BigDecimal.ZERO);
        pos.setUnrealizedPnlPct(BigDecimal.ZERO);
        pos.setNetUnrealizedPnl(BigDecimal.ZERO);
        pos.setNetUnrealizedPnlPct(BigDecimal.ZERO);
    }

    private boolean isRecentFalseClose(TradingPosition closedPos, String exchangeType) {
        if (closedPos.getCloseTime() == null) {
            return true;
        }
        // 平仓时间超过 24 小时的历史记录不再具备恢复价值
        if (Duration.between(closedPos.getCloseTime(), LocalDateTime.now()).abs().toHours() > 24) {
            return false;
        }
        if (tradeOrderMapper == null) {
            return true;
        }
        TradeOrder latestCloseOrder = tradeOrderMapper.selectOne(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getSymbol, closedPos.getSymbol())
                        .eq(TradeOrder::getPositionSide, closedPos.getSide())
                        .eq(TradeOrder::getAction, "CLOSE")
                        .ge(TradeOrder::getCreateTime, closedPos.getOpenTime() != null ? closedPos.getOpenTime() : closedPos.getCloseTime().minusHours(12))
                        .orderByDesc(TradeOrder::getId)
                        .last("LIMIT 1")
        );
        // 只有平仓单被撤单/未成交才属于误关；存在真实成交的平仓单说明交易所持仓是之后重新开的，
        // 不能再把这条历史平仓单改写为 CANCELED，更不能复用它承载新仓位的风控状态
        if (latestCloseOrder == null) {
            return true;
        }
        return "CANCELED".equalsIgnoreCase(latestCloseOrder.getStatus());
    }

    private void handleMissingExchangePosition(ExchangeGateway gateway, TradingPosition pos) {
        if (exchangeOrderSyncService != null) {
            exchangeOrderSyncService.syncOrdersIfNeeded(gateway, true);
        }

        // 检查该持仓的开仓单是否在交易所根本未成交（如挂单被撤或 live）
        if (tradeOrderMapper != null) {
            TradeOrder openOrder = findRelatedOpenOrder(pos);
            if (openOrder != null && "CANCELED".equalsIgnoreCase(openOrder.getStatus())) {
                pos.setStatus("CANCELED");
                pos.setCloseTime(LocalDateTime.now());
                tradingPositionMapper.updateById(pos);
                log.warn("【实盘持仓对账】{} ({}) 开仓单在交易所未实际成交，本地持仓作废为 CANCELED (不写入假平仓)",
                        pos.getSymbol(), pos.getSide());
                return;
            }
        }

        pos.setStatus("CLOSED");
        pos.setCloseTime(LocalDateTime.now());
        tradingPositionMapper.updateById(pos);
        recordExternalOrStopLossClose(gateway, pos);
        log.warn("【实盘持仓对账】交易所 {} 已无 {} ({}) 活动持仓，本地状态同步更新为 CLOSED",
                gateway.getExchangeType(), pos.getSymbol(), pos.getSide());
    }

    private TradeOrder findRelatedOpenOrder(TradingPosition pos) {
        if (tradeOrderMapper == null || pos.getSymbol() == null) {
            return null;
        }
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getSymbol, pos.getSymbol())
                .eq(TradeOrder::getPositionSide, pos.getSide())
                .eq(TradeOrder::getAction, "OPEN");
        if (pos.getOpenTime() != null) {
            wrapper.ge(TradeOrder::getCreateTime, pos.getOpenTime().minusMinutes(1));
        }
        return tradeOrderMapper.selectOne(wrapper.orderByDesc(TradeOrder::getId).last("LIMIT 1"));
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

    private void recordExternalOrStopLossClose(ExchangeGateway gateway, TradingPosition pos) {
        if (tradeOrderMapper == null) {
            return;
        }
        try {
            LambdaQueryWrapper<TradeOrder> dupCheck = new LambdaQueryWrapper<TradeOrder>()
                    .eq(TradeOrder::getSymbol, pos.getSymbol())
                    .eq(TradeOrder::getPositionSide, pos.getSide())
                    .eq(TradeOrder::getAction, "CLOSE")
                    .ne(TradeOrder::getStatus, "CANCELED");
            if (pos.getOpenTime() != null) {
                dupCheck.ge(TradeOrder::getCreateTime, pos.getOpenTime().minusMinutes(1));
            }
            Long existingCloseCount = tradeOrderMapper.selectCount(dupCheck);
            if (existingCloseCount != null && existingCloseCount > 0) {
                return;
            }

            // 优先使用交易所真实历史仓位/订单数据
            ExchangePositionHistoryItem exPosHist = findRecentExchangePosHistory(gateway, pos);
            ExchangeOrderHistoryItem exCloseOrder = findRecentExchangeCloseOrder(gateway, pos);

            BigDecimal latestMark = marketDataService != null ? marketDataService.getMarkPrice(pos.getSymbol()) : null;
            BigDecimal closePrice = (exPosHist != null && isPositive(exPosHist.getCloseAvgPrice()))
                    ? exPosHist.getCloseAvgPrice()
                    : ((exCloseOrder != null && isPositive(exCloseOrder.getAvgPrice()))
                        ? exCloseOrder.getAvgPrice()
                        : (isPositive(latestMark) ? latestMark
                            : (isPositive(pos.getMarkPrice()) ? pos.getMarkPrice()
                                : (isPositive(pos.getStopLossPrice()) ? pos.getStopLossPrice() : pos.getEntryPrice()))));

            boolean triggeredExchangeStopLoss = isExchangeStopLossTriggered(pos, closePrice);
            if (coinScanner != null && pos.getSymbol() != null) {
                long cooldownMs = triggeredExchangeStopLoss ? 60 * 60 * 1000L : 15 * 60 * 1000L;
                String cooldownReason = triggeredExchangeStopLoss ? "触发交易所止损平仓(冷却60分钟)" : "交易所外部平仓";
                coinScanner.putCooldown(pos.getSymbol(), cooldownMs, cooldownReason);
            }

            BigDecimal qty = (exPosHist != null && isPositive(exPosHist.getCloseQuantity()))
                    ? exPosHist.getCloseQuantity()
                    : (pos.getQuantity() != null ? pos.getQuantity() : BigDecimal.ZERO);
            BigDecimal entryPrice = (exPosHist != null && isPositive(exPosHist.getOpenAvgPrice()))
                    ? exPosHist.getOpenAvgPrice()
                    : pos.getEntryPrice();
            BigDecimal grossPnl = (exPosHist != null && exPosHist.getGrossPnl() != null)
                    ? exPosHist.getGrossPnl()
                    : pnlCalculator.calculateGrossPnl(pos.getSide(), entryPrice, closePrice, qty);
            BigDecimal marginAmount = pos.getMarginAmount();
            BigDecimal grossPnlPct = (marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0)
                    ? grossPnl.divide(marginAmount, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            BigDecimal openFee = pos.getOpenFee() != null ? pos.getOpenFee() : BigDecimal.ZERO;
            BigDecimal totalFee = (exPosHist != null && exPosHist.getTotalFee() != null)
                    ? exPosHist.getTotalFee()
                    : openFee.add(pnlCalculator.calculateTakerFee(closePrice, qty));
            BigDecimal accumulatedFunding = (exPosHist != null && exPosHist.getFundingFee() != null)
                    ? exPosHist.getFundingFee()
                    : (pos.getAccumulatedFundingFee() != null ? pos.getAccumulatedFundingFee() : BigDecimal.ZERO);
            BigDecimal netRealizedPnl = (exPosHist != null && exPosHist.getNetRealizedPnl() != null)
                    ? exPosHist.getNetRealizedPnl()
                    : grossPnl.subtract(totalFee).subtract(accumulatedFunding).setScale(4, RoundingMode.HALF_UP);
            // 交易所 pnlRatio 为毛盈亏比例(未扣手续费/资金费)，净收益率必须按净盈亏/保证金计算，避免历史订单显示偏小
            BigDecimal netRealizedPnlPct = (marginAmount != null && marginAmount.compareTo(BigDecimal.ZERO) > 0)
                    ? netRealizedPnl.divide(marginAmount, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            String resolvedOrderId = (exCloseOrder != null && !isEmpty(exCloseOrder.getOrderId()))
                    ? exCloseOrder.getOrderId()
                    : (!isEmpty(pos.getStopLossOrderId()) && triggeredExchangeStopLoss
                        ? pos.getStopLossOrderId()
                        : "EX_" + System.currentTimeMillis());

            TradeOrder closeOrder = new TradeOrder();
            closeOrder.setExchangeType(pos.getExchangeType());
            closeOrder.setSymbol(pos.getSymbol());
            closeOrder.setOrderId(resolvedOrderId);
            closeOrder.setClientOrderId(exCloseOrder != null && !isEmpty(exCloseOrder.getClientOrderId())
                    ? exCloseOrder.getClientOrderId()
                    : "SYNC_CLS_" + (pos.getId() != null ? pos.getId() : System.currentTimeMillis()));
            closeOrder.setSide("LONG".equalsIgnoreCase(pos.getSide()) ? "SELL" : "BUY");
            closeOrder.setPositionSide(pos.getSide());
            closeOrder.setAction("CLOSE");
            closeOrder.setOrderType(triggeredExchangeStopLoss ? "STOP_MARKET" : "MARKET");
            closeOrder.setEntryPrice(entryPrice);
            closeOrder.setPrice(closePrice != null ? closePrice : BigDecimal.ZERO);
            closeOrder.setQuantity(qty);
            closeOrder.setFee(totalFee);
            closeOrder.setFundingFee(accumulatedFunding);
            closeOrder.setRealizedPnl(grossPnl);
            closeOrder.setRealizedPnlPct(grossPnlPct);
            closeOrder.setNetRealizedPnl(netRealizedPnl);
            closeOrder.setNetRealizedPnlPct(netRealizedPnlPct);
            closeOrder.setTriggerReason(triggeredExchangeStopLoss ? "EXCHANGE_STOP_LOSS" : "EXCHANGE_EXTERNAL_CLOSE");
            closeOrder.setStatus("FILLED");
            closeOrder.setCreateTime(exPosHist != null && exPosHist.getCloseTime() != null
                    ? exPosHist.getCloseTime()
                    : (exCloseOrder != null && exCloseOrder.getUpdateTime() != null
                        ? exCloseOrder.getUpdateTime()
                        : LocalDateTime.now()));
            tradeOrderMapper.insert(closeOrder);
        } catch (Exception e) {
            log.warn("【实盘持仓对账】写入外部/止损平仓流水异常: symbol={}, err={}", pos.getSymbol(), e.getMessage());
        }
    }

    private ExchangePositionHistoryItem findRecentExchangePosHistory(ExchangeGateway gateway, TradingPosition pos) {
        if (gateway == null || pos.getSymbol() == null) {
            return null;
        }
        List<ExchangePositionHistoryItem> list = gateway.fetchRecentPositionHistory(20).orElse(List.of());
        for (ExchangePositionHistoryItem item : list) {
            if (normalizeSymbol(pos.getSymbol()).equalsIgnoreCase(normalizeSymbol(item.getSymbol()))
                    && pos.getSide() != null && pos.getSide().equalsIgnoreCase(item.getSide())) {
                if (pos.getOpenTime() == null || item.getCloseTime() == null
                        || !item.getCloseTime().isBefore(pos.getOpenTime().minusMinutes(1))) {
                    return item;
                }
            }
        }
        return null;
    }

    private ExchangeOrderHistoryItem findRecentExchangeCloseOrder(ExchangeGateway gateway, TradingPosition pos) {
        if (gateway == null || pos.getSymbol() == null) {
            return null;
        }
        String closeSide = "LONG".equalsIgnoreCase(pos.getSide()) ? "SELL" : "BUY";
        List<ExchangeOrderHistoryItem> list = gateway.fetchRecentOrderHistory(20).orElse(List.of());
        for (ExchangeOrderHistoryItem item : list) {
            if ("FILLED".equalsIgnoreCase(item.getStatus())
                    && normalizeSymbol(pos.getSymbol()).equalsIgnoreCase(normalizeSymbol(item.getSymbol()))
                    && closeSide.equalsIgnoreCase(item.getSide())) {
                if (pos.getOpenTime() == null || item.getUpdateTime() == null
                        || !item.getUpdateTime().isBefore(pos.getOpenTime().minusMinutes(1))) {
                    return item;
                }
            }
        }
        return null;
    }

    private boolean isExchangeStopLossTriggered(TradingPosition pos, BigDecimal closePrice) {
        if (!Integer.valueOf(1).equals(pos.getExchangeSlSynced()) || !isPositive(pos.getStopLossPrice())) {
            return false;
        }
        if (closePrice != null && closePrice.compareTo(BigDecimal.ZERO) > 0) {
            boolean isLong = "LONG".equalsIgnoreCase(pos.getSide());
            BigDecimal tolerance = new BigDecimal("0.004");
            if (isLong && closePrice.compareTo(pos.getStopLossPrice().multiply(BigDecimal.ONE.add(tolerance))) <= 0) {
                return true;
            }
            if (!isLong && closePrice.compareTo(pos.getStopLossPrice().multiply(BigDecimal.ONE.subtract(tolerance))) >= 0) {
                return true;
            }
        }
        return pos.getNetUnrealizedPnlPct() != null
                && pos.getNetUnrealizedPnlPct().compareTo(new BigDecimal("-0.0400")) <= 0;
    }

    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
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
