package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.StrategyStatusResponseDto;
import com.bitmq.domain.dto.StrategyUpdateParamDto;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.bitmq.market.client.MarketWebSocketClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

@Slf4j
@Tag(name = "策略运行与控制接口")
@RestController
@RequestMapping("/api/strategy")
@RequiredArgsConstructor
public class AppStrategyController {

    private final QuantStrategyEngine strategyEngine;
    private final StrategyConfigMapper strategyConfigMapper;
    private final ExchangeAccountMapper exchangeAccountMapper;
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

        int targetMaxPositions = param.getMaxActivePositions() != null ? param.getMaxActivePositions() :
                (config.getMaxActivePositions() != null ? config.getMaxActivePositions() : 2);
        BigDecimal targetMinMargin = param.getMinMarginAmount() != null ? param.getMinMarginAmount() :
                (config.getMinMarginAmount() != null ? config.getMinMarginAmount() : new BigDecimal("10.00"));

        // 仅当本次请求真正修改了仓位相关参数（最大持仓数/单仓最低保证金）时，才校验账户资金门槛。
        // 杠杆、止损、K线周期、监控币种等配置与可用余额无关，不能被资金校验一并阻断。
        boolean positionConfigChanged = param.getMaxActivePositions() != null || param.getMinMarginAmount() != null;
        if (positionConfigChanged) {
            ExchangeGateway gateway = gatewayFactory.getLiveGateway();
            BigDecimal availableBalance = gateway.getAvailableBalanceUsdt();

            if (availableBalance != null && availableBalance.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal safetyBuffer = availableBalance.multiply(new BigDecimal("0.15")).max(new BigDecimal("5.00"));
                BigDecimal investableBudget = availableBalance.subtract(safetyBuffer);

                BigDecimal requiredMinTotal = targetMinMargin.multiply(BigDecimal.valueOf(targetMaxPositions));
                if (investableBudget.compareTo(requiredMinTotal) < 0) {
                    int maxSupportedPositions = investableBudget.divide(targetMinMargin, 0, RoundingMode.DOWN).intValue();
                    String tip = maxSupportedPositions > 0
                            ? String.format("当前可用资金 %s USDT（扣除风控安全垫 %s USDT 后可用预算 %s USDT），最多仅能支持 %d 个仓位（单仓最低 %s USDT）。请将最大仓位数调至 %d 以下或降低单仓最低金额！",
                                    availableBalance.stripTrailingZeros().toPlainString(),
                                    safetyBuffer.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
                                    investableBudget.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
                                    maxSupportedPositions,
                                    targetMinMargin.stripTrailingZeros().toPlainString(),
                                    maxSupportedPositions)
                            : String.format("当前可用资金 %s USDT 不足以支撑单仓最低 %s USDT 开仓（扣除风控安全垫后可用预算 %s USDT）。请降低单仓最低金额！",
                                    availableBalance.stripTrailingZeros().toPlainString(),
                                    targetMinMargin.stripTrailingZeros().toPlainString(),
                                    investableBudget.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString());
                    throw new BusinessException(tip);
                }
            }
        }

