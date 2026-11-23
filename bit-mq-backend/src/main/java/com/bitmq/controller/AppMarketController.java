package com.bitmq.controller;

import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.MarketSymbolResponseDto;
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

    @Operation(summary = "获取全量可交易合约交易对列表 (含 NVDAUSDT 美股合约与加密货币)")
    @GetMapping("/symbols")
    public Result<List<MarketSymbolResponseDto>> getMarketSymbols() {
        return Result.success(marketDataService.getAllSupportedSymbols());
    }
}
