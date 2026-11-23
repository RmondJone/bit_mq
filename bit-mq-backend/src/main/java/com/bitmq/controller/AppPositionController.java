package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ClosePositionParamDto;
import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.client.MarketWebSocketClient;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Tag(name = "实时持仓监控接口")
@RestController
@RequestMapping("/api/position")
@RequiredArgsConstructor
public class AppPositionController {

    private final TradingPositionMapper tradingPositionMapper;
    private final MarketDataService marketDataService;
    private final MarketWebSocketClient marketWebSocketClient;
    private final QuantStrategyEngine strategyEngine;
    private final PositionPnLCalculator pnlCalculator;

    @Operation(summary = "获取当前实时活动持仓列表快照")
    @GetMapping("/list")
    public Result<List<LivePositionResponseDto>> getCurrentPositions(@RequestParam(value = "isPaper", required = false) Integer isPaper) {
        StrategyConfig config = strategyEngine.getOrCreateConfig();
        int paperMode = isPaper != null ? isPaper : (config.getIsPaperMode() != null ? config.getIsPaperMode() : 1);

        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        if (paperMode == 1) {
            posWrapper.eq(TradingPosition::getExchangeType, "PAPER");
        } else {
            posWrapper.ne(TradingPosition::getExchangeType, "PAPER");
        }

        List<TradingPosition> posList = tradingPositionMapper.selectList(posWrapper);
        if (posList == null || posList.isEmpty()) {
            return Result.success(Collections.emptyList());
        }

        List<LivePositionResponseDto> dtoList = new ArrayList<>();
        for (TradingPosition pos : posList) {
            // 确保 WebSocket 客户端与行情缓存动态注册该持仓币种
            marketWebSocketClient.registerSymbols(Collections.singletonList(pos.getSymbol()));

            BigDecimal currentPrice = marketDataService.getCurrentPrice(pos.getSymbol());
            pos.setMarkPrice(currentPrice);

            MarketSnapshot snapshot = marketDataService.getSnapshot(pos.getSymbol());
            BigDecimal fundingRate = (snapshot != null && snapshot.getFundingRate() != null) ? snapshot.getFundingRate() : BigDecimal.ZERO;
            PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluatePosition(pos, currentPrice, fundingRate);

            pos.setUnrealizedPnl(eval.getGrossPnl());
            pos.setUnrealizedPnlPct(eval.getGrossPnlPct());
            pos.setNetUnrealizedPnl(eval.getNetPnl());
            pos.setNetUnrealizedPnlPct(eval.getNetPnlPct());

            LivePositionResponseDto dto = LivePositionResponseDto.builder()
                    .id(pos.getId())
                    .exchangeType(pos.getExchangeType())
                    .symbol(pos.getSymbol())
                    .side(pos.getSide())
                    .entryPrice(pos.getEntryPrice())
                    .markPrice(pos.getMarkPrice())
                    .quantity(pos.getQuantity())
                    .marginAmount(pos.getMarginAmount())
                    .openFee(eval.getOpenFee())
                    .estimatedCloseFee(eval.getEstimatedCloseFee())
                    .accumulatedFundingFee(eval.getAccumulatedFundingFee())
                    .leverage(pos.getLeverage())
                    .liquidationPrice(pos.getLiquidationPrice())
                    .unrealizedPnl(eval.getGrossPnl())
                    .unrealizedPnlPct(eval.getGrossPnlPct())
                    .netUnrealizedPnl(eval.getNetPnl())
                    .netUnrealizedPnlPct(eval.getNetPnlPct())
                    .peakPnlPct(pos.getPeakPnlPct())
                    .highestLadderTier(pos.getHighestLadderTier())
                    .retraceCount(pos.getRetraceCount())
                    .status(pos.getStatus())
                    .openTime(pos.getOpenTime())
                    .openReason(pos.getOpenReason())
                    .llmProvider(pos.getLlmProvider())
                    .confidence(pos.getConfidence())
                    .marketRegime(pos.getMarketRegime())
                    .riskWarning(pos.getRiskWarning())
                    .build();
            dtoList.add(dto);
        }

        return Result.success(dtoList);
    }

    @Operation(summary = "获取当前实时活动持仓快照 (单持仓兼容)")
    @GetMapping("/current")
    public Result<LivePositionResponseDto> getCurrentPosition(@RequestParam(value = "isPaper", required = false) Integer isPaper) {
        Result<List<LivePositionResponseDto>> listResult = getCurrentPositions(isPaper);
        if (listResult.getData() == null || listResult.getData().isEmpty()) {
            return Result.success(null);
        }
        return Result.success(listResult.getData().get(0));
    }

    @Operation(summary = "手动平仓指定持仓")
    @PostMapping("/close")
    public Result<Void> closePosition(@Valid @RequestBody ClosePositionParamDto param) {
        strategyEngine.closePositionManually(param.getSymbol());
        return Result.success();
    }
}
