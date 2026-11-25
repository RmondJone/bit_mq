package com.bitmq.websocket;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import com.bitmq.strategy.engine.QuantStrategyEngine;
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
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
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
    private final PositionPnLCalculator pnlCalculator;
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
            ExchangeGateway gateway = gatewayFactory.resolveGateway(config.getIsPaperMode());

            BigDecimal totalBalance = gateway.getAccountBalanceUsdt();
            BigDecimal availableBalance = gateway.getAvailableBalanceUsdt();

            QuantStrategyEngine.TodayPnlStats pnlStats = strategyEngine.calculateTodayPnl(totalBalance, config.getIsPaperMode());

            // 当前持仓：严格按激活模式（模拟仓 vs 实盘）隔离，支持多持仓模式
            boolean isPaper = config.getIsPaperMode() != null && config.getIsPaperMode() == 1;
            LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
                    .eq(TradingPosition::getStatus, "OPEN");
            if (isPaper) {
                posWrapper.eq(TradingPosition::getExchangeType, "PAPER");
            } else {
                posWrapper.ne(TradingPosition::getExchangeType, "PAPER");
            }
            List<TradingPosition> posList = tradingPositionMapper.selectList(posWrapper);

            List<LivePositionResponseDto> positionsDtoList = new ArrayList<>();
            LivePositionResponseDto primaryPosDto = null;
            String currentSymbol = config.getActiveSymbol();

            if (posList != null && !posList.isEmpty()) {
                for (TradingPosition pos : posList) {
                    String sym = pos.getSymbol();
                    BigDecimal currentPrice = marketDataService.getCurrentPrice(sym);
                    pos.setMarkPrice(currentPrice);

                    MarketSnapshot snapshot = marketDataService.getSnapshot(sym);
                    BigDecimal fundingRate = (snapshot != null && snapshot.getFundingRate() != null) ? snapshot.getFundingRate() : BigDecimal.ZERO;
                    PositionPnLCalculator.EvaluationResult eval = pnlCalculator.evaluatePosition(pos, currentPrice, fundingRate);

                    pos.setUnrealizedPnl(eval.getGrossPnl());
                    pos.setUnrealizedPnlPct(eval.getGrossPnlPct());
                    pos.setNetUnrealizedPnl(eval.getNetPnl());
                    pos.setNetUnrealizedPnlPct(eval.getNetPnlPct());

                    LivePositionResponseDto posDto = LivePositionResponseDto.builder()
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

                    positionsDtoList.add(posDto);
                }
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
                    .isPaperMode(config.getIsPaperMode())
                    .llmProvider(config.getLlmProvider())
                    .activeExchange(gatewayFactory.getActiveLiveExchangeType())
                    .totalBalance(totalBalance != null ? totalBalance : BigDecimal.ZERO)
                    .availableBalance(availableBalance != null ? availableBalance : BigDecimal.ZERO)
                    .todayPnl(pnlStats.getTodayPnl())
                    .todayPnlPct(pnlStats.getTodayPnlPct())
                    .activePositionsCount(posList != null ? posList.size() : 0)
                    .maxActivePositions(config.getMaxActivePositions() != null ? config.getMaxActivePositions() : 2)
                    .minMarginAmount(config.getMinMarginAmount() != null ? config.getMinMarginAmount() : new BigDecimal("10.00"))
                    .circuitBreakerActive(config.getCircuitBreakerActive())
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

            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    session.sendMessage(textMessage);
                }
            }
        } catch (Exception e) {
            log.trace("广播遥测消息异常: {}", e.getMessage());
        }
    }
}
