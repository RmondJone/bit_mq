package com.bitmq.strategy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangeOrderHistoryItem;
import com.bitmq.exchange.model.ExchangePositionHistoryItem;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 实盘历史订单与交易所成交流水对账同步服务
 * 保证本地 t_trade_order 的成交均价、数量、手续费、资金费、毛/净实现盈亏与交易所 100% 一致
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExchangeOrderSyncService {

    private static final long SYNC_MIN_INTERVAL_MS = 15_000L;
    private static final long MATCH_MAX_TIME_DIFF_SECONDS = 2400L;

    private final TradeOrderMapper tradeOrderMapper;
    private final PositionPnLCalculator pnlCalculator;

    private final ConcurrentHashMap<String, Long> lastSyncAtMsByExchange = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> syncLocksByExchange = new ConcurrentHashMap<>();

    public void syncOrdersIfNeeded(ExchangeGateway gateway, boolean force) {
        if (gateway == null || gateway.getExchangeType() == null) {
            return;
        }
        String exchangeType = gateway.getExchangeType().toUpperCase();
        long now = System.currentTimeMillis();
        Long lastSync = lastSyncAtMsByExchange.get(exchangeType);
        if (!force && lastSync != null && (now - lastSync) < SYNC_MIN_INTERVAL_MS) {
            return;
        }

        Object lock = syncLocksByExchange.computeIfAbsent(exchangeType, k -> new Object());
        synchronized (lock) {
            now = System.currentTimeMillis();
            lastSync = lastSyncAtMsByExchange.get(exchangeType);
            if (!force && lastSync != null && (now - lastSync) < SYNC_MIN_INTERVAL_MS) {
                return;
            }

            Optional<List<ExchangeOrderHistoryItem>> ordHistOpt = gateway.fetchRecentOrderHistory(50);
            if (ordHistOpt.isEmpty()) {
                return;
            }
            List<ExchangeOrderHistoryItem> exchangeHistoryOrders = ordHistOpt.get();
            List<ExchangeOrderHistoryItem> exchangePendingOrders = gateway.fetchPendingOrders().orElse(List.of());
            List<ExchangePositionHistoryItem> exchangePosHistory = gateway.fetchRecentPositionHistory(50).orElse(List.of());

            doReconcile(exchangeType, exchangeHistoryOrders, exchangePendingOrders, exchangePosHistory);
            lastSyncAtMsByExchange.put(exchangeType, System.currentTimeMillis());
        }
    }

    public boolean isOrderUnfilledOrCanceledOnExchange(ExchangeGateway gateway, String orderId) {
        if (gateway == null || isEmpty(orderId)) {
            return false;
        }
        List<ExchangeOrderHistoryItem> pending = gateway.fetchPendingOrders().orElse(List.of());
        for (ExchangeOrderHistoryItem item : pending) {
            if (orderId.equals(item.getOrderId())) {
                return item.getFilledQuantity() == null || item.getFilledQuantity().compareTo(BigDecimal.ZERO) <= 0;
            }
        }
        Optional<List<ExchangeOrderHistoryItem>> histOpt = gateway.fetchRecentOrderHistory(50);
        if (histOpt.isPresent()) {
            for (ExchangeOrderHistoryItem item : histOpt.get()) {
                if (orderId.equals(item.getOrderId())) {
                    return "CANCELED".equalsIgnoreCase(item.getStatus())
                            && (item.getFilledQuantity() == null || item.getFilledQuantity().compareTo(BigDecimal.ZERO) <= 0);
                }
            }
        }
        return false;
    }

    private void doReconcile(
            String exchangeType,
            List<ExchangeOrderHistoryItem> historyOrders,
            List<ExchangeOrderHistoryItem> pendingOrders,
            List<ExchangePositionHistoryItem> positionHistory
    ) {
        Map<String, ExchangeOrderHistoryItem> exOrderMap = new HashMap<>();
        for (ExchangeOrderHistoryItem item : historyOrders) {
            if (!isEmpty(item.getOrderId())) {
                exOrderMap.put(item.getOrderId(), item);
            }
        }
        for (ExchangeOrderHistoryItem item : pendingOrders) {
            if (!isEmpty(item.getOrderId())) {
                exOrderMap.putIfAbsent(item.getOrderId(), item);
            }
        }

        List<TradeOrder> localOrders = tradeOrderMapper.selectList(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getExchangeType, exchangeType)
                        .orderByDesc(TradeOrder::getCreateTime)
                        .orderByDesc(TradeOrder::getId)
                        .last("LIMIT 120")
        );

        Set<String> matchedExchangeOrderIds = new HashSet<>();
        Set<Long> canceledOpenIds = new HashSet<>();

        // 1. 先核对真实订单号存在的记录，识别交易所未成交/已撤销的假单
        for (TradeOrder local : localOrders) {
            if (isEmpty(local.getOrderId())) {
                continue;
            }
            ExchangeOrderHistoryItem exOrder = exOrderMap.get(local.getOrderId());
            if (exOrder == null) {
                continue;
            }
            matchedExchangeOrderIds.add(exOrder.getOrderId());

            boolean isFilled = "FILLED".equalsIgnoreCase(exOrder.getStatus())
                    && exOrder.getFilledQuantity() != null
                    && exOrder.getFilledQuantity().compareTo(BigDecimal.ZERO) > 0;
            if (!isFilled) {
                if (!"CANCELED".equalsIgnoreCase(local.getStatus())) {
                    local.setStatus("CANCELED");
                    tradeOrderMapper.updateById(local);
                    log.info("【订单对账修正】订单未实际成交，标记为 CANCELED: id={}, symbol={}, action={}, orderId={}",
                            local.getId(), local.getSymbol(), local.getAction(), local.getOrderId());
                }
                if ("OPEN".equalsIgnoreCase(local.getAction()) && local.getId() != null) {
                    canceledOpenIds.add(local.getId());
                }
                continue;
            }

            boolean changed = reconcileLocalFilledOrder(local, exOrder, positionHistory);
            if (changed) {
                tradeOrderMapper.updateById(local);
            }
        }

        // 2. 处理由旧对账机制生成的 EX_ / CLS_ 占位平仓单（若前置开仓单已撤单则一起标记撤单，否则尝试匹配真实成交）
        for (TradeOrder local : localOrders) {
            if (isEmpty(local.getOrderId()) || !local.getOrderId().startsWith("EX_")) {
                continue;
            }
            if ("CANCELED".equalsIgnoreCase(local.getStatus())) {
                continue;
            }
            TradeOrder relatedOpen = findPreviousOpenOrder(localOrders, local);
            if (relatedOpen != null && ("CANCELED".equalsIgnoreCase(relatedOpen.getStatus()) || canceledOpenIds.contains(relatedOpen.getId()))) {
                local.setStatus("CANCELED");
                tradeOrderMapper.updateById(local);
                log.info("【订单对账修正】前置开仓单未成交，同步作废衍生假平仓单: id={}, symbol={}, orderId={}",
                        local.getId(), local.getSymbol(), local.getOrderId());
                continue;
            }

            ExchangeOrderHistoryItem matchedClose = findUnmatchedCloseOrder(local, historyOrders, matchedExchangeOrderIds);
            if (matchedClose != null) {
                matchedExchangeOrderIds.add(matchedClose.getOrderId());
                local.setOrderId(matchedClose.getOrderId());
                if (!isEmpty(matchedClose.getClientOrderId())) {
                    local.setClientOrderId(matchedClose.getClientOrderId());
                }
                reconcileLocalFilledOrder(local, matchedClose, positionHistory);
                tradeOrderMapper.updateById(local);
            }
        }

        // 3. 补录交易所已成交但本地漏记的历史订单（例如交易所止损单成交或手工开平仓）
        LocalDateTime earliestLocalTime = localOrders.isEmpty()
                ? LocalDateTime.now().minusDays(3)
                : localOrders.get(localOrders.size() - 1).getCreateTime();
        for (ExchangeOrderHistoryItem exOrder : historyOrders) {
            if (!"FILLED".equalsIgnoreCase(exOrder.getStatus())
                    || exOrder.getFilledQuantity() == null
                    || exOrder.getFilledQuantity().compareTo(BigDecimal.ZERO) <= 0
                    || isEmpty(exOrder.getOrderId())) {
                continue;
            }
            if (matchedExchangeOrderIds.contains(exOrder.getOrderId())) {
                continue;
            }
            if (earliestLocalTime != null && exOrder.getUpdateTime() != null
                    && exOrder.getUpdateTime().isBefore(earliestLocalTime.minusMinutes(5))) {
                continue;
            }
            Long existsCount = tradeOrderMapper.selectCount(
                    new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getExchangeType, exchangeType)
                            .eq(TradeOrder::getOrderId, exOrder.getOrderId())
            );
            if (existsCount != null && existsCount > 0) {
                continue;
            }
            insertMissingExchangeOrder(exchangeType, exOrder, positionHistory);
        }
    }

    private boolean reconcileLocalFilledOrder(
            TradeOrder local,
            ExchangeOrderHistoryItem exOrder,
            List<ExchangePositionHistoryItem> positionHistory
    ) {
        boolean changed = false;
        if (!"FILLED".equalsIgnoreCase(local.getStatus())) {
            local.setStatus("FILLED");
            changed = true;
        }
        if (isPositive(exOrder.getAvgPrice()) && !decimalsEqual(local.getPrice(), exOrder.getAvgPrice())) {
            local.setPrice(exOrder.getAvgPrice());
            changed = true;
        }
        if (isPositive(exOrder.getFilledQuantity()) && !decimalsEqual(local.getQuantity(), exOrder.getFilledQuantity())) {
            local.setQuantity(exOrder.getFilledQuantity());
            changed = true;
        }
        if (exOrder.getUpdateTime() != null && (local.getCreateTime() == null
                || Math.abs(Duration.between(local.getCreateTime(), exOrder.getUpdateTime()).getSeconds()) > 15)) {
            local.setCreateTime(exOrder.getUpdateTime());
            changed = true;
        }

        if ("OPEN".equalsIgnoreCase(local.getAction())) {
            if (isPositive(exOrder.getAvgPrice()) && !decimalsEqual(local.getEntryPrice(), exOrder.getAvgPrice())) {
                local.setEntryPrice(exOrder.getAvgPrice());
                changed = true;
            }
            if (exOrder.getFee() != null && exOrder.getFee().compareTo(BigDecimal.ZERO) > 0
                    && !decimalsEqual(local.getFee(), exOrder.getFee())) {
                local.setFee(exOrder.getFee());
                local.setNetRealizedPnl(exOrder.getFee().negate());
                changed = true;
            }
            return changed;
        }

        // CLOSE 平仓订单：优先匹配交易所历史仓位结算数据
        ExchangePositionHistoryItem posHist = findMatchingPositionHistory(
                local.getSymbol(), local.getPositionSide(), exOrder.getUpdateTime(), positionHistory
        );
        if (posHist != null) {
            if (isPositive(posHist.getOpenAvgPrice()) && !decimalsEqual(local.getEntryPrice(), posHist.getOpenAvgPrice())) {
                local.setEntryPrice(posHist.getOpenAvgPrice());
                changed = true;
            }
            if (posHist.getTotalFee() != null && !decimalsEqual(local.getFee(), posHist.getTotalFee())) {
                local.setFee(posHist.getTotalFee());
                changed = true;
            }
            if (posHist.getFundingFee() != null && !decimalsEqual(local.getFundingFee(), posHist.getFundingFee())) {
                local.setFundingFee(posHist.getFundingFee());
                changed = true;
            }
            BigDecimal grossPnl = posHist.getGrossPnl();
            if (grossPnl != null && !decimalsEqual(local.getRealizedPnl(), grossPnl)) {
                local.setRealizedPnl(grossPnl);
                changed = true;
            }
            BigDecimal netPnl = posHist.getNetRealizedPnl();
            if (netPnl != null && !decimalsEqual(local.getNetRealizedPnl(), netPnl)) {
                local.setNetRealizedPnl(netPnl);
                changed = true;
            }
            // 交易所 pnlRatio 为毛盈亏比例(未扣手续费/资金费)，只能作为毛收益率参考，禁止覆盖净收益率
            BigDecimal margin = computeMarginFromPosHistory(posHist);
            if (isPositive(margin)) {
                if (grossPnl != null) {
                    BigDecimal grossPct = grossPnl.divide(margin, 4, RoundingMode.HALF_UP);
                    if (!decimalsEqual(local.getRealizedPnlPct(), grossPct)) {
                        local.setRealizedPnlPct(grossPct);
                        changed = true;
                    }
                }
                if (netPnl != null) {
                    BigDecimal netPct = netPnl.divide(margin, 4, RoundingMode.HALF_UP);
                    if (!decimalsEqual(local.getNetRealizedPnlPct(), netPct)) {
                        local.setNetRealizedPnlPct(netPct);
                        changed = true;
                    }
                }
            } else if (posHist.getPnlRatio() != null && !decimalsEqual(local.getRealizedPnlPct(), posHist.getPnlRatio())) {
                local.setRealizedPnlPct(posHist.getPnlRatio());
                changed = true;
            }
            return changed;
        }

        // 无历史仓位汇总可匹配时，至少保证 realizedPnl 与 price 对齐且不为错误 0
        BigDecimal resolvedGross = resolveNonZeroClosePnl(local, exOrder);
        if (resolvedGross != null && !decimalsEqual(local.getRealizedPnl(), resolvedGross)) {
            local.setRealizedPnl(resolvedGross);
            BigDecimal fee = local.getFee() != null ? local.getFee() : (exOrder.getFee() != null ? exOrder.getFee() : BigDecimal.ZERO);
            BigDecimal funding = local.getFundingFee() != null ? local.getFundingFee() : BigDecimal.ZERO;
            local.setNetRealizedPnl(resolvedGross.subtract(fee).subtract(funding).setScale(4, RoundingMode.HALF_UP));
            changed = true;
        }
        return changed;
    }

    private void insertMissingExchangeOrder(
            String exchangeType,
            ExchangeOrderHistoryItem exOrder,
            List<ExchangePositionHistoryItem> positionHistory
    ) {
        ExchangePositionHistoryItem matchedPosHist = findMatchingPositionHistory(
                exOrder.getSymbol(), null, exOrder.getUpdateTime(), positionHistory
        );
        boolean isClose = exOrder.isReduceOnly()
                || (exOrder.getRealizedPnl() != null && exOrder.getRealizedPnl().compareTo(BigDecimal.ZERO) != 0)
                || (matchedPosHist != null && isCloseSideMatch(matchedPosHist.getSide(), exOrder.getSide()));

        String action = isClose ? "CLOSE" : "OPEN";
        String posSide;
        if ("LONG".equalsIgnoreCase(exOrder.getPositionSide()) || "SHORT".equalsIgnoreCase(exOrder.getPositionSide())) {
            posSide = exOrder.getPositionSide().toUpperCase();
        } else if (isClose && matchedPosHist != null) {
            posSide = matchedPosHist.getSide();
        } else if (isClose) {
            posSide = "SELL".equalsIgnoreCase(exOrder.getSide()) ? "LONG" : "SHORT";
        } else {
            posSide = "BUY".equalsIgnoreCase(exOrder.getSide()) ? "LONG" : "SHORT";
        }

        TradeOrder record = new TradeOrder();
        record.setExchangeType(exchangeType);
        record.setSymbol(exOrder.getSymbol());
        record.setOrderId(exOrder.getOrderId());
        record.setClientOrderId(exOrder.getClientOrderId());
        record.setSide(exOrder.getSide());
        record.setPositionSide(posSide);
        record.setAction(action);
        record.setOrderType(!isEmpty(exOrder.getOrderType()) ? exOrder.getOrderType() : "MARKET");
        record.setPrice(exOrder.getAvgPrice());
        record.setQuantity(exOrder.getFilledQuantity());
        record.setStatus("FILLED");
        record.setCreateTime(exOrder.getUpdateTime() != null ? exOrder.getUpdateTime() : LocalDateTime.now());

        if ("OPEN".equals(action)) {
            BigDecimal fee = exOrder.getFee() != null ? exOrder.getFee() : BigDecimal.ZERO;
            record.setEntryPrice(exOrder.getAvgPrice());
            record.setFee(fee);
            record.setFundingFee(BigDecimal.ZERO);
            record.setRealizedPnl(BigDecimal.ZERO);
            record.setRealizedPnlPct(BigDecimal.ZERO);
            record.setNetRealizedPnl(fee.negate());
            record.setNetRealizedPnlPct(BigDecimal.ZERO);
            record.setTriggerReason("EXCHANGE_SYNC_OPEN");
        } else {
            ExchangePositionHistoryItem posHist = findMatchingPositionHistory(
                    exOrder.getSymbol(), posSide, exOrder.getUpdateTime(), positionHistory
            );
            BigDecimal fee = posHist != null && posHist.getTotalFee() != null
                    ? posHist.getTotalFee()
                    : (exOrder.getFee() != null ? exOrder.getFee() : BigDecimal.ZERO);
            BigDecimal funding = posHist != null && posHist.getFundingFee() != null ? posHist.getFundingFee() : BigDecimal.ZERO;
            BigDecimal grossPnl = posHist != null && posHist.getGrossPnl() != null
                    ? posHist.getGrossPnl()
                    : (exOrder.getRealizedPnl() != null ? exOrder.getRealizedPnl() : BigDecimal.ZERO);
            BigDecimal netPnl = posHist != null && posHist.getNetRealizedPnl() != null
                    ? posHist.getNetRealizedPnl()
                    : grossPnl.subtract(fee).subtract(funding).setScale(4, RoundingMode.HALF_UP);
            BigDecimal entryPrice = posHist != null && isPositive(posHist.getOpenAvgPrice())
                    ? posHist.getOpenAvgPrice()
                    : exOrder.getAvgPrice();
            BigDecimal margin = posHist != null ? computeMarginFromPosHistory(posHist) : BigDecimal.ZERO;
            BigDecimal grossPct = isPositive(margin) ? grossPnl.divide(margin, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            // 净收益率统一按 净盈亏/保证金 计算，禁止用交易所毛口径 pnlRatio 冒充净收益率
            BigDecimal netPct = isPositive(margin) ? netPnl.divide(margin, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;

            record.setEntryPrice(entryPrice);
            record.setFee(fee);
            record.setFundingFee(funding);
            record.setRealizedPnl(grossPnl);
            record.setRealizedPnlPct(grossPct);
            record.setNetRealizedPnl(netPnl);
            record.setNetRealizedPnlPct(netPct);
            record.setTriggerReason("EXCHANGE_SYNC_CLOSE");
        }

        // 平仓流水去重：本地持仓对账可能已用止损单号等非真实成交单号预写了一条 CLOSE 流水，
        // 交易所同步随后又拿到真实成交单号补录。若同币种/方向/数量在相近时间已存在平仓记录，
        // 则用交易所真实数据修正原记录，避免同一次平仓被计入两次盈亏。
        if ("CLOSE".equals(action) && mergeIntoExistingCloseRecord(record)) {
            return;
        }

        tradeOrderMapper.insert(record);
        log.info("【订单对账补录】已从交易所同步缺失成交记录: symbol={}, action={}, side={}, orderId={}, price={}, qty={}",
                record.getSymbol(), record.getAction(), record.getPositionSide(), record.getOrderId(),
                record.getPrice(), record.getQuantity());
    }

    /**
     * 合并重复平仓流水：按「交易所 + 币种 + 方向 + 数量 + 时间窗」识别同一次平仓的另一条记录。
     * 命中时用交易所真实成交数据覆盖已有记录，而不是再插入一条。
     */
    private boolean mergeIntoExistingCloseRecord(TradeOrder record) {
        if (record.getSymbol() == null || record.getPositionSide() == null) {
            return false;
        }
        LocalDateTime anchor = record.getCreateTime() != null ? record.getCreateTime() : LocalDateTime.now();
        List<TradeOrder> candidates = tradeOrderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getExchangeType, record.getExchangeType())
                .eq(TradeOrder::getSymbol, record.getSymbol())
                .eq(TradeOrder::getPositionSide, record.getPositionSide())
                .eq(TradeOrder::getAction, "CLOSE")
                .ne(TradeOrder::getStatus, "CANCELED")
                .between(TradeOrder::getCreateTime, anchor.minusSeconds(120), anchor.plusSeconds(120))
                .orderByDesc(TradeOrder::getId)
                .last("LIMIT 5"));
        for (TradeOrder existing : candidates) {
            if (!isEmpty(existing.getOrderId()) && existing.getOrderId().equals(record.getOrderId())) {
                // 相同成交单号已存在，直接跳过插入
                return true;
            }
            if (!isSameQuantity(existing.getQuantity(), record.getQuantity())) {
                continue;
            }
            existing.setOrderId(record.getOrderId());
            existing.setClientOrderId(record.getClientOrderId());
            existing.setOrderType(record.getOrderType());
            existing.setEntryPrice(record.getEntryPrice());
            existing.setPrice(record.getPrice());
            existing.setQuantity(record.getQuantity());
            existing.setFee(record.getFee());
            existing.setFundingFee(record.getFundingFee());
            existing.setRealizedPnl(record.getRealizedPnl());
            existing.setRealizedPnlPct(record.getRealizedPnlPct());
            existing.setNetRealizedPnl(record.getNetRealizedPnl());
            existing.setNetRealizedPnlPct(record.getNetRealizedPnlPct());
            existing.setTriggerReason("EXCHANGE_SYNC_CLOSE");
            existing.setStatus("FILLED");
            tradeOrderMapper.updateById(existing);
            log.info("【订单对账补录】检测到重复平仓流水，已用交易所真实数据合并: id={}, symbol={}, orderId={}, qty={}",
                    existing.getId(), existing.getSymbol(), record.getOrderId(), record.getQuantity());
            return true;
        }
        return false;
    }

    private boolean isSameQuantity(BigDecimal left, BigDecimal right) {
        if (left == null || right == null
                || left.compareTo(BigDecimal.ZERO) == 0 || right.compareTo(BigDecimal.ZERO) == 0) {
            return false;
        }
        BigDecimal diff = left.subtract(right).abs();
        BigDecimal base = left.abs().max(right.abs());
        return diff.divide(base, 6, RoundingMode.HALF_UP).compareTo(new BigDecimal("0.01")) <= 0;
    }

    private BigDecimal resolveNonZeroClosePnl(TradeOrder local, ExchangeOrderHistoryItem exOrder) {
        if (exOrder.getRealizedPnl() != null && exOrder.getRealizedPnl().compareTo(BigDecimal.ZERO) != 0) {
            return exOrder.getRealizedPnl();
        }
        if (isPositive(local.getEntryPrice()) && isPositive(local.getPrice()) && isPositive(local.getQuantity())) {
            return pnlCalculator.calculateGrossPnl(local.getPositionSide(), local.getEntryPrice(), local.getPrice(), local.getQuantity());
        }
        return null;
    }

    private ExchangePositionHistoryItem findMatchingPositionHistory(
            String symbol,
            String side,
            LocalDateTime closeTime,
            List<ExchangePositionHistoryItem> positionHistory
    ) {
        if (positionHistory == null || positionHistory.isEmpty() || isEmpty(symbol) || closeTime == null) {
            return null;
        }
        ExchangePositionHistoryItem best = null;
        long bestDiff = Long.MAX_VALUE;
        for (ExchangePositionHistoryItem item : positionHistory) {
            if (!symbol.equalsIgnoreCase(item.getSymbol())) {
                continue;
            }
            if (!isEmpty(side) && !side.equalsIgnoreCase(item.getSide())) {
                continue;
            }
            if (item.getCloseTime() == null) {
                continue;
            }
            long diff = Math.abs(Duration.between(item.getCloseTime(), closeTime).getSeconds());
            if (diff <= MATCH_MAX_TIME_DIFF_SECONDS && diff < bestDiff) {
                bestDiff = diff;
                best = item;
            }
        }
        return best;
    }

    private ExchangeOrderHistoryItem findUnmatchedCloseOrder(
            TradeOrder local,
            List<ExchangeOrderHistoryItem> historyOrders,
            Set<String> matchedIds
    ) {
        if (local.getSymbol() == null || local.getCreateTime() == null) {
            return null;
        }
        for (ExchangeOrderHistoryItem item : historyOrders) {
            if (matchedIds.contains(item.getOrderId())) {
                continue;
            }
            if (!"FILLED".equalsIgnoreCase(item.getStatus())) {
                continue;
            }
            if (!local.getSymbol().equalsIgnoreCase(item.getSymbol())) {
                continue;
            }
            if (local.getSide() != null && !local.getSide().equalsIgnoreCase(item.getSide())) {
                continue;
            }
            if (item.getUpdateTime() != null
                    && Math.abs(Duration.between(local.getCreateTime(), item.getUpdateTime()).getSeconds()) <= 180) {
                return item;
            }
        }
        return null;
    }

    private TradeOrder findPreviousOpenOrder(List<TradeOrder> ordersDesc, TradeOrder closeOrder) {
        for (TradeOrder candidate : ordersDesc) {
            if (Objects.equals(candidate.getId(), closeOrder.getId())) {
                continue;
            }
            if (!"OPEN".equalsIgnoreCase(candidate.getAction())) {
                continue;
            }
            if (!Objects.equals(candidate.getSymbol(), closeOrder.getSymbol())
                    || !Objects.equals(candidate.getPositionSide(), closeOrder.getPositionSide())) {
                continue;
            }
            if (candidate.getCreateTime() != null && closeOrder.getCreateTime() != null
                    && !candidate.getCreateTime().isAfter(closeOrder.getCreateTime())) {
                return candidate;
            }
        }
        return null;
    }

    private boolean isCloseSideMatch(String posSide, String orderSide) {
        if ("LONG".equalsIgnoreCase(posSide)) {
            return "SELL".equalsIgnoreCase(orderSide);
        }
        return "BUY".equalsIgnoreCase(orderSide);
    }

    private BigDecimal computeMarginFromPosHistory(ExchangePositionHistoryItem posHist) {
        if (!isPositive(posHist.getOpenAvgPrice()) || !isPositive(posHist.getCloseQuantity())) {
            return BigDecimal.ZERO;
        }
        int lev = (posHist.getLeverage() != null && posHist.getLeverage() > 0) ? posHist.getLeverage() : 1;
        return posHist.getOpenAvgPrice()
                .multiply(posHist.getCloseQuantity())
                .divide(BigDecimal.valueOf(lev), 4, RoundingMode.HALF_UP);
    }

    private boolean isPositive(BigDecimal val) {
        return val != null && val.compareTo(BigDecimal.ZERO) > 0;
    }

    private boolean isEmpty(String val) {
        return val == null || val.trim().isEmpty();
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
