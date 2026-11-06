package com.bitmq.exchange.factory;

import com.bitmq.exchange.gateway.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ExchangeGatewayFactory {

    private final PaperTradingGateway paperTradingGateway;
    private final BinanceFuturesGateway binanceFuturesGateway;
    private final OkxFuturesGateway okxFuturesGateway;
    private final BybitFuturesGateway bybitFuturesGateway;

    public ExchangeGateway getGateway(String exchangeType) {
        if (exchangeType == null) {
            return paperTradingGateway;
        }
        return switch (exchangeType.toUpperCase()) {
            case "BINANCE" -> binanceFuturesGateway;
            case "OKX" -> okxFuturesGateway;
            case "BYBIT" -> bybitFuturesGateway;
            default -> paperTradingGateway;
        };
    }
}
