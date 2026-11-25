package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.MarketSymbolResponseDto;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.market.service.MarketDataService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "市场行情与合约交易对接口")
@RestController
@RequestMapping("/api/market")
@RequiredArgsConstructor
public class AppMarketController {

    private final MarketDataService marketDataService;
    private final StrategyConfigMapper strategyConfigMapper;
    private final ExchangeAccountMapper exchangeAccountMapper;
    private final ExchangeGatewayFactory gatewayFactory;

    @Operation(summary = "获取全量可交易合约交易对列表 (含 NVDAUSDT 美股合约与加密货币)")
    @GetMapping("/symbols")
    public Result<List<MarketSymbolResponseDto>> getMarketSymbols() {
        boolean isOkxSimulated = isOkxSimulatedMode();
        return Result.success(marketDataService.getAllSupportedSymbols(isOkxSimulated));
    }

    private boolean isOkxSimulatedMode() {
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config == null || Integer.valueOf(1).equals(config.getIsPaperMode())) {
            return false;
        }
        String activeExchange = gatewayFactory.getActiveLiveExchangeType();
        if (!"OKX".equalsIgnoreCase(activeExchange)) {
            return false;
        }
        ExchangeAccount okxAccount = exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, "OKX")
        );
        return okxAccount != null && Integer.valueOf(1).equals(okxAccount.getIsTestnet());
    }
}
