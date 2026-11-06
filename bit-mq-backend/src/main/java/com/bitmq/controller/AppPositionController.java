package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ClosePositionParamDto;
import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Tag(name = "实时持仓监控接口")
@RestController
@RequestMapping("/api/position")
@RequiredArgsConstructor
public class AppPositionController {

    private final TradingPositionMapper tradingPositionMapper;
    private final MarketDataService marketDataService;
    private final QuantStrategyEngine strategyEngine;

    @Operation(summary = "获取当前实时活动持仓快照")
    @GetMapping("/current")
    public Result<LivePositionResponseDto> getCurrentPosition() {
        TradingPosition pos = tradingPositionMapper.selectOne(
                new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN").last("LIMIT 1")
        );

        if (pos == null) {
            return Result.success(null);
        }

        BigDecimal currentPrice = marketDataService.getCurrentPrice(pos.getSymbol());
        pos.setMarkPrice(currentPrice);

        BigDecimal pnl;
        if ("LONG".equalsIgnoreCase(pos.getSide())) {
            pnl = currentPrice.subtract(pos.getEntryPrice()).multiply(pos.getQuantity());
        } else {
            pnl = pos.getEntryPrice().subtract(currentPrice).multiply(pos.getQuantity());
        }
        pos.setUnrealizedPnl(pnl.setScale(4, RoundingMode.HALF_UP));

        if (pos.getMarginAmount() != null && pos.getMarginAmount().compareTo(BigDecimal.ZERO) > 0) {
            pos.setUnrealizedPnlPct(pnl.divide(pos.getMarginAmount(), 4, RoundingMode.HALF_UP));
        }

        LivePositionResponseDto dto = LivePositionResponseDto.builder()
                .id(pos.getId())
                .exchangeType(pos.getExchangeType())
                .symbol(pos.getSymbol())
                .side(pos.getSide())
                .entryPrice(pos.getEntryPrice())
                .markPrice(pos.getMarkPrice())
                .quantity(pos.getQuantity())
                .marginAmount(pos.getMarginAmount())
                .leverage(pos.getLeverage())
                .liquidationPrice(pos.getLiquidationPrice())
                .unrealizedPnl(pos.getUnrealizedPnl())
                .unrealizedPnlPct(pos.getUnrealizedPnlPct())
                .peakPnlPct(pos.getPeakPnlPct())
                .highestLadderTier(pos.getHighestLadderTier())
                .retraceCount(pos.getRetraceCount())
                .status(pos.getStatus())
                .openTime(pos.getOpenTime())
                .build();

        return Result.success(dto);
    }

    @Operation(summary = "手动平仓指定持仓")
    @PostMapping("/close")
    public Result<Void> closePosition(@Valid @RequestBody ClosePositionParamDto param) {
        strategyEngine.closePositionManually(param.getSymbol());
        return Result.success();
    }
}
