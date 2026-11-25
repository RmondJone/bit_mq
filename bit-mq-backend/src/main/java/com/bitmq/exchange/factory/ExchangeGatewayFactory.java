package com.bitmq.exchange.factory;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.exchange.gateway.BinanceFuturesGateway;
import com.bitmq.exchange.gateway.BybitFuturesGateway;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.gateway.OkxFuturesGateway;
import com.bitmq.exchange.gateway.PaperTradingGateway;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.StrategyConfigMapper;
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
    private final StrategyConfigMapper strategyConfigMapper;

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
     * 获取当前唯一激活接入的实盘交易所标识 (BINANCE / OKX / BYBIT)
     */
    public String getActiveLiveExchangeType() {
        if (strategyConfigMapper != null) {
            StrategyConfig config = strategyConfigMapper.selectById(1L);
            if (config != null && config.getActiveExchange() != null && !config.getActiveExchange().trim().isEmpty()) {
                String upper = config.getActiveExchange().trim().toUpperCase();
                if ("BINANCE".equals(upper) || "OKX".equals(upper) || "BYBIT".equals(upper)) {
                    return upper;
                }
            }
        }
        if (exchangeAccountMapper != null) {
            ExchangeAccount activeAcc = exchangeAccountMapper.selectOne(
                    new LambdaQueryWrapper<ExchangeAccount>()
                            .ne(ExchangeAccount::getExchangeType, "PAPER")
                            .eq(ExchangeAccount::getStatus, "ACTIVE")
                            .isNotNull(ExchangeAccount::getApiKey)
                            .ne(ExchangeAccount::getApiKey, "")
                            .last("LIMIT 1")
            );
            if (activeAcc != null && activeAcc.getExchangeType() != null) {
                return activeAcc.getExchangeType().toUpperCase();
            }
            ExchangeAccount anyAcc = exchangeAccountMapper.selectOne(
                    new LambdaQueryWrapper<ExchangeAccount>()
                            .ne(ExchangeAccount::getExchangeType, "PAPER")
                            .isNotNull(ExchangeAccount::getApiKey)
                            .ne(ExchangeAccount::getApiKey, "")
                            .last("LIMIT 1")
            );
            if (anyAcc != null && anyAcc.getExchangeType() != null) {
                return anyAcc.getExchangeType().toUpperCase();
            }
        }
        return null;
    }

    /**
     * 动态解析当前生效的实盘交易所网关 (严格单选路由)
     */
    public ExchangeGateway getLiveGateway() {
        String activeType = getActiveLiveExchangeType();
        if (activeType != null) {
            return getGateway(activeType);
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
