package com.bitmq.exchange.factory;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.gateway.*;
import com.bitmq.mapper.ExchangeAccountMapper;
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
    private final ExchangeAccountMapper exchangeAccountMapper;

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

    /**
     * 动态解析当前生效的实盘交易所网关
     * 优先查找已配置有效 API Key 的实盘凭证 (BINANCE / OKX / BYBIT)
     */
    public ExchangeGateway getLiveGateway() {
        if (exchangeAccountMapper != null) {
            ExchangeAccount liveAcc = exchangeAccountMapper.selectOne(
                    new LambdaQueryWrapper<ExchangeAccount>()
                            .ne(ExchangeAccount::getExchangeType, "PAPER")
                            .isNotNull(ExchangeAccount::getApiKey)
                            .ne(ExchangeAccount::getApiKey, "")
                            .last("LIMIT 1")
            );
            if (liveAcc != null && liveAcc.getExchangeType() != null) {
                return getGateway(liveAcc.getExchangeType());
            }
        }
        return binanceFuturesGateway;
    }

    /**
     * 根据是否模拟模式统一解析生效网关
     */
    public ExchangeGateway resolveGateway(Integer isPaperMode) {
        if (isPaperMode != null && isPaperMode == 1) {
            return paperTradingGateway;
        }
        return getLiveGateway();
    }
}
