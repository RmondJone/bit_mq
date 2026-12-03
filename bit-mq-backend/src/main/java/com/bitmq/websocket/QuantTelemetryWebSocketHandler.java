package com.bitmq.websocket;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.security.AuthSessionStore;
import com.bitmq.config.security.WebSocketAuthInterceptor;
import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.dto.StrategyStatusResponseDto;
import com.bitmq.domain.dto.TelemetryMessageDto;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.mapper.LlmDecisionLogMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.bitmq.strategy.service.LivePositionSyncService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class QuantTelemetryWebSocketHandler extends TextWebSocketHandler {

    private final QuantStrategyEngine strategyEngine;
    private final TradingPositionMapper tradingPositionMapper;
    private final MarketDataService marketDataService;
    private final ExchangeGatewayFactory gatewayFactory;
    private final LlmDecisionLogMapper decisionLogMapper;
    private final LivePositionSyncService livePositionSyncService;
    private final AuthSessionStore authSessionStore;
    private final ObjectMapper objectMapper;

    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        log.info("前端 WebSocket 客户端连入实时遥测流: sessionId={}", session.getId());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        log.info("前端 WebSocket 客户端断开连接: sessionId={}", session.getId());
    }

    @Scheduled(fixedRate = 500)
    public void broadcastTelemetryTick() {
        if (sessions.isEmpty()) {
            return;
        }

        try {
            StrategyConfig config = strategyEngine.getOrCreateConfig();
            ExchangeGateway gateway = gatewayFactory.getLiveGateway();

            BigDecimal totalBalance = gateway.getAccountBalanceUsdt();
            BigDecimal availableBalance = gateway.getAvailableBalanceUsdt();

            QuantStrategyEngine.TodayPnlStats pnlStats = strategyEngine.calculateTodayPnl(totalBalance);

            // 当前持仓：查询全部活动实盘持仓，支持多持仓模式
            LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                    .eq(TradingPosition::getStatus, "OPEN");
            List<TradingPosition> posList = tradingPositionMapper.selectList(posWrapper);

            List<LivePositionResponseDto> positionsDtoList = livePositionSyncService.buildLivePositionDtos(
                    posList, config, gateway, false
            );
            LivePositionResponseDto primaryPosDto = null;
            String currentSymbol = config.getActiveSymbol();

            if (!positionsDtoList.isEmpty()) {
                primaryPosDto = positionsDtoList.get(0);
                currentSymbol = primaryPosDto.getSymbol();
            }

            StrategyStatusResponseDto statusDto = StrategyStatusResponseDto.builder()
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
                    .activePositionsCount(positionsDtoList.size())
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
                    .build();

            MarketSnapshot snapshot = marketDataService.getSnapshot(currentSymbol);

            // 获取最新一条大模型决策
            LlmDecisionLog lastLog = decisionLogMapper.selectOne(
                    new LambdaQueryWrapper<LlmDecisionLog>().orderByDesc(LlmDecisionLog::getCreateTime).last("LIMIT 1")
            );

            TelemetryMessageDto message = TelemetryMessageDto.builder()
                    .type("TELEMETRY_TICK")
                    .timestamp(System.currentTimeMillis())
                    .status(statusDto)
                    .position(primaryPosDto)
                    .positions(positionsDtoList)
                    .marketSnapshot(snapshot)
                    .latestLlmDecision(lastLog != null ? lastLog.getDecision() : "HOLD")
                    .llmConfidence(lastLog != null ? lastLog.getConfidence() : 75)
                    .latestLlmReasoning(lastLog != null ? lastLog.getReasoning() : "量化感知引擎持续监控市场盘口中...")
                    .latestLlmProvider(lastLog != null ? lastLog.getProvider() : config.getLlmProvider())
                    .latestLlmModelName(lastLog != null ? lastLog.getModelName() : "Autonomous-Quant-Engine")
                    .latestLlmSymbol(lastLog != null ? lastLog.getSymbol() : currentSymbol)
                    .latestLlmPassed(lastLog != null ? lastLog.getPassedRiskGuard() : 1)
                    .latestLlmRiskWarning(lastLog != null ? lastLog.getRiskWarning() : null)
                    .latestLlmTime(lastLog != null && lastLog.getCreateTime() != null ? lastLog.getCreateTime().toString().replace("T", " ") : null)
                    .build();

            String payload = objectMapper.writeValueAsString(message);
            TextMessage textMessage = new TextMessage(payload);
            Map<Long, Integer> tokenVersionCache = new HashMap<>();

            for (WebSocketSession session : sessions) {
                if (!session.isOpen()) {
                    continue;
                }
                if (!isSessionTokenValid(session, tokenVersionCache)) {
                    sessions.remove(session);
                    try {
                        session.close(new CloseStatus(4001, "Session invalidated"));
                    } catch (Exception ignored) {
                    }
                    continue;
                }
                session.sendMessage(textMessage);
            }
        } catch (Exception e) {
            log.trace("广播遥测消息异常: {}", e.getMessage());
        }
    }

    private boolean isSessionTokenValid(WebSocketSession session, Map<Long, Integer> cache) {
        Object userIdObj = session.getAttributes().get(WebSocketAuthInterceptor.WS_ATTR_USER_ID);
        Object tokenVerObj = session.getAttributes().get(WebSocketAuthInterceptor.WS_ATTR_TOKEN_VERSION);
        if (!(userIdObj instanceof Long userId) || !(tokenVerObj instanceof Integer sessionTv)) {
            return false;
        }
        Integer effectiveTv = cache.computeIfAbsent(userId, authSessionStore::getEffectiveTokenVersion);
        return effectiveTv != null && Objects.equals(effectiveTv, sessionTv);
    }
}
