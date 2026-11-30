package com.bitmq.exchange.gateway;

import com.bitmq.exchange.model.ExchangeAlgoOrderInfo;
import com.bitmq.exchange.model.ExchangeOrderHistoryItem;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionHistoryItem;
import com.bitmq.exchange.model.ExchangePositionInfo;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface ExchangeGateway {

    String getExchangeType();

    BigDecimal getAccountBalanceUsdt();

    BigDecimal getAvailableBalanceUsdt();

    ExchangePositionInfo getPosition(String symbol);

    List<ExchangePositionInfo> getAllPositions();

    /**
     * 安全拉取全量实时持仓：仅当交易所接口成功响应时返回 Optional.of(list)，异常或失败时返回 Optional.empty()
     */
    default Optional<List<ExchangePositionInfo>> fetchAllPositionsSafely() {
        return Optional.ofNullable(getAllPositions());
    }

    ExchangeOrderResult placeOrder(ExchangeOrderParam param);

    boolean cancelOrder(String symbol, String orderId);

    /**
     * 平仓后清理交易所遗留的止损条件单（默认空实现，按各交易所特性覆写）
     */
    default boolean cancelStopLossOrders(String symbol) {
        return true;
    }

    /**
     * 更新或重挂指定持仓的交易所止损条件单（默认未实现返回失败）
     */
    default ExchangeOrderResult replaceStopLossOrder(String symbol, String positionSide, BigDecimal quantity, BigDecimal stopLossPrice) {
        return ExchangeOrderResult.builder()
                .success(false)
                .errorMessage("当前交易所网关暂不支持动态重挂止损单")
                .build();
    }

    /**
     * 拉取交易所当前生效的止损条件单列表
     */
    default Optional<List<ExchangeAlgoOrderInfo>> fetchActiveStopLossOrders() {
        return Optional.empty();
    }

    /**
     * 拉取交易所当前未成交的常规挂单列表
     */
    default Optional<List<ExchangeOrderHistoryItem>> fetchPendingOrders() {
        return Optional.empty();
    }

    /**
     * 拉取交易所最近历史订单明细
     */
    default Optional<List<ExchangeOrderHistoryItem>> fetchRecentOrderHistory(int limit) {
        return Optional.empty();
    }

    /**
     * 拉取交易所最近历史已平仓位结算明细
     */
    default Optional<List<ExchangePositionHistoryItem>> fetchRecentPositionHistory(int limit) {
        return Optional.empty();
    }

    boolean setLeverage(String symbol, int leverage);

    boolean setMarginMode(String symbol, String marginMode);

    BigDecimal getLatestPrice(String symbol);

    /**
     * 校验当前交易所及运行环境(主网/模拟盘)是否支持指定合约交易对
     */
    default boolean isSymbolSupported(String symbol) {
        return symbol != null && !symbol.trim().isEmpty();
    }
}
