package com.bitmq.exchange.gateway;

import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;

import java.math.BigDecimal;
import java.util.List;

public interface ExchangeGateway {

    String getExchangeType();

    BigDecimal getAccountBalanceUsdt();

    BigDecimal getAvailableBalanceUsdt();

    ExchangePositionInfo getPosition(String symbol);

    List<ExchangePositionInfo> getAllPositions();

    ExchangeOrderResult placeOrder(ExchangeOrderParam param);

    boolean cancelOrder(String symbol, String orderId);

    boolean setLeverage(String symbol, int leverage);

    boolean setMarginMode(String symbol, String marginMode);

    BigDecimal getLatestPrice(String symbol);
}