        LambdaUpdateWrapper<StrategyConfig> updateWrapper = new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, config.getId());
        boolean hasUpdate = false;

        if (param.getTargetSymbols() != null && !param.getTargetSymbols().trim().isEmpty()) {
            String symbols = param.getTargetSymbols().trim();
            updateWrapper.set(StrategyConfig::getTargetSymbols, symbols);
            hasUpdate = true;
            marketWebSocketClient.registerSymbols(Arrays.asList(symbols.split(",")));
        }
        if (param.getLeverage() != null) {
            updateWrapper.set(StrategyConfig::getLeverage, param.getLeverage());
            hasUpdate = true;
        }
        if (param.getMaxActivePositions() != null && param.getMaxActivePositions() > 0) {
            updateWrapper.set(StrategyConfig::getMaxActivePositions, param.getMaxActivePositions());
            hasUpdate = true;
        }
        if (param.getMinMarginAmount() != null && param.getMinMarginAmount().compareTo(BigDecimal.ZERO) > 0) {
            updateWrapper.set(StrategyConfig::getMinMarginAmount, param.getMinMarginAmount());
            hasUpdate = true;
        }
        if (param.getHardStopLossPct() != null && param.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            updateWrapper.set(StrategyConfig::getHardStopLossPct, param.getHardStopLossPct().setScale(4, RoundingMode.HALF_UP));
            hasUpdate = true;
        }
        if (param.getLlmProvider() != null && !param.getLlmProvider().trim().isEmpty()) {
            updateWrapper.set(StrategyConfig::getLlmProvider, param.getLlmProvider().trim());
            hasUpdate = true;
        }
        if (param.getKlineTimeframes() != null) {
            try {
                String normalizedTimeframes = KlineTimeframe.validateAndNormalize(param.getKlineTimeframes());
                updateWrapper.set(StrategyConfig::getKlineTimeframes, normalizedTimeframes);
                hasUpdate = true;
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(ex.getMessage());
            }
        }
        if (param.getActiveExchange() != null && !param.getActiveExchange().trim().isEmpty()) {
            String targetExchange = param.getActiveExchange().trim().toUpperCase();
            if (!"BINANCE".equals(targetExchange) && !"OKX".equals(targetExchange) && !"BYBIT".equals(targetExchange)) {
                throw new BusinessException("不支持的交易所类型: " + targetExchange);
            }
            ExchangeAccount targetAcc = exchangeAccountMapper.selectOne(
                    new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, targetExchange)
            );
            if (targetAcc == null || targetAcc.getApiKey() == null || targetAcc.getApiKey().trim().isEmpty()) {
                throw new BusinessException("请先在系统设置中配置并保存 " + targetExchange + " 的 API 凭证后再启用接入");
            }
            updateWrapper.set(StrategyConfig::getActiveExchange, targetExchange);
            hasUpdate = true;
            List<ExchangeAccount> liveAccounts = exchangeAccountMapper.selectList(
                    new LambdaQueryWrapper<ExchangeAccount>().in(ExchangeAccount::getExchangeType, "BINANCE", "OKX", "BYBIT")
            );
            for (ExchangeAccount acc : liveAccounts) {
                String nextStatus = targetExchange.equalsIgnoreCase(acc.getExchangeType()) ? "ACTIVE" : "INACTIVE";
                if (!nextStatus.equalsIgnoreCase(acc.getStatus())) {
                    acc.setStatus(nextStatus);
                    exchangeAccountMapper.updateById(acc);
                }
            }
        }
        if (hasUpdate) {
            strategyConfigMapper.update(null, updateWrapper);
        }
        if (param.getHardStopLossPct() != null && param.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal normalizedStopLossPct = param.getHardStopLossPct().setScale(4, RoundingMode.HALF_UP);
            // 配置已落库，交易所侧止损单同步失败不应让前端误判为“配置未保存”
            try {
                strategyEngine.syncStopLossOnConfigChange(normalizedStopLossPct);
            } catch (Exception e) {
                log.warn("【修改止损】配置已保存，但同步交易所止损单失败，将由后台对账补偿: {}", e.getMessage());
            }
        }
        return Result.success();
    }

    @Operation(summary = "查询策略当前综合运行状态")
    @GetMapping("/status")
    public Result<StrategyStatusResponseDto> getStatus() {
        StrategyConfig config = strategyEngine.getOrCreateConfig();
        ExchangeGateway gateway = gatewayFactory.getLiveGateway();

        BigDecimal totalBalance = gateway.getAccountBalanceUsdt();
        BigDecimal availableBalance = gateway.getAvailableBalanceUsdt();

        // 统计今日已实现盈亏与收益率 (统一复用 strategyEngine 逻辑及缓存)
        QuantStrategyEngine.TodayPnlStats pnlStats = strategyEngine.calculateTodayPnl(totalBalance);

        LambdaQueryWrapper<TradingPosition> countWrapper = new LambdaQueryWrapper<TradingPosition>()
                .eq(TradingPosition::getStatus, "OPEN");
        Long activeCount = tradingPositionMapper.selectCount(countWrapper);

        StrategyStatusResponseDto dto = StrategyStatusResponseDto.builder()
                .strategyStatus(config.getStatus())
                .currentState(strategyEngine.getCurrentState().name())
                .stateDescription(strategyEngine.getCurrentState().getDescription())
                .activeSymbol(config.getActiveSymbol())
                .targetSymbols(config.getTargetSymbols())
                .leverage(config.getLeverage())
                .llmProvider(config.getLlmProvider())
                .klineTimeframes(config.getKlineTimeframes() != null && !config.getKlineTimeframes().isBlank()
                        ? config.getKlineTimeframes()
                        : KlineTimeframe.DEFAULT_TIMEFRAMES_STR)
                .activeExchange(gatewayFactory.getActiveLiveExchangeType())
                .totalBalance(totalBalance != null ? totalBalance : BigDecimal.ZERO)
                .availableBalance(availableBalance != null ? availableBalance : BigDecimal.ZERO)
                .todayPnl(pnlStats.getTodayPnl())
                .todayPnlPct(pnlStats.getTodayPnlPct())
                .activePositionsCount(activeCount != null ? activeCount.intValue() : 0)
                .maxActivePositions(config.getMaxActivePositions() != null ? config.getMaxActivePositions() : 2)
                .minMarginAmount(config.getMinMarginAmount() != null ? config.getMinMarginAmount() : new BigDecimal("10.00"))
                .hardStopLossPct(config.getHardStopLossPct() != null && config.getHardStopLossPct().compareTo(BigDecimal.ZERO) > 0
                        ? config.getHardStopLossPct()
                        : HardStopLossRule.DEFAULT_STOP_LOSS_PCT)
                .circuitBreakerActive(config.getCircuitBreakerActive())
                .closingInProgress(strategyEngine.isEmergencyClosing())
                .closingRemaining(strategyEngine.getEmergencyClosingRemaining())
                .closingSuccessCount(strategyEngine.getEmergencyClosingSuccessCount())
                .closingFailedCount(strategyEngine.getEmergencyClosingFailedCount())
                .closingResult(strategyEngine.getEmergencyClosingResult())
                .consecutiveLosses(strategyEngine.getConsecutiveLosses())
                .lossPaused(strategyEngine.isLossPaused())
                .lossPauseRemainingSeconds(strategyEngine.getLossPauseRemainingSeconds())
                .build();

        return Result.success(dto);
    }
}
