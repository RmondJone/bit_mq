package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ClosePositionParamDto;
import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.dto.PositionLlmTraceResponseDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import com.bitmq.strategy.service.LivePositionSyncService;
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

import java.util.Collections;
import java.util.List;

@Tag(name = "实时持仓监控接口")
@RestController
@RequestMapping("/api/position")
@RequiredArgsConstructor
public class AppPositionController {

    private final TradingPositionMapper tradingPositionMapper;
    private final QuantStrategyEngine strategyEngine;
    private final ExchangeGatewayFactory gatewayFactory;
    private final LivePositionSyncService livePositionSyncService;

    @Operation(summary = "获取当前实时活动持仓列表快照")
    @GetMapping("/list")
    public Result<List<LivePositionResponseDto>> getCurrentPositions() {
        StrategyConfig config = strategyEngine.getOrCreateConfig();

        LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");

        List<TradingPosition> posList = tradingPositionMapper.selectList(posWrapper);
        if (posList == null || posList.isEmpty()) {
            return Result.success(Collections.emptyList());
        }

        ExchangeGateway gateway = gatewayFactory.getLiveGateway();

        List<LivePositionResponseDto> dtoList = livePositionSyncService.buildLivePositionDtos(
                posList, config, gateway, true
        );
        return Result.success(dtoList);
    }

    @Operation(summary = "获取当前实时活动持仓快照 (单持仓兼容)")
    @GetMapping("/current")
    public Result<LivePositionResponseDto> getCurrentPosition() {
        Result<List<LivePositionResponseDto>> listResult = getCurrentPositions();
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

    @Operation(summary = "查询持仓开仓时的 LLM 提示词与分析返回内容")
    @GetMapping("/llmTrace")
    public Result<PositionLlmTraceResponseDto> getPositionLlmTrace(@RequestParam("positionId") Long positionId) {
        if (positionId == null) {
            throw new BusinessException("持仓ID不能为空");
        }
        TradingPosition pos = tradingPositionMapper.selectById(positionId);
        if (pos == null) {
            throw new BusinessException("未找到对应的持仓记录");
        }
        PositionLlmTraceResponseDto dto = PositionLlmTraceResponseDto.builder()
                .positionId(pos.getId())
                .symbol(pos.getSymbol())
                .side(pos.getSide())
                .llmProvider(pos.getLlmProvider())
                .confidence(pos.getConfidence())
                .marketRegime(pos.getMarketRegime())
                .openTime(pos.getOpenTime())
                .llmPrompt(pos.getLlmPrompt())
                .llmRawResponse(pos.getLlmRawResponse())
                .openReason(pos.getOpenReason())
                .riskWarning(pos.getRiskWarning())
                .build();
        return Result.success(dto);
    }
}
