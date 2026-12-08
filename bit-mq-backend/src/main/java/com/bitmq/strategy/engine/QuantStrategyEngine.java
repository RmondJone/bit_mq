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
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.bitmq.strategy.rule.LadderRetraceProfitRule;
import com.bitmq.strategy.scanner.CandidateCoinScanner;
import com.bitmq.strategy.service.ExchangeOrderSyncService;
import com.bitmq.strategy.service.LivePositionSyncService;
import com.bitmq.strategy.statemachine.StrategyState;
import com.bitmq.market.client.MarketWebSocketClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
    private final ExchangeOrderSyncService exchangeOrderSyncService;

    private static final long GLOBAL_OPEN_MIN_INTERVAL_MS = 30_000L; // 两次开仓最小间隔 30 秒，防止瞬时并发冲突
    private static final long STOP_LOSS_COOLDOWN_MS = 60 * 60 * 1000L; // 止损后冷却 60 分钟
    private static final long TAKE_PROFIT_COOLDOWN_MS = 15 * 60 * 1000L; // 止盈/保本后冷却 15 分钟
    private static final long HOLD_OR_INTERCEPT_COOLDOWN_MS = 60 * 1000L; // 观望/门禁拦截冷却 60 秒，维持快速轮巡
    private static final int MAX_CONSECUTIVE_LOSSES = 3; // 连续自动亏损达到该笔数后暂停开仓
    private static final long LOSS_PAUSE_MS = 2 * 60 * 60 * 1000L; // 连亏暂停 2 小时
    // 亏损退出只允许由面板止损线驱动，禁止 AI 动态离场在止损线之前提前砍仓

    private final AtomicReference<StrategyState> currentState = new AtomicReference<>(StrategyState.IDLE);
    private volatile long lastTradeScanTime = 0L;
    private volatile long lastSuccessfulOpenTimeMs = 0L;
    private final ConcurrentHashMap<Long, Long> lastLadderSnapshotMs = new ConcurrentHashMap<>();
    // 连亏保护：连续自动平仓亏损达到阈值后暂停新开仓
    private final AtomicInteger consecutiveLosses = new AtomicInteger(0);
    private volatile long lossPauseUntilMs = 0L;

    // 紧急急停后台平仓状态：用于幂等控制与前端进度展示
    private final AtomicBoolean emergencyClosing = new AtomicBoolean(false);
    private final AtomicInteger emergencyClosingRemaining = new AtomicInteger(0);
    private final AtomicInteger emergencyClosingSuccessCount = new AtomicInteger(0);
    private final AtomicInteger emergencyClosingFailedCount = new AtomicInteger(0);
    private volatile String emergencyClosingResult = "尚未执行急停平仓";
    private final ExecutorService emergencyCloseExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "emergency-kill-switch");
        thread.setDaemon(true);
        return thread;
    });

    @PreDestroy
    public void shutdownEmergencyCloseExecutor() {
        emergencyCloseExecutor.shutdownNow();
    }

    @PostConstruct
    public void clearLegacyCircuitBreakerOnBoot() {
        try {
            StrategyConfig config = strategyConfigMapper.selectById(1L);
            if (config != null && Integer.valueOf(1).equals(config.getCircuitBreakerActive())) {
                strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                        .eq(StrategyConfig::getId, 1L)
                        .set(StrategyConfig::getCircuitBreakerActive, 0));
                log.info("【策略引擎】启动清理历史熔断标记完成，策略保持 24 小时持续扫描运行");
            }
        } catch (Exception e) {
            log.warn("【策略引擎】启动清理历史熔断标记异常: {}", e.getMessage());
        }
    }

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
                .eq(TradeOrder::getStatus, "FILLED")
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

    public int getConsecutiveLosses() {
        return consecutiveLosses.get();
    }

    public boolean isLossPaused() {
        return lossPauseUntilMs > System.currentTimeMillis();
    }

    public long getLossPauseRemainingSeconds() {
        return Math.max(0L, (lossPauseUntilMs - System.currentTimeMillis()) / 1000L);
    }

    public synchronized void startStrategy() {
        if (emergencyClosing.get()) {
            throw new BusinessException("紧急平仓进行中，请等待平仓完成后再启动策略");
        }
        getOrCreateConfig();
        strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, 1L)
                .set(StrategyConfig::getStatus, "RUNNING")
                .set(StrategyConfig::getCircuitBreakerActive, 0));
        StrategyConfig config = getOrCreateConfig();
        lastTradeScanTime = 0L;
        consecutiveLosses.set(0);
        lossPauseUntilMs = 0L;
        currentState.set(StrategyState.SCANNING);
        if (config.getTargetSymbols() != null && !config.getTargetSymbols().trim().isEmpty()) {
            marketWebSocketClient.registerSymbols(Arrays.asList(config.getTargetSymbols().split(",")));
        }
        // 恢复对存量持仓的交易所止损条件单托管（停止期间曾被撤销）；失败不阻断策略启动
        try {
            rearmExchangeStopLossOrders(config);
        } catch (Exception e) {
            log.warn("【策略启动】恢复交易所止损托管异常，策略仍将运行并由代码级止损兜底: {}", e.getMessage());
        }
        log.info("【策略引擎】BitQuant 合约量化策略已成功启动，自动开仓与止盈止损托管已恢复!");
    }

    public synchronized void stopStrategy() {
        stopStrategy(true);
    }

    /**
     * @param cancelAutoExitOrders 是否同步撤销交易所止损条件单。
     *                             用户手动停止时传 true，彻底关闭自动托管；
     *                             一键急停传 false，由平仓成交后的清理逻辑逐笔撤单，
     *                             避免平仓失败时仓位失去交易所止损保护。
     */
    public synchronized void stopStrategy(boolean cancelAutoExitOrders) {
        getOrCreateConfig();
        strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, 1L)
                .set(StrategyConfig::getStatus, "STOPPED"));
        currentState.set(StrategyState.STOPPED);
        if (cancelAutoExitOrders) {
            // 停止即彻底停用自动托管：撤销交易所侧止损条件单，仓位完全交还用户手动管理
            cancelExchangeStopLossOrders();
            log.info("【策略引擎】BitQuant 合约量化策略已暂停/停止，自动开仓与止盈止损托管已全部停用");
        } else {
            log.info("【策略引擎】BitQuant 合约量化策略已停止，已交由紧急平仓流程逐笔清理止损条件单");
        }
    }

    /**
     * 撤销全部活动持仓在交易所侧的止损条件单（策略停止时调用）
     */
    private void cancelExchangeStopLossOrders() {
        List<TradingPosition> activePositions;
        try {
            activePositions = tradingPositionMapper.selectList(
                    new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN"));
        } catch (Exception e) {
            log.warn("【策略停止】查询活动持仓异常，跳过交易所止损撤单: {}", e.getMessage());
            return;
        }
        if (activePositions == null || activePositions.isEmpty()) {
            return;
        }
        for (TradingPosition pos : activePositions) {
            cancelExchangeStopLossOrder(pos);
        }
    }

    /**
     * 撤销单笔持仓在交易所侧的止损条件单；失败只告警，绝不阻断策略停止流程
     */
    private void cancelExchangeStopLossOrder(TradingPosition pos) {
        if (pos == null || pos.getSymbol() == null || pos.getSymbol().trim().isEmpty()) {
            return;
        }
        try {
            ExchangeGateway posGateway = pos.getExchangeType() != null
                    ? gatewayFactory.getGateway(pos.getExchangeType())
                    : gatewayFactory.getLiveGateway();
            if (posGateway == null) {
                return;
            }
            boolean canceled = posGateway.cancelStopLossOrders(pos.getSymbol());
            if (!canceled) {
                log.warn("【策略停止】撤销 {} ({}) 交易所止损条件单返回失败，后台对账将继续重试",
                        pos.getSymbol(), pos.getSide());
                return;
            }
            if (pos.getId() != null) {
                // updateById 会忽略 null 字段，必须使用 UpdateWrapper 才能真正清空止损单ID
                tradingPositionMapper.update(null, new LambdaUpdateWrapper<TradingPosition>()
                        .eq(TradingPosition::getId, pos.getId())
                        .set(TradingPosition::getExchangeSlSynced, 0)
                        .set(TradingPosition::getStopLossOrderId, null));
            }
            pos.setExchangeSlSynced(0);
            pos.setStopLossOrderId(null);
            livePositionSyncService.invalidateCache(posGateway.getExchangeType());
            log.info("【策略停止】已撤销 {} ({}) 交易所止损条件单，该仓位自动止损保护已停用",
                    pos.getSymbol(), pos.getSide());
        } catch (Exception e) {
            log.warn("【策略停止】撤销 {} ({}) 交易所止损条件单异常: {}",
                    pos.getSymbol(), pos.getSide(), e.getMessage());
        }
    }

    /**
     * 策略启动后重新托管存量持仓：为全部 OPEN 持仓重挂交易所止损条件单
     */
    private void rearmExchangeStopLossOrders(StrategyConfig config) {
        List<TradingPosition> activePositions;
        try {
            activePositions = new ArrayList<>(tradingPositionMapper.selectList(
                    new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN")));
        } catch (Exception e) {
            log.warn("【策略启动】查询活动持仓异常，跳过止损重挂: {}", e.getMessage());
            return;
        }
        if (activePositions.isEmpty()) {
            return;
        }

        ExchangeGateway liveGateway = gatewayFactory.getLiveGateway();
        try {
            livePositionSyncService.syncPositions(liveGateway, activePositions, true);
        } catch (Exception e) {
            log.warn("【策略启动】同步交易所持仓异常，将按本地快照重挂止损: {}", e.getMessage());
        }

        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        if (hardStopLossPct == null || hardStopLossPct.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        int restored = 0;
        for (TradingPosition pos : activePositions) {
            if (pos == null || !"OPEN".equalsIgnoreCase(pos.getStatus())) {
                continue;
            }
            if (rearmExchangeStopLossOrder(pos, hardStopLossPct)) {
                restored++;
            }
        }
        if (restored > 0) {
            log.info("【策略启动】已恢复 {} 笔持仓的交易所止损条件单托管", restored);
        }
    }

    /**
     * 重挂单笔持仓的交易所止损条件单；失败时保留本地止损价，运行期由代码级止损兜底
     */
    private boolean rearmExchangeStopLossOrder(TradingPosition pos, BigDecimal hardStopLossPct) {
        if (pos.getEntryPrice() == null || pos.getEntryPrice().compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        int lev = (pos.getLeverage() != null && pos.getLeverage() > 0) ? pos.getLeverage() : 5;
        BigDecimal adjustedPct = hardStopLossRule.adjustForRoundTripFee(hardStopLossPct, lev);
        BigDecimal slPrice = hardStopLossRule.calculateStopLossPrice(
                pos.getSide(), pos.getEntryPrice(), lev, adjustedPct
        );
        if (slPrice == null || slPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }

        ExchangeGateway posGateway;
        ExchangeOrderResult result;
        try {
            posGateway = pos.getExchangeType() != null
                    ? gatewayFactory.getGateway(pos.getExchangeType())
                    : gatewayFactory.getLiveGateway();
            if (posGateway == null) {
                return false;
            }
            result = posGateway.replaceStopLossOrder(pos.getSymbol(), pos.getSide(), pos.getQuantity(), slPrice);
        } catch (Exception e) {
            log.warn("【策略启动】重挂 {} ({}) 止损异常: {}", pos.getSymbol(), pos.getSide(), e.getMessage());
            return false;
        }

        if (result != null && result.isSuccess()) {
            pos.setStopLossPrice(result.getStopLossPrice() != null ? result.getStopLossPrice() : slPrice);
            pos.setStopLossOrderId(result.getStopLossOrderId());
            pos.setExchangeSlSynced(1);
            persistPositionQuietly(pos);
            livePositionSyncService.invalidateCache(posGateway.getExchangeType());
            log.info("【策略启动】已重挂 {} ({}) 交易所止损条件单，触发价 {}",
                    pos.getSymbol(), pos.getSide(), pos.getStopLossPrice());
            return true;
        }

        pos.setStopLossPrice(slPrice);
        pos.setExchangeSlSynced(0);
        persistPositionQuietly(pos);
        log.warn("【策略启动】{} ({}) 交易所止损重挂失败，运行期由代码级止损兜底 (止损价 {})",
                pos.getSymbol(), pos.getSide(), slPrice);
        return false;
    }

    /**
     * 静默持久化持仓，查询/更新异常不得影响主流程
     */
    private void persistPositionQuietly(TradingPosition pos) {
        if (pos == null || pos.getId() == null) {
            return;
        }
        try {
            tradingPositionMapper.updateById(pos);
        } catch (Exception e) {
            log.warn("【持仓持久化】更新持仓 {} 异常: {}", pos.getSymbol(), e.getMessage());
        }
    }

    /**
     * 实时校验策略是否仍处于 RUNNING，用于关闭「停止瞬间」的自动平仓竞态窗口
     */
    private boolean isStrategyRunning() {
        try {
            StrategyConfig latest = strategyConfigMapper.selectById(1L);
            return latest != null && "RUNNING".equalsIgnoreCase(latest.getStatus());
        } catch (Exception e) {
            log.warn("【策略状态校验】读取策略状态异常: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 紧急急停：同步完成策略停止与受理，实际平仓交由后台线程逐笔执行。
     * 这样前端无需等待交易所多轮 HTTP 往返，避免 10 秒超时误报失败。
     */
    public synchronized void emergencyKillSwitch() {
        log.warn("【紧急急停 (Kill Switch)】触发全市场紧急一键清仓!");
        stopStrategy(false);
        currentState.set(StrategyState.EMERGENCY_CLOSING);

        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        List<TradingPosition> activePositions = tradingPositionMapper.selectList(posWrapper);

        if (activePositions == null || activePositions.isEmpty()) {
            if (!emergencyClosing.get()) {
                emergencyClosingResult = "当前无活动持仓，急停完成";
                emergencyClosingRemaining.set(0);
                emergencyClosingSuccessCount.set(0);
                emergencyClosingFailedCount.set(0);
                currentState.set(StrategyState.STOPPED);
                log.info("【紧急急停】{}", emergencyClosingResult);
            }
            return;
        }

        if (!emergencyClosing.compareAndSet(false, true)) {
            log.warn("【紧急急停】平仓任务已在进行中，忽略重复请求，剩余 {} 笔", emergencyClosingRemaining.get());
            return;
        }

        emergencyClosingSuccessCount.set(0);
        emergencyClosingFailedCount.set(0);
        emergencyClosingRemaining.set(activePositions.size());
        emergencyClosingResult = "平仓进行中";

        List<TradingPosition> snapshots = new ArrayList<>(activePositions);
        try {
            emergencyCloseExecutor.execute(() -> executeEmergencyClose(snapshots));
            log.info("【紧急急停】已受理 {} 笔持仓，后台平仓任务已提交", snapshots.size());
        } catch (Exception e) {
            emergencyClosing.set(false);
            emergencyClosingRemaining.set(0);
            emergencyClosingResult = "平仓任务提交失败: " + e.getMessage();
            currentState.set(StrategyState.STOPPED);
            log.error("【紧急急停】后台平仓任务提交失败", e);
        }
    }

    /**
     * 后台逐笔平仓：单笔异常只影响自身，绝不中断其余仓位。
     */
    private void executeEmergencyClose(List<TradingPosition> snapshots) {
        int success = 0;
        int failed = 0;
        List<String> failedSymbols = new ArrayList<>();
        try {
            for (TradingPosition snapshot : snapshots) {
                String symbol = snapshot != null ? snapshot.getSymbol() : null;
                try {
                    TradingPosition latest = snapshot;
                    if (snapshot != null && snapshot.getId() != null) {
                        TradingPosition reloaded = tradingPositionMapper.selectById(snapshot.getId());
                        if (reloaded != null) {
                            latest = reloaded;
                        }
                    }
                    if (latest == null) {
                        continue;
                    }
                    if (!"OPEN".equalsIgnoreCase(latest.getStatus())) {
                        // 已被其他链路（如持仓巡检）平掉，按成功计入
                        if ("CLOSED".equalsIgnoreCase(latest.getStatus())) {
                            success++;
                        }
                        continue;
                    }
                    closePosition(latest, "MANUAL_KILL_SWITCH");
                    if (isPositionPersistedClosed(latest)) {
                        success++;
                    } else {
                        failed++;
                        failedSymbols.add(symbol);
                    }
                } catch (Exception e) {
                    log.error("【紧急急停】平仓异常: symbol={}", symbol, e);
                    if (isPositionPersistedClosed(snapshot)) {
                        success++;
                    } else {
                        failed++;
                        failedSymbols.add(symbol);
                    }
                } finally {
                    emergencyClosingRemaining.decrementAndGet();
                }
            }
        } finally {
            emergencyClosingSuccessCount.set(success);
            emergencyClosingFailedCount.set(failed);
            emergencyClosingRemaining.set(0);
            emergencyClosingResult = failed == 0
                    ? String.format("全部平仓成功，共 %d 笔", success)
                    : String.format("平仓成功 %d 笔，失败 %d 笔（%s），请人工确认",
                    success, failed, String.join("、", failedSymbols));
            currentState.set(StrategyState.STOPPED);
            emergencyClosing.set(false);
            log.info("【紧急急停】后台平仓任务结束: 成功 {} 笔, 失败 {} 笔, 结果: {}",
                    success, failed, emergencyClosingResult);
        }
    }

    /**
     * 以落库状态判定平仓是否真正成功，避免成交后对账异常被误判为失败。
     */
    private boolean isPositionPersistedClosed(TradingPosition position) {
        if (position == null) {
            return false;
        }
        if (position.getId() != null) {
            try {
                TradingPosition persisted = tradingPositionMapper.selectById(position.getId());
                if (persisted != null) {
                    return "CLOSED".equalsIgnoreCase(persisted.getStatus());
                }
            } catch (Exception e) {
                log.warn("【紧急急停】查询持仓落库状态异常: positionId={}, {}", position.getId(), e.getMessage());
            }
        }
        return "CLOSED".equalsIgnoreCase(position.getStatus());
    }

    public boolean isEmergencyClosing() {
        return emergencyClosing.get();
    }

    public int getEmergencyClosingRemaining() {
        return emergencyClosingRemaining.get();
    }

    public int getEmergencyClosingSuccessCount() {
        return emergencyClosingSuccessCount.get();
    }

    public int getEmergencyClosingFailedCount() {
        return emergencyClosingFailedCount.get();
    }

    public String getEmergencyClosingResult() {
        return emergencyClosingResult;
    }

    public synchronized void closePositionManually(String symbol) {
        if (emergencyClosing.get()) {
            throw new BusinessException("紧急平仓进行中，请等待平仓完成后再手动平仓");
        }
        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getSymbol, symbol)
                .eq(TradingPosition::getStatus, "OPEN");
        TradingPosition pos = tradingPositionMapper.selectOne(posWrapper.last("LIMIT 1"));
        if (pos == null) {
            // 仓位可能已被止盈止损平掉，手动平仓按幂等成功处理
            return;
        }
        if (!closePosition(pos, "MANUAL_CLOSE")) {
            throw new BusinessException("市价平仓失败，交易所未接受平仓委托，请稍后重试或检查交易所连接");
        }
    }

    /**
     * 当面板修改硬止损阈值时，立即同步更新现有持仓的交易所止损委托；若现价已达新止损线则立即平仓
     */
    public synchronized void syncStopLossOnConfigChange(BigDecimal newHardStopLossPct) {
        if (newHardStopLossPct == null || newHardStopLossPct.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        ExchangeGateway gateway = gatewayFactory.getLiveGateway();
        List<TradingPosition> activePositions = new ArrayList<>(
                tradingPositionMapper.selectList(new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN"))
        );
        livePositionSyncService.syncPositions(gateway, activePositions, true);
        StrategyConfig config = getOrCreateConfig();
        boolean isRunning = "RUNNING".equalsIgnoreCase(config.getStatus());

        for (TradingPosition pos : activePositions) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus())) {
                continue;
            }
            int lev = (pos.getLeverage() != null && pos.getLeverage() > 0) ? pos.getLeverage() : 5;
            BigDecimal adjustedPct = hardStopLossRule.adjustForRoundTripFee(newHardStopLossPct, lev);
            BigDecimal newSlPrice = hardStopLossRule.calculateStopLossPrice(
                    pos.getSide(), pos.getEntryPrice(), lev, adjustedPct
            );
            if (newSlPrice == null || newSlPrice.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            // 策略停止期间：仅更新本地参考止损价，绝不向交易所提交任何委托，仓位由用户自主管理
            if (!isRunning) {
                pos.setStopLossPrice(newSlPrice);
                persistPositionQuietly(pos);
                log.info("【修改止损】{} 策略已停止，仅更新本地参考止损价为 {}，不向交易所提交任何委托",
                        pos.getSymbol(), newSlPrice);
                continue;
            }

            PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluateLivePosition(pos);
            BigDecimal netRoi = eval != null ? eval.getNetPnlPct() : null;
            boolean alreadyBreached = netRoi != null && netRoi.compareTo(newHardStopLossPct.negate()) <= 0;
            if (alreadyBreached) {
                log.warn("【修改止损立即平仓】{} 当前净收益率 {}% 已达新止损线 -{}%，立即执行市价止损",
                        pos.getSymbol(),
                        netRoi.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                        newHardStopLossPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
                closePosition(pos, "STOP_LOSS_CONFIG_UPDATED");
                continue;
            }

            ExchangeGateway posGateway = pos.getExchangeType() != null
                    ? gatewayFactory.getGateway(pos.getExchangeType())
                    : gateway;
            ExchangeOrderResult slResult = posGateway.replaceStopLossOrder(
                    pos.getSymbol(), pos.getSide(), pos.getQuantity(), newSlPrice
            );
            if (slResult != null && slResult.isSuccess()) {
                pos.setStopLossPrice(slResult.getStopLossPrice() != null ? slResult.getStopLossPrice() : newSlPrice);
                pos.setStopLossOrderId(slResult.getStopLossOrderId());
                pos.setExchangeSlSynced(1);
                tradingPositionMapper.updateById(pos);
                livePositionSyncService.invalidateCache(posGateway.getExchangeType());
            } else {
                pos.setStopLossPrice(newSlPrice);
                pos.setExchangeSlSynced(0);
                tradingPositionMapper.updateById(pos);
            }
        }
    }

    /**
     * 应用启动就绪后执行一次全量实盘持仓与订单历史对账，并将宽松的历史止损单收紧至当前配置阈值
     */
    @EventListener(ApplicationReadyEvent.class)
    public void reconcileExchangeDataOnBoot() {
        CompletableFuture.runAsync(() -> {
            try {
                ExchangeGateway gateway = gatewayFactory.getLiveGateway();
                List<TradingPosition> activePositions = new ArrayList<>(
                        tradingPositionMapper.selectList(new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN"))
                );
                livePositionSyncService.syncPositions(gateway, activePositions, true);
                exchangeOrderSyncService.syncOrdersIfNeeded(gateway, true);
                forceRefreshTodayPnl(gateway.getAccountBalanceUsdt());

                StrategyConfig config = getOrCreateConfig();
                if ("RUNNING".equalsIgnoreCase(config.getStatus())) {
                    BigDecimal targetHardSl = hardStopLossRule.resolveHardStopLossPct(config);
                    tightenLooserStopLossOrders(gateway, activePositions, targetHardSl);
                    log.info("【启动实盘对账完成】当前活动持仓 {} 笔，硬止损配置 -{}%",
                            activePositions.stream().filter(p -> "OPEN".equalsIgnoreCase(p.getStatus())).count(),
                            targetHardSl.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
                } else {
                    // 策略处于停止状态：不向交易所提交任何委托，避免误删用户停机期间手动挂出的止损单
                    log.info("【启动实盘对账完成】策略处于 STOPPED，自动开仓与止盈止损保持关闭，仓位由用户自主管理");
                }
            } catch (Exception e) {
                log.warn("【启动实盘对账异常】: {}", e.getMessage());
            }
        });
    }

    /**
     * 后台定期对账（即使策略处于 STOPPED 状态也保持本地持仓与历史订单和交易所完全一致）
     */
    @Scheduled(fixedRate = 30000, initialDelay = 30000)
    public void scheduledBackgroundReconcile() {
        StrategyConfig config = getOrCreateConfig();
        if ("RUNNING".equalsIgnoreCase(config.getStatus())) {
            return;
        }
        try {
            ExchangeGateway gateway = gatewayFactory.getLiveGateway();
            List<TradingPosition> activePositions = new ArrayList<>(
                    tradingPositionMapper.selectList(new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN"))
            );
            livePositionSyncService.syncPositions(gateway, activePositions, true);
            exchangeOrderSyncService.syncOrdersIfNeeded(gateway, false);
        } catch (Exception e) {
            log.debug("【后台定期对账异常】: {}", e.getMessage());
        }
    }

    private void tightenLooserStopLossOrders(
            ExchangeGateway gateway,
            List<TradingPosition> activePositions,
            BigDecimal targetHardSl
    ) {
        for (TradingPosition pos : activePositions) {
            if (!"OPEN".equalsIgnoreCase(pos.getStatus()) || pos.getEntryPrice() == null
                    || pos.getEntryPrice().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            int lev = (pos.getLeverage() != null && pos.getLeverage() > 0) ? pos.getLeverage() : 5;
            BigDecimal adjustedPct = hardStopLossRule.adjustForRoundTripFee(targetHardSl, lev);
            BigDecimal expectedSl = hardStopLossRule.calculateStopLossPrice(
                    pos.getSide(), pos.getEntryPrice(), lev, adjustedPct
            );
            if (expectedSl == null || expectedSl.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal curSl = pos.getStopLossPrice();
            boolean isLong = "LONG".equalsIgnoreCase(pos.getSide());
            boolean needsTighten = curSl == null || curSl.compareTo(BigDecimal.ZERO) <= 0
                    || (isLong && curSl.compareTo(expectedSl.multiply(new BigDecimal("0.995"))) < 0)
                    || (!isLong && curSl.compareTo(expectedSl.multiply(new BigDecimal("1.005"))) > 0);
            if (!needsTighten) {
                continue;
            }
            PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluateLivePosition(pos);
            if (eval.getNetPnlPct() != null && eval.getNetPnlPct().compareTo(targetHardSl.negate()) <= 0) {
                continue;
            }
            ExchangeGateway posGateway = pos.getExchangeType() != null
                    ? gatewayFactory.getGateway(pos.getExchangeType())
                    : gateway;
            ExchangeOrderResult slResult = posGateway.replaceStopLossOrder(
                    pos.getSymbol(), pos.getSide(), pos.getQuantity(), expectedSl
            );
            if (slResult != null && slResult.isSuccess()) {
                pos.setStopLossPrice(slResult.getStopLossPrice() != null ? slResult.getStopLossPrice() : expectedSl);
                pos.setStopLossOrderId(slResult.getStopLossOrderId());
                pos.setExchangeSlSynced(1);
                tradingPositionMapper.updateById(pos);
                livePositionSyncService.invalidateCache(posGateway.getExchangeType());
            }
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
        List<TradingPosition> activePositions = new ArrayList<>(tradingPositionMapper.selectList(posWrapper));

        // 1.5 双向同步交易所真实持仓快照与订单对账（即使本地 OPEN 为空也要拉取交易所实时持仓纳入监控）
        livePositionSyncService.syncPositions(gateway, activePositions, true);
        exchangeOrderSyncService.syncOrdersIfNeeded(gateway, false);
        activePositions = activePositions.stream()
                .filter(p -> "OPEN".equalsIgnoreCase(p.getStatus()))
                .collect(Collectors.toList());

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
                            || (p.getPeakPnlPct() != null && p.getPeakPnlPct().compareTo(new BigDecimal("0.05")) >= 0));
            currentState.set(anyLocked ? StrategyState.PROFIT_LADDER_LOCKED : StrategyState.MONITORING_NORMAL);
        }

        // 4. 并发多持仓与新机会扫描：检查持仓数量是否未达上限 (默认 2)
        int maxPositions = (config.getMaxActivePositions() != null && config.getMaxActivePositions() > 0)
                ? config.getMaxActivePositions() : 2;
        int currentHoldingCount = activePositions != null ? activePositions.size() : 0;

        if (currentHoldingCount < maxPositions) {
            Set<String> holdingSymbols = (activePositions != null)
                    ? activePositions.stream().map(TradingPosition::getSymbol).collect(Collectors.toSet())
                    : Collections.emptySet();
            scanAndExecuteNewTrade(gateway, config, holdingSymbols);
        }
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

        // 资金费率按 UTC 00:00 / 08:00 / 16:00 周期性结算（而不是"开仓时间 + 8h"）
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime lastFundingBoundary = resolveLastFundingBoundaryUtc(nowUtc);
        if (position.getLastFundingTime() == null) {
            position.setLastFundingTime(nowUtc);
        } else if (position.getLastFundingTime().isAfter(nowUtc)) {
            // 兼容旧数据：历史版本按系统时区写入，可能比 UTC "超前"，先归一到当前 UTC
            position.setLastFundingTime(nowUtc);
        } else if (position.getLastFundingTime().isBefore(lastFundingBoundary)) {
            BigDecimal singleFundingFee = pnlCalculator.calculateSingleFundingSettlement(
                    position.getSide(), currentPrice, position.getQuantity(), fundingRate
            );
            BigDecimal currentAccumulated = position.getAccumulatedFundingFee() != null ? position.getAccumulatedFundingFee() : BigDecimal.ZERO;
            position.setAccumulatedFundingFee(currentAccumulated.add(singleFundingFee));
            position.setLastFundingTime(lastFundingBoundary);
            log.info("【资金费率周期结算】交易对: {}, 结算点: {} UTC, 费率: {}%, 本次结算金额: {} USDT, 累计资金费: {} USDT",
                    symbol, lastFundingBoundary, fundingRate.multiply(BigDecimal.valueOf(100)), singleFundingFee, position.getAccumulatedFundingFee());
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
            // 停止瞬间可能正好处在 tick 执行中，落库状态已变为 STOPPED 时绝不继续自动平仓
            if (!isStrategyRunning()) {
                log.info("【持仓监控】{} ({}) 已触发止损条件，但策略已停止，跳过自动止损并交还用户手动处理",
                        symbol, position.getSide());
                return;
            }
            closePosition(position, "STOP_LOSS_ATR_OR_10PCT");
            coinScanner.putCooldown(symbol, STOP_LOSS_COOLDOWN_MS, "触发止损平仓(冷却60分钟)");
            currentState.set(StrategyState.SCANNING);
            return;
        }

        // 3. 检查阶梯双轨止盈 (+5% 起步，止盈线 = max(档位-1%, 峰值-2%)；已移除 +5%→+4% 提前保本)
        long snapshotFetchedAtMs = livePositionSyncService.getLastSnapshotFetchedAtMs(gateway);
        boolean isDuplicateCachedSnapshot = position.getId() != null && snapshotFetchedAtMs > 0L
                && Objects.equals(lastLadderSnapshotMs.get(position.getId()), snapshotFetchedAtMs);
        if (!isDuplicateCachedSnapshot) {
            if (position.getId() != null && snapshotFetchedAtMs > 0L) {
                lastLadderSnapshotMs.put(position.getId(), snapshotFetchedAtMs);
            }
            LadderRetraceProfitRule.EvaluationResult ladderResult = ladderRule.evaluate(position, currentNetRoi);
            position.setHighestLadderTier(ladderResult.newTier);
            position.setRetraceCount(ladderResult.newRetraceCount);

            if (ladderResult.shouldClose) {
                if (!isStrategyRunning()) {
                    log.info("【持仓监控】{} ({}) 已触发移动止盈条件，但策略已停止，跳过自动止盈并交还用户手动处理",
                            symbol, position.getSide());
                    return;
                }
                closePosition(position, ladderResult.triggerReason);
                coinScanner.putCooldown(symbol, TAKE_PROFIT_COOLDOWN_MS, "触发移动止盈/保本平仓(冷却15分钟)");
                currentState.set(StrategyState.SCANNING);
                return;
            }
        }

        boolean profitProtected = (position.getHighestLadderTier() != null && position.getHighestLadderTier().compareTo(new BigDecimal("0.05")) >= 0)
                || (position.getPeakPnlPct() != null && position.getPeakPnlPct().compareTo(new BigDecimal("0.05")) >= 0);
        if (profitProtected) {
            currentState.set(StrategyState.PROFIT_LADDER_LOCKED);
        } else {
            currentState.set(StrategyState.MONITORING_NORMAL);
        }

        tradingPositionMapper.updateById(position);
    }

    private LocalDateTime resolveLastFundingBoundaryUtc(LocalDateTime nowUtc) {
        LocalDateTime dayStart = nowUtc.toLocalDate().atStartOfDay();
        LocalDateTime last = dayStart.minusHours(8);
        if (!dayStart.isAfter(nowUtc)) {
            last = dayStart;
        }
        if (!dayStart.plusHours(8).isAfter(nowUtc)) {
            last = dayStart.plusHours(8);
        }
        if (!dayStart.plusHours(16).isAfter(nowUtc)) {
            last = dayStart.plusHours(16);
        }
        return last;
    }

    private void scanAndExecuteNewTrade(ExchangeGateway gateway, StrategyConfig config, Set<String> holdingSymbols) {
        if (config.getTargetSymbols() == null || config.getTargetSymbols().trim().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lossPauseUntilMs > now) {
            log.debug("【连亏暂停】连续亏损保护生效中，暂停新开仓，剩余 {} 秒", (lossPauseUntilMs - now) / 1000);
            return;
        }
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
            // 研判结果为 HOLD 观望防守或风控拦截，加入 60 秒轮巡观察冷却
            log.info("【候选币轮巡调度】币种: {} 决策为 HOLD 观望，加入 60 秒冷却，下一轮调度其他候选币", selectedSymbol);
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

        // 注释：实际下单杠杆 = min(面板倍数, 面板止损与当前波动率反推的可行上限)
        //      只在"止损距离会被盘口噪声扫穿"时收敛，不放大杠杆、不拦截开单
        int panelLeverage = (config.getLeverage() != null && config.getLeverage() > 0)
                ? Math.max(1, Math.min(QuantBrainService.MAX_LEVERAGE_LIMIT, config.getLeverage()))
                : 5;
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        List<KlineTimeframe> executionTimeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext executionContext = marketDataService.getMultiTimeframeContext(symbol, executionTimeframes);
        int leverage = hardStopLossRule.resolveFeasibleLeverage(panelLeverage, hardStopLossPct, executionContext);
        BigDecimal totalQuote = marginToUse.multiply(BigDecimal.valueOf(leverage));
        BigDecimal quantity = totalQuote.divide(price, 4, RoundingMode.HALF_UP);

        if (quantity.compareTo(BigDecimal.ZERO) <= 0) return;

        String side = "BUY_LONG".equalsIgnoreCase(decision.getDecision()) ? "BUY" : "SELL";
        String posSide = "BUY".equals(side) ? "LONG" : "SHORT";
        BigDecimal atrStopLossPct = hardStopLossRule.resolveExchangeStopLossPct(leverage, hardStopLossPct);
        BigDecimal estStopLossPrice = hardStopLossRule.calculateStopLossPrice(posSide, price, leverage, atrStopLossPct);

        // P0-2: 下单前用面板杠杆口径 + 最新行情再次校验空间，防止研判后价格漂移
        // 注释：这里刻意不传收敛后的 leverage，避免"杠杆收敛 → 止损变宽 → 空间门槛变严"而变相减少开单
        String spaceReject = quantBrainService.checkEntrySpaceAtExecution(
                symbol, decision.getDecision(), panelLeverage, hardStopLossPct);
        if (spaceReject != null) {
            log.info("【开仓空间二次校验拦截】symbol={}, reason={}", symbol, spaceReject);
            quantBrainService.markExecutionFailure(symbol, spaceReject);
            coinScanner.putCooldown(symbol, HOLD_OR_INTERCEPT_COOLDOWN_MS, "开仓空间二次校验拦截");
            currentState.set(StrategyState.SCANNING);
            return;
        }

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
            newPos.setLastFundingTime(LocalDateTime.now(ZoneOffset.UTC));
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

            // 注释：对账线程可能在开仓落库前抢先建档同一笔持仓，这里合并到已有记录，避免重复持仓与重复平仓
            // 时间：2026/12/8
            // 作者：郭翰林
            TradingPosition racedPosition = tradingPositionMapper.selectOne(
                    new LambdaQueryWrapper<TradingPosition>()
                            .eq(TradingPosition::getStatus, "OPEN")
                            .eq(TradingPosition::getSymbol, symbol)
                            .eq(TradingPosition::getSide, posSide)
                            .ge(TradingPosition::getOpenTime, LocalDateTime.now().minusMinutes(2))
                            .orderByDesc(TradingPosition::getId)
                            .last("LIMIT 1")
            );
            if (racedPosition != null && racedPosition.getId() != null) {
                newPos.setId(racedPosition.getId());
                newPos.setCreateTime(racedPosition.getCreateTime());
                tradingPositionMapper.updateById(newPos);
                log.warn("【开仓落库】检测到对账线程抢先建档，已合并到持仓 id={}: symbol={}, side={}",
                        racedPosition.getId(), symbol, posSide);
            } else {
                tradingPositionMapper.insert(newPos);
            }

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

            // 开仓成交瞬间用户可能已点击停止：立即撤销刚同步的交易所止损，仓位交还用户手动管理
            if (!isStrategyRunning()) {
                if (slSynced) {
                    try {
                        gateway.cancelStopLossOrders(symbol);
                    } catch (Exception e) {
                        log.warn("【开仓完成】撤销 {} 交易所止损条件单异常: {}", symbol, e.getMessage());
                    }
                }
                if (newPos.getId() != null) {
                    tradingPositionMapper.update(null, new LambdaUpdateWrapper<TradingPosition>()
                            .eq(TradingPosition::getId, newPos.getId())
                            .set(TradingPosition::getExchangeSlSynced, 0)
                            .set(TradingPosition::getStopLossOrderId, null));
                }
                currentState.set(StrategyState.STOPPED);
                log.info("【开仓完成】{} 开仓期间策略已被停止，已撤销交易所止损条件单，仓位交还用户手动管理", symbol);
                return;
            }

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
            if (isOrderStateUnknown(result)) {
                // 查询失败不等于未成交：立即触发一次双向对账，确认交易所是否已真实成交并纳入风控托管，
                // 避免出现「交易所有仓、本地无记录」的孤儿仓被后续同步逻辑误恢复
                log.warn("【开仓状态未知】{} 交易所订单状态无法确认，立即触发双向对账确认仓位", symbol);
                triggerImmediatePositionReconcile(gateway);
                coinScanner.putCooldown(symbol, 15 * 1000L, "开仓状态未知，等待对账确认");
                quantBrainService.markExecutionFailure(symbol, errMsg);
                currentState.set(StrategyState.SCANNING);
                return;
            }
            long cooldownMs = isUnsupportedInstrumentError(errMsg) ? 10 * 60 * 1000L : 2 * 60 * 1000L;
            coinScanner.putCooldown(symbol, cooldownMs, "开仓下单失败: " + errMsg);
            quantBrainService.markExecutionFailure(symbol, errMsg);
            currentState.set(StrategyState.SCANNING);
        }
    }

    private boolean isOrderStateUnknown(ExchangeOrderResult result) {
        return result != null && "UNKNOWN".equalsIgnoreCase(result.getStatus());
    }

    /**
     * 开仓结果无法确认时立即执行一次双向持仓对账，让交易所真实成交的仓位尽快纳入本地风控托管
     */
    private void triggerImmediatePositionReconcile(ExchangeGateway gateway) {
        try {
            List<TradingPosition> activePositions = new ArrayList<>(
                    tradingPositionMapper.selectList(new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN")));
            livePositionSyncService.syncPositions(gateway, activePositions, true);
        } catch (Exception e) {
            log.warn("【开仓状态未知】立即对账异常: {}", e.getMessage());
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

    private boolean closePosition(TradingPosition position, String reason) {
        if (position.getId() != null) {
            lastLadderSnapshotMs.remove(position.getId());
        }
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
            return false;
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

        BigDecimal closePrice = (result.getAvgPrice() != null && result.getAvgPrice().compareTo(BigDecimal.ZERO) > 0)
                ? result.getAvgPrice()
                : position.getMarkPrice();
        BigDecimal closedQty = (result.getExecutedQty() != null && result.getExecutedQty().compareTo(BigDecimal.ZERO) > 0)
                ? result.getExecutedQty()
                : position.getQuantity();
        BigDecimal actualCloseFee = (result.getFee() != null && result.getFee().compareTo(BigDecimal.ZERO) > 0)
                ? result.getFee()
                : pnlCalculator.calculateTakerFee(closePrice, closedQty);

        BigDecimal openFee = position.getOpenFee() != null ? position.getOpenFee() : BigDecimal.ZERO;
        BigDecimal totalFee = openFee.add(actualCloseFee);
        BigDecimal accumulatedFunding = position.getAccumulatedFundingFee() != null ? position.getAccumulatedFundingFee() : BigDecimal.ZERO;

        BigDecimal calculatedGross = pnlCalculator.calculateGrossPnl(
                position.getSide(), position.getEntryPrice(), closePrice, closedQty
        );
        BigDecimal grossRealizedPnl = (result.getRealizedPnl() != null && result.getRealizedPnl().compareTo(BigDecimal.ZERO) != 0)
                ? result.getRealizedPnl()
                : calculatedGross;
        BigDecimal grossRealizedPnlPct = (position.getMarginAmount() != null && position.getMarginAmount().compareTo(BigDecimal.ZERO) > 0)
                ? grossRealizedPnl.divide(position.getMarginAmount(), 4, RoundingMode.HALF_UP)
                : (position.getUnrealizedPnlPct() != null ? position.getUnrealizedPnlPct() : BigDecimal.ZERO);

        BigDecimal netRealizedPnl = grossRealizedPnl.subtract(totalFee).subtract(accumulatedFunding).setScale(4, RoundingMode.HALF_UP);
        updateLossStreak(reason, netRealizedPnl);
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
        orderRecord.setQuantity(closedQty);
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

        // 平仓成交后同步交易所结算明细（含资金费/手续费）并立即刷新今日累计盈亏缓存
        // 对账失败不应影响平仓结果判定，也不应中断批量平仓流程，因此仅记录告警
        try {
            exchangeOrderSyncService.syncOrdersIfNeeded(gateway, true);
            BigDecimal balance = gateway.getAccountBalanceUsdt();
            forceRefreshTodayPnl(balance);
        } catch (Exception e) {
            log.warn("【平仓后对账】交易对 {} 结算明细同步异常，不影响平仓结果: {}", position.getSymbol(), e.getMessage());
        }

        log.info("【平仓成功】交易对: {}, 原因: {}, 毛盈亏: {} USDT, 净盈亏: {} USDT, 净收益率: {}% (双边手续费: {} USDT, 累计资金费: {} USDT)",
                position.getSymbol(), reason, grossRealizedPnl, netRealizedPnl,
                netRealizedPnlPct.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP),
                totalFee, accumulatedFunding);
        return true;
    }

    /**
     * 更新连续亏损计数；连续自动亏损达到阈值后暂停新开仓。
     * 只统计自动止损/止盈平仓，手动平仓与急停不计入。
     */
    private void updateLossStreak(String reason, BigDecimal netPnl) {
        if (!isAutoExitReason(reason) || netPnl == null) {
            return;
        }
        if (netPnl.compareTo(BigDecimal.ZERO) < 0) {
            int losses = consecutiveLosses.incrementAndGet();
            if (losses >= MAX_CONSECUTIVE_LOSSES) {
                lossPauseUntilMs = System.currentTimeMillis() + LOSS_PAUSE_MS;
                consecutiveLosses.set(0);
                log.warn("【连亏暂停】连续 {} 笔自动平仓亏损，暂停新开仓 {} 分钟",
                        MAX_CONSECUTIVE_LOSSES, LOSS_PAUSE_MS / 60_000);
            } else {
                log.info("【连亏计数】当前连续亏损 {} 笔，达到 {} 笔将暂停开仓", losses, MAX_CONSECUTIVE_LOSSES);
            }
        } else {
            consecutiveLosses.set(0);
        }
    }

    private boolean isAutoExitReason(String reason) {
        if (reason == null) {
            return false;
        }
        return reason.startsWith("STOP_LOSS")
                || reason.startsWith("LADDER_TAKE_PROFIT")
                || reason.startsWith("BREAKEVEN");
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
            config.setHardStopLossPct(HardStopLossRule.DEFAULT_STOP_LOSS_PCT);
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
