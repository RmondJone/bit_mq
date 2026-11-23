package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.StrategyStatusResponseDto;
import com.bitmq.domain.dto.StrategyUpdateParamDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import com.bitmq.market.client.MarketWebSocketClient;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

@Tag(name = "策略运行与控制接口")
@RestController
@RequestMapping("/api/strategy")
@RequiredArgsConstructor
public class AppStrategyController {

    private final QuantStrategyEngine strategyEngine;
    private final StrategyConfigMapper strategyConfigMapper;
    private final TradingPositionMapper tradingPositionMapper;
    private final TradeOrderMapper tradeOrderMapper;
    private final ExchangeGatewayFactory gatewayFactory;
    private final MarketWebSocketClient marketWebSocketClient;

    @Operation(summary = "启动量化策略")
    @PostMapping("/start")
    public Result<Void> startStrategy() {
        strategyEngine.startStrategy();
        return Result.success();
    }

    @Operation(summary = "停止/暂停量化策略")
    @PostMapping("/stop")
    public Result<Void> stopStrategy() {
        strategyEngine.stopStrategy();
        return Result.success();
    }

    @Operation(summary = "紧急急停 (Kill Switch): 一键全平持仓并终止策略")
    @PostMapping("/killSwitch")
    public Result<Void> killSwitch() {
        strategyEngine.emergencyKillSwitch();
        return Result.success();
    }

    @Operation(summary = "更新策略参数配置")
    @PostMapping("/updateConfig")
    public Result<Void> updateConfig(@Valid @RequestBody StrategyUpdateParamDto param) {
        StrategyConfig config = strategyEngine.getOrCreateConfig();
        if (param.getTargetSymbols() != null && !param.getTargetSymbols().trim().isEmpty()) {
            String symbols = param.getTargetSymbols().trim();
            config.setTargetSymbols(symbols);
            marketWebSocketClient.registerSymbols(Arrays.asList(symbols.split(",")));
        }
        if (param.getLeverage() != null) {
            config.setLeverage(param.getLeverage());
        }
        if (param.getIsPaperMode() != null) {
            config.setIsPaperMode(param.getIsPaperMode());
        }
        if (param.getLlmProvider() != null && !param.getLlmProvider().trim().isEmpty()) {
            config.setLlmProvider(param.getLlmProvider().trim());
        }
        strategyConfigMapper.updateById(config);
        return Result.success();
    }

    @Operation(summary = "查询策略当前综合运行状态")
    @GetMapping("/status")
    public Result<StrategyStatusResponseDto> getStatus() {
        StrategyConfig config = strategyEngine.getOrCreateConfig();
        String gatewayType = config.getIsPaperMode() == 1 ? "PAPER" : "BINANCE";
        ExchangeGateway gateway = gatewayFactory.getGateway(gatewayType);

        BigDecimal totalBalance = gateway.getAccountBalanceUsdt();
        BigDecimal availableBalance = gateway.getAvailableBalanceUsdt();

        // 统计今日已实现盈亏
        LocalDateTime startOfDay = LocalDateTime.of(LocalDate.now(), LocalTime.MIN);
        List<TradeOrder> todayOrders = tradeOrderMapper.selectList(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getAction, "CLOSE")
                        .ge(TradeOrder::getCreateTime, startOfDay)
        );

        BigDecimal todayPnl = BigDecimal.ZERO;
        for (TradeOrder order : todayOrders) {
            if (order.getRealizedPnl() != null) {
                todayPnl = todayPnl.add(order.getRealizedPnl());
            }
        }

        BigDecimal todayPnlPct = BigDecimal.ZERO;
        if (totalBalance != null && totalBalance.compareTo(BigDecimal.ZERO) > 0) {
            todayPnlPct = todayPnl.divide(totalBalance, 4, RoundingMode.HALF_UP);
        }

        Long activeCount = tradingPositionMapper.selectCount(
                new LambdaQueryWrapper<TradingPosition>().eq(TradingPosition::getStatus, "OPEN")
        );

        StrategyStatusResponseDto dto = StrategyStatusResponseDto.builder()
                .strategyStatus(config.getStatus())
                .currentState(strategyEngine.getCurrentState().name())
                .stateDescription(strategyEngine.getCurrentState().getDescription())
                .activeSymbol(config.getActiveSymbol())
                .targetSymbols(config.getTargetSymbols())
                .leverage(config.getLeverage())
                .isPaperMode(config.getIsPaperMode())
                .llmProvider(config.getLlmProvider())
                .totalBalance(totalBalance != null ? totalBalance : BigDecimal.ZERO)
                .availableBalance(availableBalance != null ? availableBalance : BigDecimal.ZERO)
                .todayPnl(todayPnl)
                .todayPnlPct(todayPnlPct)
                .activePositionsCount(activeCount != null ? activeCount.intValue() : 0)
                .circuitBreakerActive(config.getCircuitBreakerActive())
                .build();

        return Result.success(dto);
    }
}
