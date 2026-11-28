package com.bitmq.strategy.engine;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.ResultCode;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.bitmq.strategy.rule.LadderRetraceProfitRule;
import com.bitmq.strategy.scanner.CandidateCoinScanner;
import com.bitmq.strategy.service.LivePositionSyncService;
import com.bitmq.strategy.statemachine.StrategyState;
import com.bitmq.market.client.MarketWebSocketClient;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class QuantStrategyEngine {

    private final StrategyConfigMapper strategyConfigMapper;
    private final TradingPositionMapper tradingPositionMapper;
    private final TradeOrderMapper tradeOrderMapper;

    private final ExchangeGatewayFactory gatewayFactory;
    private final MarketDataService marketDataService;
    private final LadderRetraceProfitRule ladderRule;
    private final HardStopLossRule hardStopLossRule;
    private final BlackSwanRiskGuard riskGuard;
    private final CandidateCoinScanner coinScanner;
    private final QuantBrainService quantBrainService;
    private final PositionPnLCalculator pnlCalculator;
    private final MarketWebSocketClient marketWebSocketClient;
    private final LivePositionSyncService livePositionSyncService;

    private static final long GLOBAL_OPEN_MIN_INTERVAL_MS = 120_000L; // 两次开仓最小间隔 2 分钟，防止同向扎堆
    private static final int MAX_SAME_SIDE_POSITIONS = 2; // 同一多/空方向最多同时持有 2 仓，控制相关性风险
    private static final long STOP_LOSS_COOLDOWN_MS = 60 * 60 * 1000L; // 止损后冷却 60 分钟
    private static final long TAKE_PROFIT_COOLDOWN_MS = 15 * 60 * 1000L; // 止盈/保本后冷却 15 分钟
    private static final long HOLD_OR_INTERCEPT_COOLDOWN_MS = 3 * 60 * 1000L; // 观望/门禁拦截冷却 3 分钟
    private static final long DYNAMIC_EXIT_COOLDOWN_MS = 30 * 60 * 1000L; // AI 趋势反转主动平仓冷却 30 分钟
    private static final long EXIT_REVIEW_INTERVAL_MS = 15 * 60 * 1000L; // 持仓期动态退出检查间隔 15 分钟

    private final AtomicReference<StrategyState> currentState = new AtomicReference<>(StrategyState.IDLE);
    private volatile long lastTradeScanTime = 0L;
    private volatile long lastSuccessfulOpenTimeMs = 0L;
    private volatile LocalDate circuitBreakerTrippedDate = null;
    private final ConcurrentHashMap<Long, Long> lastPositionExitReviewMs = new ConcurrentHashMap<>();

    @Getter
    @AllArgsConstructor
    public static class TodayPnlStats {
        private final BigDecimal todayPnl;
        private final BigDecimal todayPnlPct;
    }

    private volatile TodayPnlStats cachedTodayPnlStats = new TodayPnlStats(BigDecimal.ZERO, BigDecimal.ZERO);
    private volatile long lastTodayPnlCalcTime = 0L;

    public TodayPnlStats calculateTodayPnl(BigDecimal totalBalance) {
        long now = System.currentTimeMillis();
        // 缓存2秒，避免500ms的WebSocket tick高频扫库
        if (now - lastTodayPnlCalcTime < 2000L && cachedTodayPnlStats != null) {
            return cachedTodayPnlStats;
        }
        return forceRefreshTodayPnl(totalBalance);
    }

    public synchronized TodayPnlStats forceRefreshTodayPnl(BigDecimal totalBalance) {
        LocalDateTime startOfDay = LocalDateTime.of(LocalDate.now(), LocalTime.MIN);
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getAction, "CLOSE")
                .ge(TradeOrder::getCreateTime, startOfDay);
        List<TradeOrder> todayOrders = tradeOrderMapper.selectList(wrapper);

        BigDecimal todayPnl = BigDecimal.ZERO;
        for (TradeOrder order : todayOrders) {
            BigDecimal effectivePnl = order.getNetRealizedPnl() != null ? order.getNetRealizedPnl() : order.getRealizedPnl();
            if (effectivePnl != null) {
                todayPnl = todayPnl.add(effectivePnl);
            }
        }

        BigDecimal todayPnlPct = BigDecimal.ZERO;
        if (totalBalance != null && totalBalance.compareTo(BigDecimal.ZERO) > 0) {
            todayPnlPct = todayPnl.divide(totalBalance, 4, RoundingMode.HALF_UP);
        }

        cachedTodayPnlStats = new TodayPnlStats(todayPnl, todayPnlPct);
        lastTodayPnlCalcTime = System.currentTimeMillis();
        return cachedTodayPnlStats;
    }

    public StrategyState getCurrentState() {
        return currentState.get();
    }

    public synchronized void startStrategy() {
        getOrCreateConfig();
        strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, 1L)
                .set(StrategyConfig::getStatus, "RUNNING")
                .set(StrategyConfig::getCircuitBreakerActive, 0));
        StrategyConfig config = getOrCreateConfig();
        lastTradeScanTime = 0L;
        circuitBreakerTrippedDate = null;
        currentState.set(StrategyState.SCANNING);
        if (config.getTargetSymbols() != null && !config.getTargetSymbols().trim().isEmpty()) {
            marketWebSocketClient.registerSymbols(Arrays.asList(config.getTargetSymbols().split(",")));
        }
        log.info("【策略引擎】BitQuant 合约量化策略已成功启动!");
    }

    public synchronized void stopStrategy() {
        getOrCreateConfig();
        strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, 1L)
                .set(StrategyConfig::getStatus, "STOPPED"));
        currentState.set(StrategyState.STOPPED);
        log.info("【策略引擎】BitQuant 合约量化策略已暂停/停止");
    }

    public synchronized void emergencyKillSwitch() {
        log.warn("【紧急急停 (Kill Switch)】触发全市场紧急一键清仓!");
        stopStrategy();
        currentState.set(StrategyState.EMERGENCY_CLOSING);

        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        List<TradingPosition> activePositions = tradingPositionMapper.selectList(posWrapper);

        for (TradingPosition pos : activePositions) {
            closePosition(pos, "MANUAL_KILL_SWITCH");
        }
        currentState.set(StrategyState.STOPPED);
    }

    public synchronized void closePositionManually(String symbol) {
        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getSymbol, symbol)
                .eq(TradingPosition::getStatus, "OPEN");
        TradingPosition pos = tradingPositionMapper.selectOne(posWrapper.last("LIMIT 1"));
        if (pos != null) {
            closePosition(pos, "MANUAL_CLOSE");
        }
    }

    @Scheduled(fixedRate = 1000)
    public void strategyTickLoop() {
        StrategyConfig config = getOrCreateConfig();
        if (!"RUNNING".equalsIgnoreCase(config.getStatus())) {
            return;
        }

        ExchangeGateway gateway = gatewayFactory.getLiveGateway();

        // 1. 查询当前全部活动实盘持仓
        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        List<TradingPosition> activePositions = tradingPositionMapper.selectList(posWrapper);

        // 1.5 同步交易所真实持仓快照（开仓均价、标记价格、占用保证金、强平价、未实现盈亏）
        if (activePositions != null && !activePositions.isEmpty()) {
            livePositionSyncService.syncPositions(gateway, activePositions, true);
            activePositions = activePositions.stream()
                    .filter(p -> "OPEN".equalsIgnoreCase(p.getStatus()))
                    .collect(Collectors.toList());
        }

        // 2. 遍历监控所有活动持仓（止损、移动止盈、资金费率结算）
        if (activePositions != null && !activePositions.isEmpty()) {
            for (TradingPosition pos : activePositions) {
                monitorActivePosition(pos, gateway, config);
            }
            activePositions = activePositions.stream()
                    .filter(p -> "OPEN".equalsIgnoreCase(p.getStatus()))
                    .collect(Collectors.toList());
        }

        // 3. 动态更新策略引擎状态机阶段（更新前二次确认策略仍处于运行状态，防止覆盖手动停止状态）
        StrategyConfig latestStateCheck = strategyConfigMapper.selectById(1L);
        if (latestStateCheck == null || !"RUNNING".equalsIgnoreCase(latestStateCheck.getStatus())) {
            currentState.set(StrategyState.STOPPED);
            return;
        }
        if (activePositions == null || activePositions.isEmpty()) {
            currentState.set(StrategyState.SCANNING);
        } else {
            boolean anyLocked = activePositions.stream()
                    .anyMatch(p -> (p.getHighestLadderTier() != null && p.getHighestLadderTier().compareTo(BigDecimal.ZERO) > 0)
                            || (p.getPeakPnlPct() != null && p.getPeakPnlPct().compareTo(new BigDecimal("0.04")) >= 0));
            currentState.set(anyLocked ? StrategyState.PROFIT_LADDER_LOCKED : StrategyState.MONITORING_NORMAL);
        }

        // 3.5 单日净回撤与连续亏损熔断检查（次日零点自动解除，或由用户手动重启解除）
        if (checkAndHandleCircuitBreaker(latestStateCheck, gateway)) {
            currentState.set(StrategyState.CIRCUIT_BREAKER_DEFENSE);
            return;
        }

        // 4. 并发多持仓与新机会扫描：检查持仓数量是否未达上限 (默认 2)
        int maxPositions = (config.getMaxActivePositions() != null && config.getMaxActivePositions() > 0)
                ? config.getMaxActivePositions() : 2;
        int currentHoldingCount = activePositions != null ? activePositions.size() : 0;

        if (currentHoldingCount < maxPositions) {
            Set<String> holdingSymbols = (activePositions != null)
                    ? activePositions.stream().map(TradingPosition::getSymbol).collect(Collectors.toSet())
                    : Collections.emptySet();
            scanAndExecuteNewTrade(gateway, config, holdingSymbols, activePositions);
        }
    }

    private boolean checkAndHandleCircuitBreaker(StrategyConfig config, ExchangeGateway gateway) {
        LocalDate today = LocalDate.now();
        if (Integer.valueOf(1).equals(config.getCircuitBreakerActive())) {
            if (circuitBreakerTrippedDate != null && circuitBreakerTrippedDate.isBefore(today)) {
                strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                        .eq(StrategyConfig::getId, 1L)
                        .set(StrategyConfig::getCircuitBreakerActive, 0));
                config.setCircuitBreakerActive(0);
                circuitBreakerTrippedDate = null;
                log.info("【风控熔断解除】进入新交易日 {}，单日熔断状态已自动重置", today);
                return false;
            }
            return true;
        }

        BigDecimal totalBalance = gateway.getAccountBalanceUsdt();
        TodayPnlStats todayStats = calculateTodayPnl(totalBalance);
        boolean drawdownBreached = riskGuard.isDailyDrawdownBreached(todayStats.getTodayPnl(), totalBalance);

        LocalDateTime startOfDay = LocalDateTime.of(today, LocalTime.MIN);
        List<TradeOrder> todayCloseDesc = tradeOrderMapper.selectList(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getAction, "CLOSE")
                        .ge(TradeOrder::getCreateTime, startOfDay)
                        .orderByDesc(TradeOrder::getCreateTime)
                        .last("LIMIT 10")
        );
        boolean consecutiveLossBreached = riskGuard.isConsecutiveLossesBreached(todayCloseDesc);

        if (drawdownBreached || consecutiveLossBreached) {
            strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                    .eq(StrategyConfig::getId, 1L)
                    .set(StrategyConfig::getCircuitBreakerActive, 1));
            config.setCircuitBreakerActive(1);
            circuitBreakerTrippedDate = today;
            return true;
        }
        return false;
    }

    private void monitorActivePosition(TradingPosition position, ExchangeGateway gateway, StrategyConfig config) {
        String symbol = position.getSymbol();
        BigDecimal currentPrice;
        if (position.getMarkPrice() != null && position.getMarkPrice().compareTo(BigDecimal.ZERO) > 0) {
            currentPrice = position.getMarkPrice();
        } else {
            currentPrice = marketDataService.getMarkPrice(symbol);
        }
        if (currentPrice == null || currentPrice.compareTo(BigDecimal.ZERO) <= 0) {
            log.warn("【持仓监控保护】币种 {} 当前市场价格尚未就绪，跳过本轮持仓止盈止损巡检", symbol);
            return;
        }
        position.setMarkPrice(currentPrice);

        // 获取当前币种资金费率
        MarketSnapshot snapshot = marketDataService.getSnapshot(symbol);
        BigDecimal fundingRate = (snapshot != null && snapshot.getFundingRate() != null) ? snapshot.getFundingRate() : BigDecimal.ZERO;

        // 资金费率 8 小时周期性结算检查
        LocalDateTime now = LocalDateTime.now();
        if (position.getLastFundingTime() == null) {
            position.setLastFundingTime(position.getOpenTime() != null ? position.getOpenTime() : now);
        } else if (position.getLastFundingTime().plusHours(8).isBefore(now)) {
            BigDecimal singleFundingFee = pnlCalculator.calculateSingleFundingSettlement(
                    position.getSide(), currentPrice, position.getQuantity(), fundingRate
            );
            BigDecimal currentAccumulated = position.getAccumulatedFundingFee() != null ? position.getAccumulatedFundingFee() : BigDecimal.ZERO;
            position.setAccumulatedFundingFee(currentAccumulated.add(singleFundingFee));
            position.setLastFundingTime(now);
            log.info("【资金费率周期结算】交易对: {}, 费率: {}%, 本次结算金额: {} USDT, 累计资金费: {} USDT",
                    symbol, fundingRate.multiply(BigDecimal.valueOf(100)), singleFundingFee, position.getAccumulatedFundingFee());
        }

        // 计算毛利、预估平仓手续费、累计资金费及真实净收益率（直接使用交易所同步回来的真实未实现盈亏）
        PositionPnLCalculator.EvaluationResult evalResult = pnlCalculator.evaluateLivePosition(position);
        position.setUnrealizedPnl(evalResult.getGrossPnl());
        position.setUnrealizedPnlPct(evalResult.getGrossPnlPct());
        position.setNetUnrealizedPnl(evalResult.getNetPnl());
        position.setNetUnrealizedPnlPct(evalResult.getNetPnlPct());

        BigDecimal currentNetRoi = evalResult.getNetPnlPct();

        if (position.getPeakPnlPct() == null || currentNetRoi.compareTo(position.getPeakPnlPct()) > 0) {
            position.setPeakPnlPct(currentNetRoi);
        }

        // 2. 检查硬止损与 ATR 动态价格止损（统一由 shouldFallbackStopLoss 处理已同步与未同步两种情况）
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        boolean triggerCodeStopLoss = hardStopLossRule.shouldFallbackStopLoss(position, currentNetRoi, hardStopLossPct);
        if (triggerCodeStopLoss) {
            closePosition(position, "STOP_LOSS_ATR_OR_10PCT");
            coinScanner.putCooldown(symbol, STOP_LOSS_COOLDOWN_MS, "触发止损平仓(冷却60分钟)");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        // 3. 检查移动保本 (+4%峰值->+0.5%保本) 与阶梯移动止盈 (+6%起步按5%阶梯锁盈)
        LadderRetraceProfitRule.EvaluationResult ladderResult = ladderRule.evaluate(position, currentNetRoi);
        position.setHighestLadderTier(ladderResult.newTier);
        position.setRetraceCount(ladderResult.newRetraceCount);

        if (ladderResult.shouldClose) {
            closePosition(position, ladderResult.triggerReason);
            coinScanner.putCooldown(symbol, TAKE_PROFIT_COOLDOWN_MS, "触发移动止盈/保本平仓(冷却15分钟)");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        // 4. 持仓期动态离场巡检：结构周期反转或持仓久滞亏损时调用大模型复核是否提前离场
        if (evaluateDynamicExitIfNeeded(position, currentPrice, currentNetRoi, config)) {
            closePosition(position, "AI_DYNAMIC_EXIT");
            coinScanner.putCooldown(symbol, DYNAMIC_EXIT_COOLDOWN_MS, "AI持仓复核趋势反转提前平仓(冷却30分钟)");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        boolean profitProtected = (position.getHighestLadderTier() != null && position.getHighestLadderTier().compareTo(BigDecimal.ZERO) > 0)
                || (position.getPeakPnlPct() != null && position.getPeakPnlPct().compareTo(new BigDecimal("0.04")) >= 0);
        if (profitProtected) {
            currentState.set(StrategyState.PROFIT_LADDER_LOCKED);
        } else {
            currentState.set(StrategyState.MONITORING_NORMAL);
        }

        tradingPositionMapper.updateById(position);
    }

    private boolean evaluateDynamicExitIfNeeded(TradingPosition position, BigDecimal currentPrice,
                                                BigDecimal currentNetRoi, StrategyConfig config) {
        if (position.getId() == null || position.getOpenTime() == null) {
            return false;
        }
        long heldMinutes = Duration.between(position.getOpenTime(), LocalDateTime.now()).toMinutes();
        if (heldMinutes < 15) {
            return false;
        }
        long now = System.currentTimeMillis();
        long lastReview = lastPositionExitReviewMs.getOrDefault(position.getId(), 0L);
        if (now - lastReview < EXIT_REVIEW_INTERVAL_MS) {
            return false;
        }

        List<KlineTimeframe> tfs = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext mtf = marketDataService.getMultiTimeframeContext(position.getSymbol(), tfs);
        if (mtf == null || mtf.getTimeframeSnapshots() == null || mtf.getTimeframeSnapshots().isEmpty()) {
            return false;
        }

        TimeframeSnapshot structureTf = mtf.getTimeframeSnapshots().size() >= 2
                ? mtf.getTimeframeSnapshots().get(1)
                : mtf.getTimeframeSnapshots().get(0);

        boolean isLong = "LONG".equalsIgnoreCase(position.getSide());
        boolean structureReversed = false;
        if (structureTf != null && structureTf.getEma20() != null && structureTf.getMacdHist() != null) {
            if (isLong) {
                structureReversed = currentPrice.compareTo(structureTf.getEma20()) < 0
                        && structureTf.getMacdHist().compareTo(BigDecimal.ZERO) < 0
                        && currentNetRoi.compareTo(new BigDecimal("0.02")) < 0;
            } else {
                structureReversed = currentPrice.compareTo(structureTf.getEma20()) > 0
                        && structureTf.getMacdHist().compareTo(BigDecimal.ZERO) > 0
                        && currentNetRoi.compareTo(new BigDecimal("0.02")) < 0;
            }
        }
        BigDecimal peakPct = position.getPeakPnlPct() != null ? position.getPeakPnlPct() : BigDecimal.ZERO;
        boolean staleLosing = heldMinutes >= 240
                && peakPct.compareTo(new BigDecimal("0.02")) < 0
                && currentNetRoi.compareTo(new BigDecimal("-0.015")) < 0;

        if (!structureReversed && !staleLosing) {
            return false;
        }

        lastPositionExitReviewMs.put(position.getId(), now);
        log.info("【持仓动态退出巡检】触发 {}({}) 复核: held={}m, netRoi={}%, structureReversed={}, staleLosing={}",
                position.getSymbol(), position.getSide(), heldMinutes,
                currentNetRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                structureReversed, staleLosing);

        LlmDecisionDto exitDecision = quantBrainService.evaluatePositionExit(position);
        if (exitDecision != null && "CLOSE".equalsIgnoreCase(exitDecision.getDecision())
                && exitDecision.getConfidence() >= QuantBrainService.EXIT_CONFIDENCE_THRESHOLD) {
            log.warn("【AI 持仓复核确认离场】{}({}) 置信度 {}% >= {}%，原因: {}",
                    position.getSymbol(), position.getSide(), exitDecision.getConfidence(),
                    QuantBrainService.EXIT_CONFIDENCE_THRESHOLD, exitDecision.getReasoning());
            return true;
        }
        return false;
    }

    private void scanAndExecuteNewTrade(ExchangeGateway gateway, StrategyConfig config,
                                        Set<String> holdingSymbols, List<TradingPosition> activePositions) {
        if (config.getTargetSymbols() == null || config.getTargetSymbols().trim().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastSuccessfulOpenTimeMs > 0 && (now - lastSuccessfulOpenTimeMs) < GLOBAL_OPEN_MIN_INTERVAL_MS) {
            return;
        }
        List<String> rawCandidates = Arrays.asList(config.getTargetSymbols().split(","));
        List<String> supportedCandidates = new ArrayList<>();
        for (String rawSym : rawCandidates) {
            String sym = rawSym != null ? rawSym.trim() : "";
            if (sym.isEmpty()) {
                continue;
            }
            if (!gateway.isSymbolSupported(sym)) {
                if (!coinScanner.isCooldown(sym)) {
                    coinScanner.putCooldown(sym, 5 * 60 * 1000L, "当前交易所(" + gateway.getExchangeType() + ")不支持该合约");
                }
                continue;
            }
            supportedCandidates.add(sym);
        }

        if (supportedCandidates.isEmpty()) {
            log.debug("【多币种扫描选币】当前候选池中没有 {} 支持的交易对", gateway.getExchangeType());
            return;
        }

        List<KlineTimeframe> configuredTimeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());

        // 开仓大模型研判节流控制：在扫描全部候选币行情前先校验节流窗口，避免每1秒重复拉取多周期上下文
        long throttleMs = KlineTimeframe.resolveMinThrottleMs(configuredTimeframes);
        if (now - lastTradeScanTime < throttleMs) {
            return;
        }

        String selectedSymbol = coinScanner.selectBestCandidate(supportedCandidates, holdingSymbols, configuredTimeframes);

        if (selectedSymbol == null) {
            log.debug("【多币种扫描选币】所有候选币种均处于冷却观察池或已全部持仓，等待冷却结束");
            return;
        }

        // 动态同步当前最优动量活跃候选币种至 activeSymbol (仅更新 activeSymbol 字段，防止并发覆盖 status)
        if (!selectedSymbol.equalsIgnoreCase(config.getActiveSymbol())) {
            strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                    .eq(StrategyConfig::getId, 1L)
                    .eq(StrategyConfig::getStatus, "RUNNING")
                    .set(StrategyConfig::getActiveSymbol, selectedSymbol));
            config.setActiveSymbol(selectedSymbol);
            log.info("【多币种扫描选币】动量巡检锁定最优候选币种: {}", selectedSymbol);
        }

        // 调用大模型前二次确认策略仍处于 RUNNING 状态
        StrategyConfig preEvalConfig = getOrCreateConfig();
        if (!"RUNNING".equalsIgnoreCase(preEvalConfig.getStatus())) {
            currentState.set(StrategyState.STOPPED);
            return;
        }

        lastTradeScanTime = now;

        // 调用大模型量化大脑进行综合技术面研判
        LlmDecisionDto decision;
        try {
            decision = quantBrainService.evaluateSymbol(selectedSymbol);
        } catch (BusinessException be) {
            if (ResultCode.STRATEGY_NOT_RUNNING.getCode() == be.getCode()) {
                log.info("【策略引擎】策略已停止，终止本轮大模型推演: symbol={}", selectedSymbol);
                currentState.set(StrategyState.STOPPED);
                return;
            }
            throw be;
        }

        // 大模型 API 耗时期间策略可能被用户手动暂停，开仓前必须二次确认状态仍为 RUNNING
        StrategyConfig latestConfig = getOrCreateConfig();
        if (!"RUNNING".equalsIgnoreCase(latestConfig.getStatus())) {
            log.info("【策略引擎】大模型推演期间策略已停止 (当前状态: {})，取消本次开仓执行: symbol={}", latestConfig.getStatus(), selectedSymbol);
            currentState.set(StrategyState.STOPPED);
            return;
        }

        if ("BUY_LONG".equalsIgnoreCase(decision.getDecision()) || "SELL_SHORT".equalsIgnoreCase(decision.getDecision())) {
            // 同方向相关性仓位上限检查：防止短时间内把高度相关主流币全部压在同一侧
            String targetPosSide = "BUY_LONG".equalsIgnoreCase(decision.getDecision()) ? "LONG" : "SHORT";
            long sameSideCount = activePositions != null
                    ? activePositions.stream().filter(p -> targetPosSide.equalsIgnoreCase(p.getSide())).count()
                    : 0L;
            if (sameSideCount >= MAX_SAME_SIDE_POSITIONS) {
                log.info("【相关性风控拦截】币种: {}, 方向: {} 已有 {} 个同向持仓(上限 {}), 暂不开新仓",
                        selectedSymbol, targetPosSide, sameSideCount, MAX_SAME_SIDE_POSITIONS);
                coinScanner.putCooldown(selectedSymbol, HOLD_OR_INTERCEPT_COOLDOWN_MS,
                        "同方向(" + targetPosSide + ")持仓已达上限" + MAX_SAME_SIDE_POSITIONS + "仓");
                return;
            }
            // 策略使用的LLM无论1个还是2个交叉验证，置信度达到 80% 以上才去进行仓位操作
            if (QuantBrainService.isConfidenceQualified(decision.getConfidence())) {
                log.info("【大模型量化决策触发开仓】币种: {}, 动作: {}, 置信度: {}%, 理由: {}",
                        selectedSymbol, decision.getDecision(), decision.getConfidence(), decision.getReasoning());

                currentState.set(StrategyState.POSITION_OPENING);
                executeOpenPosition(gateway, selectedSymbol, decision, latestConfig);
            } else {
                log.info("【大模型量化决策拦截】币种: {}, 动作: {}, 置信度: {}% 低于 {}% 门槛，暂不开仓",
                        selectedSymbol, decision.getDecision(), decision.getConfidence(), QuantBrainService.CONFIDENCE_THRESHOLD);
                coinScanner.putCooldown(selectedSymbol, HOLD_OR_INTERCEPT_COOLDOWN_MS, "置信度低于" + QuantBrainService.CONFIDENCE_THRESHOLD + "%");
            }
        } else {
            // 研判结果为 HOLD 观望防守或风控拦截，加入 3 分钟轮巡观察冷却
            log.info("【候选币轮巡调度】币种: {} 决策为 HOLD 观望，加入 3 分钟冷却，下一轮调度其他候选币", selectedSymbol);
            coinScanner.putCooldown(selectedSymbol, HOLD_OR_INTERCEPT_COOLDOWN_MS, "研判为观望HOLD");
        }
    }

    private void executeOpenPosition(ExchangeGateway gateway, String symbol, LlmDecisionDto decision, StrategyConfig config) {
        BigDecimal price = marketDataService.getCurrentPrice(symbol);
        BigDecimal availableUsdt = gateway.getAvailableBalanceUsdt();
        if (availableUsdt == null) {
            String errMsg = "无法获取账户可用余额，放弃开仓";
            log.warn(errMsg);
            quantBrainService.markExecutionFailure(symbol, errMsg);
            coinScanner.putCooldown(symbol, 60 * 1000L, errMsg);
            currentState.set(StrategyState.SCANNING);
            return;
        }

        int maxPositions = (config.getMaxActivePositions() != null && config.getMaxActivePositions() > 0)
                ? config.getMaxActivePositions() : 2;
        BigDecimal minMarginPerSlot = (config.getMinMarginAmount() != null && config.getMinMarginAmount().compareTo(BigDecimal.ZERO) > 0)
                ? config.getMinMarginAmount() : new BigDecimal("10.00");

        // 1. 保留安全缓冲垫: 可用资金的 15% 或至少 5 USDT，防止逐仓手续费与资金费率侵蚀导致穿仓
        BigDecimal safetyBuffer = availableUsdt.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
        BigDecimal investableBudget = availableUsdt.subtract(safetyBuffer);

        // 2. 检查可用开仓预算是否达到单仓最低保证金要求
        if (investableBudget.compareTo(minMarginPerSlot) < 0) {
            String errMsg = String.format("可用开仓预算不足单仓最低要求 %s USDT (当前可用: %s USDT, 留存安全垫: %s USDT, 可用预算: %s USDT)",
                    minMarginPerSlot.stripTrailingZeros().toPlainString(),
                    availableUsdt.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
                    safetyBuffer.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
                    investableBudget.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
            log.warn("{}，暂不开新仓", errMsg);
            quantBrainService.markExecutionFailure(symbol, errMsg);
            coinScanner.putCooldown(symbol, 60 * 1000L, "可用保证金预算不足");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        // 3. 计算剩余持仓槽位，均分可用开仓预算
        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        Long currentHoldingCount = tradingPositionMapper.selectCount(posWrapper);
        int remainingSlots = maxPositions - (currentHoldingCount != null ? currentHoldingCount.intValue() : 0);
        if (remainingSlots <= 0) {
            log.info("当前持仓数已达上限 {}，不再开新仓", maxPositions);
            currentState.set(StrategyState.MONITORING_NORMAL);
            return;
        }

        // 槽位均分预算，同时保证不低于单仓最低保证金 minMarginPerSlot，且不超过当前 investableBudget
        BigDecimal rawSlotMargin = investableBudget.divide(BigDecimal.valueOf(remainingSlots), 2, RoundingMode.HALF_UP);
        BigDecimal marginToUse = rawSlotMargin.max(minMarginPerSlot);
        if (marginToUse.compareTo(investableBudget) > 0) {
            marginToUse = investableBudget.setScale(2, RoundingMode.DOWN);
        }

        if (marginToUse.compareTo(minMarginPerSlot) < 0) {
            String errMsg = String.format("计算后可用保证金 %s USDT 低于单仓最低要求 %s USDT",
                    marginToUse.stripTrailingZeros().toPlainString(),
                    minMarginPerSlot.stripTrailingZeros().toPlainString());
            log.warn("{}，暂不开仓", errMsg);
            quantBrainService.markExecutionFailure(symbol, errMsg);
            coinScanner.putCooldown(symbol, 60 * 1000L, "可用保证金不足");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        int rawLeverage = decision.getSuggestedLeverage() > 0 ? decision.getSuggestedLeverage() : config.getLeverage();
        List<KlineTimeframe> configuredTimeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext mtfContext = marketDataService.getMultiTimeframeContext(symbol, configuredTimeframes);
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        int leverage = hardStopLossRule.resolveMaxSafeLeverageForAtr(
                mtfContext, hardStopLossPct, Math.max(1, Math.min(10, rawLeverage)));
        BigDecimal totalQuote = marginToUse.multiply(BigDecimal.valueOf(leverage));
        BigDecimal quantity = totalQuote.divide(price, 4, RoundingMode.HALF_UP);

        if (quantity.compareTo(BigDecimal.ZERO) <= 0) return;

        String side = "BUY_LONG".equalsIgnoreCase(decision.getDecision()) ? "BUY" : "SELL";
        String posSide = "BUY".equals(side) ? "LONG" : "SHORT";
        BigDecimal atrStopLossPct = hardStopLossRule.resolveAtrStopLossPct(mtfContext, leverage, hardStopLossPct);
        BigDecimal estStopLossPrice = hardStopLossRule.calculateStopLossPrice(posSide, price, leverage, atrStopLossPct);

        ExchangeOrderParam param = ExchangeOrderParam.builder()
                .symbol(symbol)
                .side(side)
                .positionSide(posSide)
                .action("OPEN")
                .orderType("MARKET")
                .quantity(quantity)
                .leverage(leverage)
                .marginMode(config.getMarginMode())
                .price(price)
                .stopLossPrice(estStopLossPrice)
                .stopLossPct(atrStopLossPct)
                .clientOrderId("OPEN_" + System.currentTimeMillis())
                .triggerReason("AI_DECISION_" + decision.getConfidence())
                .build();

        // 实盘开仓前同步保证金模式与杠杆倍数到交易所服务端 (先设保证金模式再同步杠杆，避免首次沿用旧模式)
        if (config.getMarginMode() != null) {
            gateway.setMarginMode(symbol, config.getMarginMode());
        }
        boolean levOk = gateway.setLeverage(symbol, leverage);
        if (!levOk) {
            log.warn("【策略引擎】{} 同步杠杆 {}x 返回失败，开仓后将按交易所实际持仓杠杆对齐", symbol, leverage);
        }

        // 兜底检查：防止准备下单期间策略被用户手动停止
        StrategyConfig latestConfig = getOrCreateConfig();
        if (!"RUNNING".equalsIgnoreCase(latestConfig.getStatus())) {
            log.info("【策略引擎】下单前检测到策略已停止，放弃本次开仓: symbol={}", symbol);
            currentState.set(StrategyState.STOPPED);
            return;
        }

        String fullPrompt = formatLlmPrompt(decision);
        String llmRawResponse = resolveLlmRawResponse(decision);
        String traceProvider = resolveProviderLabel(decision, config);
        log.info("【开仓 LLM 提示词】symbol={}, provider={}\n{}", symbol, traceProvider, fullPrompt);
        log.info("【开仓 LLM 分析返回】symbol={}, provider={}\n{}", symbol, traceProvider, llmRawResponse);

        ExchangeOrderResult result = gateway.placeOrder(param);
        if (result != null && result.isSuccess()) {
            livePositionSyncService.invalidateCache(gateway.getExchangeType());
            ExchangePositionInfo livePos = fetchLivePositionAfterOpen(gateway, symbol);

            BigDecimal entryPrice = resolvePositive(
                    livePos != null ? livePos.getEntryPrice() : null,
                    resolvePositive(result.getAvgPrice(), price)
            );
            BigDecimal markPrice = resolvePositive(
                    livePos != null ? livePos.getMarkPrice() : null,
                    entryPrice
            );
            BigDecimal actualQty = resolvePositive(
                    livePos != null ? livePos.getQuantity() : null,
                    resolvePositive(result.getExecutedQty(), quantity)
            );
            int actualLeverage = (livePos != null && livePos.getLeverage() != null && livePos.getLeverage() > 0)
                    ? livePos.getLeverage()
                    : leverage;
            BigDecimal fallbackMargin = entryPrice.multiply(actualQty)
                    .divide(BigDecimal.valueOf(actualLeverage), 4, RoundingMode.HALF_UP);
            BigDecimal actualMargin = resolvePositive(
                    livePos != null ? livePos.getMarginAmount() : null,
                    fallbackMargin
            );
            BigDecimal actualLiqPrice = (livePos != null && livePos.getLiquidationPrice() != null)
                    ? livePos.getLiquidationPrice()
                    : BigDecimal.ZERO;
            BigDecimal actualUpl = (livePos != null && livePos.getUnrealizedPnl() != null)
                    ? livePos.getUnrealizedPnl()
                    : BigDecimal.ZERO;
            BigDecimal actualUplPct = (livePos != null && livePos.getUnrealizedPnlPct() != null
                    && livePos.getUnrealizedPnlPct().compareTo(BigDecimal.ZERO) != 0)
                    ? livePos.getUnrealizedPnlPct()
                    : (actualMargin.compareTo(BigDecimal.ZERO) > 0 && actualUpl.compareTo(BigDecimal.ZERO) != 0
                            ? actualUpl.divide(actualMargin, 4, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO);

            BigDecimal openFee = (result.getFee() != null && result.getFee().compareTo(BigDecimal.ZERO) > 0)
                    ? result.getFee()
                    : pnlCalculator.calculateTakerFee(entryPrice, actualQty);

            TradingPosition newPos = new TradingPosition();
            newPos.setExchangeType(gateway.getExchangeType());
            newPos.setSymbol(symbol);
            newPos.setSide(posSide);
            newPos.setEntryPrice(entryPrice);
            newPos.setMarkPrice(markPrice);
            newPos.setQuantity(actualQty);
            newPos.setMarginAmount(actualMargin);
            newPos.setOpenFee(openFee);
            newPos.setAccumulatedFundingFee(BigDecimal.ZERO);
            newPos.setLastFundingTime(LocalDateTime.now());
            newPos.setLeverage(actualLeverage);
            newPos.setLiquidationPrice(actualLiqPrice);
            newPos.setUnrealizedPnl(actualUpl);
            newPos.setUnrealizedPnlPct(actualUplPct);

            // 开仓初始净盈亏: 真实浮盈扣除开仓手续费与预估平仓手续费
            BigDecimal estCloseFee = pnlCalculator.calculateTakerFee(markPrice, actualQty);
            BigDecimal initialNetPnl = actualUpl.subtract(openFee).subtract(estCloseFee).setScale(4, RoundingMode.HALF_UP);
            newPos.setNetUnrealizedPnl(initialNetPnl);
            newPos.setNetUnrealizedPnlPct(actualMargin.compareTo(BigDecimal.ZERO) > 0
                    ? initialNetPnl.divide(actualMargin, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO);

            newPos.setPeakPnlPct(BigDecimal.ZERO);
            newPos.setHighestLadderTier(BigDecimal.ZERO);
            newPos.setRetraceCount(0);
            newPos.setStatus("OPEN");

            boolean slSynced = result.isStopLossSynced();
            BigDecimal syncedSlPrice = resolvePositive(
                    result.getStopLossPrice(),
                    slSynced ? estStopLossPrice : null
            );
            newPos.setStopLossPrice(syncedSlPrice);
            newPos.setStopLossOrderId(result.getStopLossOrderId());
            newPos.setExchangeSlSynced(slSynced ? 1 : 0);

            // 记录大模型开仓决策原因与依据
            newPos.setOpenReason(decision.getReasoning());
            newPos.setLlmProvider(traceProvider);
            newPos.setConfidence(decision.getConfidence());
            newPos.setMarketRegime(decision.getMarketRegime());
            newPos.setRiskWarning(decision.getRiskWarning());
            newPos.setLlmPrompt(fullPrompt);
            newPos.setLlmRawResponse(llmRawResponse);

            newPos.setOpenTime(LocalDateTime.now());
            newPos.setCreateTime(LocalDateTime.now());
            tradingPositionMapper.insert(newPos);

            TradeOrder orderRecord = new TradeOrder();
            orderRecord.setExchangeType(gateway.getExchangeType());
            orderRecord.setSymbol(symbol);
            orderRecord.setOrderId(result.getOrderId());
            orderRecord.setClientOrderId(result.getClientOrderId());
            orderRecord.setSide(side);
            orderRecord.setPositionSide(posSide);
            orderRecord.setAction("OPEN");
            orderRecord.setOrderType("MARKET");
            orderRecord.setEntryPrice(newPos.getEntryPrice());
            orderRecord.setPrice(newPos.getEntryPrice());
            orderRecord.setQuantity(actualQty);
            orderRecord.setFee(openFee);
            orderRecord.setFundingFee(BigDecimal.ZERO);
            orderRecord.setRealizedPnl(BigDecimal.ZERO);
            orderRecord.setRealizedPnlPct(BigDecimal.ZERO);
            orderRecord.setNetRealizedPnl(openFee.negate());
            orderRecord.setNetRealizedPnlPct(actualMargin.compareTo(BigDecimal.ZERO) > 0
                    ? openFee.negate().divide(actualMargin, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO);
            orderRecord.setTriggerReason("AI_DECISION_" + decision.getConfidence());
            orderRecord.setStatus("FILLED");
            orderRecord.setCreateTime(LocalDateTime.now());
            tradeOrderMapper.insert(orderRecord);

            currentState.set(StrategyState.MONITORING_NORMAL);
            lastSuccessfulOpenTimeMs = System.currentTimeMillis();
            log.info("【开仓成功】交易对: {}, 方向: {}, 开仓均价: {}, 数量: {}, 保证金: {} USDT, 杠杆: {}x, 开仓手续费: {} USDT, 交易所止损同步: {}, ATR止损比例: {}%, 止损触发价: {}",
                    symbol, posSide, newPos.getEntryPrice(), actualQty, actualMargin, actualLeverage, openFee,
                    slSynced ? "已同步" : "未同步(代码兜底)",
                    atrStopLossPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                    syncedSlPrice);
        } else {
            String errMsg = (result != null && result.getErrorMessage() != null && !result.getErrorMessage().isBlank())
                    ? result.getErrorMessage()
                    : "未知下单拒绝原因";
            log.warn("开仓下单未成功: symbol={}, error={}", symbol, errMsg);
            long cooldownMs = isUnsupportedInstrumentError(errMsg) ? 10 * 60 * 1000L : 2 * 60 * 1000L;
            coinScanner.putCooldown(symbol, cooldownMs, "开仓下单失败: " + errMsg);
            quantBrainService.markExecutionFailure(symbol, errMsg);
            currentState.set(StrategyState.SCANNING);
        }
    }

    private boolean isUnsupportedInstrumentError(String errMsg) {
        if (errMsg == null) {
            return false;
        }
        String lower = errMsg.toLowerCase();
        return lower.contains("51001")
                || lower.contains("doesn't exist")
                || lower.contains("不支持");
    }

    private void closePosition(TradingPosition position, String reason) {
        String exchangeType = position.getExchangeType();
        ExchangeGateway gateway = exchangeType != null ? gatewayFactory.getGateway(exchangeType) : gatewayFactory.getLiveGateway();
        if (exchangeType == null) {
            exchangeType = gateway.getExchangeType();
        }
        StrategyConfig config = getOrCreateConfig();

        String closeSide = "LONG".equalsIgnoreCase(position.getSide()) ? "SELL" : "BUY";
        ExchangeOrderParam param = ExchangeOrderParam.builder()
                .symbol(position.getSymbol())
                .side(closeSide)
                .positionSide(position.getSide())
                .action("CLOSE")
                .orderType("MARKET")
                .quantity(position.getQuantity())
                .marginMode(config.getMarginMode())
                .clientOrderId("CLOSE_" + System.currentTimeMillis())
                .triggerReason(reason)
                .build();

        ExchangeOrderResult result = gateway.placeOrder(param);

        if (result == null || !result.isSuccess()) {
            String errMsg = result != null ? result.getErrorMessage() : "未知异常";
            log.error("【平仓失败】交易所网关平仓下单失败: symbol={}, reason={}, error={}",
                    position.getSymbol(), reason, errMsg);
            return;
        }
        livePositionSyncService.invalidateCache(exchangeType);
        try {
            gateway.cancelStopLossOrders(position.getSymbol());
        } catch (Exception e) {
            log.warn("【平仓清理】清理 {} 交易所止损条件单异常: {}", position.getSymbol(), e.getMessage());
        }

        position.setStatus("CLOSED");
        position.setCloseTime(LocalDateTime.now());
        tradingPositionMapper.updateById(position);
        if (position.getId() != null) {
            lastPositionExitReviewMs.remove(position.getId());
        }

        BigDecimal closePrice = result.getAvgPrice() != null ? result.getAvgPrice() : position.getMarkPrice();
        BigDecimal actualCloseFee = (result.getFee() != null && result.getFee().compareTo(BigDecimal.ZERO) > 0)
                ? result.getFee()
                : pnlCalculator.calculateTakerFee(closePrice, position.getQuantity());

        BigDecimal openFee = position.getOpenFee() != null ? position.getOpenFee() : BigDecimal.ZERO;
        BigDecimal totalFee = openFee.add(actualCloseFee);
        BigDecimal accumulatedFunding = position.getAccumulatedFundingFee() != null ? position.getAccumulatedFundingFee() : BigDecimal.ZERO;

        BigDecimal grossRealizedPnl = result.getRealizedPnl() != null ? result.getRealizedPnl() : position.getUnrealizedPnl();
        BigDecimal grossRealizedPnlPct = position.getUnrealizedPnlPct() != null ? position.getUnrealizedPnlPct() : BigDecimal.ZERO;

        BigDecimal netRealizedPnl = grossRealizedPnl.subtract(totalFee).subtract(accumulatedFunding).setScale(4, RoundingMode.HALF_UP);
        BigDecimal netRealizedPnlPct = (position.getMarginAmount() != null && position.getMarginAmount().compareTo(BigDecimal.ZERO) > 0)
                ? netRealizedPnl.divide(position.getMarginAmount(), 4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        TradeOrder orderRecord = new TradeOrder();
        orderRecord.setExchangeType(exchangeType);
        orderRecord.setSymbol(position.getSymbol());
        orderRecord.setOrderId(result.getOrderId() != null ? result.getOrderId() : "CLS_" + System.currentTimeMillis());
        orderRecord.setClientOrderId(result.getClientOrderId());
        orderRecord.setSide(closeSide);
        orderRecord.setPositionSide(position.getSide());
        orderRecord.setAction("CLOSE");
        orderRecord.setOrderType("MARKET");
        orderRecord.setEntryPrice(position.getEntryPrice());
        orderRecord.setPrice(closePrice);
        orderRecord.setQuantity(position.getQuantity());
        orderRecord.setFee(totalFee);
        orderRecord.setFundingFee(accumulatedFunding);
        orderRecord.setRealizedPnl(grossRealizedPnl);
        orderRecord.setRealizedPnlPct(grossRealizedPnlPct);
        orderRecord.setNetRealizedPnl(netRealizedPnl);
        orderRecord.setNetRealizedPnlPct(netRealizedPnlPct);
        orderRecord.setTriggerReason(reason);
        orderRecord.setStatus("FILLED");
        orderRecord.setCreateTime(LocalDateTime.now());
        tradeOrderMapper.insert(orderRecord);

        // 平仓成交后立即刷新今日累计盈亏缓存
        BigDecimal balance = gateway.getAccountBalanceUsdt();
        forceRefreshTodayPnl(balance);

        log.info("【平仓成功】交易对: {}, 原因: {}, 毛盈亏: {} USDT, 净盈亏: {} USDT, 净收益率: {}% (双边手续费: {} USDT, 累计资金费: {} USDT)",
                position.getSymbol(), reason, grossRealizedPnl, netRealizedPnl,
                netRealizedPnlPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                totalFee, accumulatedFunding);
    }

    private ExchangePositionInfo fetchLivePositionAfterOpen(ExchangeGateway gateway, String symbol) {
        for (int i = 0; i < 2; i++) {
            ExchangePositionInfo pos = gateway.getPosition(symbol);
            if (pos != null && pos.getQuantity() != null && pos.getQuantity().compareTo(BigDecimal.ZERO) > 0) {
                return pos;
            }
            if (i == 0) {
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    private String resolveProviderLabel(LlmDecisionDto decision, StrategyConfig config) {
        String providerLabel = decision.getPrimaryProvider() != null ? decision.getPrimaryProvider() : config.getLlmProvider();
        if (decision.getSecondaryProvider() != null && !decision.getSecondaryProvider().trim().isEmpty()) {
            providerLabel = providerLabel + "+" + decision.getSecondaryProvider();
        }
        return providerLabel;
    }

    private String formatLlmPrompt(LlmDecisionDto decision) {
        return LlmModelUtil.formatLlmPrompt(decision);
    }

    private String resolveLlmRawResponse(LlmDecisionDto decision) {
        return LlmModelUtil.resolveLlmRawResponse(decision);
    }

    private BigDecimal resolvePositive(BigDecimal preferred, BigDecimal fallback) {
        if (preferred != null && preferred.compareTo(BigDecimal.ZERO) > 0) {
            return preferred;
        }
        return fallback;
    }

    public StrategyConfig getOrCreateConfig() {
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config == null) {
            config = new StrategyConfig();
            config.setId(1L);
            config.setStrategyName("BitQuant 动量与大模型阶梯保盈策略");
            config.setStatus("STOPPED");
            config.setTargetSymbols("BTCUSDT,ETHUSDT,SOLUSDT,BNBUSDT,DOGEUSDT");
            config.setMaxActivePositions(2);
            config.setMinMarginAmount(new BigDecimal("10.00"));
            config.setActiveSymbol("BTCUSDT");
            config.setLeverage(5);
            config.setMarginMode("ISOLATED");
            config.setLadderStepPct(new BigDecimal("0.1000"));
            config.setRetraceCountLimit(2);
            config.setHardStopLossPct(new BigDecimal("0.1000"));
            config.setLlmProvider("DEEPSEEK");
            config.setKlineTimeframes(KlineTimeframe.DEFAULT_TIMEFRAMES_STR);
            config.setCircuitBreakerActive(0);
            strategyConfigMapper.insert(config);
        } else {
            LambdaUpdateWrapper<StrategyConfig> patchWrapper = new LambdaUpdateWrapper<StrategyConfig>()
                    .eq(StrategyConfig::getId, config.getId());
            boolean needUpdate = false;
            if (config.getMaxActivePositions() == null) {
                config.setMaxActivePositions(2);
                patchWrapper.set(StrategyConfig::getMaxActivePositions, 2);
                needUpdate = true;
            }
            if (config.getMinMarginAmount() == null) {
                config.setMinMarginAmount(new BigDecimal("10.00"));
                patchWrapper.set(StrategyConfig::getMinMarginAmount, new BigDecimal("10.00"));
                needUpdate = true;
            }
            if (config.getKlineTimeframes() == null || config.getKlineTimeframes().isBlank()) {
                config.setKlineTimeframes(KlineTimeframe.DEFAULT_TIMEFRAMES_STR);
                patchWrapper.set(StrategyConfig::getKlineTimeframes, KlineTimeframe.DEFAULT_TIMEFRAMES_STR);
                needUpdate = true;
            }
            if (needUpdate) {
                strategyConfigMapper.update(null, patchWrapper);
            }
        }
        return config;
    }
}
