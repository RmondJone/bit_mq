package com.bitmq.brain.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.brain.client.ClaudeLlmClient;
import com.bitmq.brain.client.DeepSeekLlmClient;
import com.bitmq.brain.client.GeminiLlmClient;
import com.bitmq.brain.client.GlmLlmClient;
import com.bitmq.brain.client.KimiLlmClient;
import com.bitmq.brain.client.LlmClient;
import com.bitmq.brain.client.MinimaxLlmClient;
import com.bitmq.brain.client.OpenAiLlmClient;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.prompt.QuantPromptBuilder;
import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.ResultCode;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.mapper.LlmDecisionLogMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
@RequiredArgsConstructor
public class QuantBrainService {

    public static final int CONFIDENCE_THRESHOLD = 80;

    /**
     * 判断大模型置信度是否达到开仓门槛（>= 80%）
     */
    public static boolean isConfidenceQualified(int confidence) {
        return confidence >= CONFIDENCE_THRESHOLD;
    }

    private static final ExecutorService DUAL_LLM_EXECUTOR = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "quant-dual-llm");
        thread.setDaemon(true);
        return thread;
    });

    private final DeepSeekLlmClient deepSeekLlmClient;
    private final OpenAiLlmClient openAiLlmClient;
    private final ClaudeLlmClient claudeLlmClient;
    private final GeminiLlmClient geminiLlmClient;
    private final MinimaxLlmClient minimaxLlmClient;
    private final KimiLlmClient kimiLlmClient;
    private final GlmLlmClient glmLlmClient;

    private final QuantPromptBuilder promptBuilder;
    private final MarketDataService marketDataService;
    private final BlackSwanRiskGuard riskGuard;
    private final LlmDecisionLogMapper decisionLogMapper;
    private final StrategyConfigMapper strategyConfigMapper;
    private final ObjectMapper objectMapper;

    // 内存中缓存最新一次推演结果，供 WebSocket 实时遥测流毫秒级获取
    private final AtomicReference<LlmDecisionDto> latestDecisionCache = new AtomicReference<>();

    public LlmDecisionDto getLatestDecision() {
        return latestDecisionCache.get();
    }

    /**
     * 当大模型已放行开仓但交易所网关下单被拒时，同步更新内存缓存与最新决策日志，确保前端能直观看到失败原因
     */
    public void markExecutionFailure(String symbol, String errorMessage) {
        if (symbol == null || symbol.trim().isEmpty()) {
            return;
        }
        String reason = "交易所下单失败: " + (errorMessage != null && !errorMessage.isBlank() ? errorMessage : "未知异常");
        LlmDecisionDto cached = latestDecisionCache.get();
        if (cached != null && symbol.equalsIgnoreCase(cached.getTargetSymbol())) {
            cached.setDecision("HOLD");
            String prev = cached.getReasoning() != null ? cached.getReasoning() : "";
            if (!prev.startsWith("【交易所下单失败】")) {
                cached.setReasoning("【交易所下单失败】" + reason + "\n" + prev);
            }
        }
        try {
            LlmDecisionLog latestLog = decisionLogMapper.selectOne(
                    new LambdaQueryWrapper<LlmDecisionLog>()
                            .eq(LlmDecisionLog::getSymbol, symbol)
                            .orderByDesc(LlmDecisionLog::getId)
                            .last("LIMIT 1")
            );
            if (latestLog != null) {
                latestLog.setPassedRiskGuard(0);
                latestLog.setRiskInterceptReason(reason.length() > 250 ? reason.substring(0, 250) : reason);
                String prevReasoning = latestLog.getReasoning() != null ? latestLog.getReasoning() : "";
                if (!prevReasoning.startsWith("【交易所下单失败】")) {
                    latestLog.setReasoning("【交易所下单失败】" + reason + "\n" + prevReasoning);
                }
                decisionLogMapper.updateById(latestLog);
            }
        } catch (Exception e) {
            log.warn("回写下单失败原因至决策日志异常: {}", e.getMessage());
        }
    }

    private boolean isStrategyRunning() {
        StrategyConfig latest = strategyConfigMapper.selectById(1L);
        return latest != null && "RUNNING".equalsIgnoreCase(latest.getStatus());
    }

    /**
     * 对指定交易对进行大模型研判，支持 1~2 个大模型，2 个大模型时启用交叉验证
     * 严格防守门禁：量化策略未处于 RUNNING 状态时，拒绝任何大模型推演
     */
    public LlmDecisionDto evaluateSymbol(String symbol) {
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config == null || !"RUNNING".equalsIgnoreCase(config.getStatus())) {
            String currentStatus = config != null ? config.getStatus() : "null";
            log.warn("量化策略未启动 (当前状态: {})，拒绝进行大模型推演研判！", currentStatus);
            throw new BusinessException(ResultCode.STRATEGY_NOT_RUNNING.getCode(), "策略未启动，拒绝推演！请先在控制面板启动策略");
        }

        long startTime = System.currentTimeMillis();
        List<KlineTimeframe> timeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext mtfContext = marketDataService.getMultiTimeframeContext(symbol, timeframes);
        MarketSnapshot snapshot = (mtfContext != null && mtfContext.getBaseSnapshot() != null)
                ? mtfContext.getBaseSnapshot()
                : marketDataService.getSnapshot(symbol);
        if (snapshot != null && mtfContext != null && mtfContext.getTimeframeSnapshots() != null) {
            snapshot.setTimeframeSnapshots(mtfContext.getTimeframeSnapshots());
        }

        String systemPrompt = (mtfContext != null && mtfContext.getTimeframeSnapshots() != null && !mtfContext.getTimeframeSnapshots().isEmpty())
                ? promptBuilder.buildMultiTimeframeSystemPrompt(timeframes)
                : promptBuilder.buildSystemPrompt();
        String userPrompt = (mtfContext != null && mtfContext.getTimeframeSnapshots() != null && !mtfContext.getTimeframeSnapshots().isEmpty())
                ? promptBuilder.buildMultiTimeframeUserPrompt(mtfContext, symbol)
                : promptBuilder.buildUserPrompt(snapshot, symbol);

        String providerStr = "DEEPSEEK";
        if (config.getLlmProvider() != null && !config.getLlmProvider().trim().isEmpty()) {
            providerStr = config.getLlmProvider().trim();
        }

        List<String> providers = parseProviders(providerStr);

        LlmDecisionDto finalDecision;
        if (providers.size() >= 2) {
            finalDecision = executeDualLlmCrossValidation(
                    providers.get(0), providers.get(1), symbol, snapshot, mtfContext, systemPrompt, userPrompt, startTime);
        } else {
            finalDecision = executeSingleLlmEvaluation(
                    providers.get(0), symbol, snapshot, mtfContext, systemPrompt, userPrompt, startTime);
        }

        // 若外部大模型 API 耗时期间用户已停止策略，拒绝更新缓存与落库，避免停机后仍出现新推演结果
        if (!isStrategyRunning()) {
            log.info("【大模型大脑】推演完成前策略已停止，放弃更新缓存与落库: symbol={}", symbol);
            throw new BusinessException(ResultCode.STRATEGY_NOT_RUNNING.getCode(), "推演期间策略已停止，本次推演已取消");
        }

        latestDecisionCache.set(finalDecision);
        return finalDecision;
    }

    /**
     * 解析配置中的大模型清单，最多支持 2 个用于交叉验证
     */
    public List<String> parseProviders(String providerStr) {
        if (providerStr == null || providerStr.trim().isEmpty()) {
            return List.of("DEEPSEEK");
        }
        String[] parts = providerStr.split(",");
        List<String> list = new ArrayList<>();
        for (String part : parts) {
            String p = part.trim().toUpperCase();
            if (!p.isEmpty() && !list.contains(p)) {
                list.add(p);
                if (list.size() == 2) {
                    break;
                }
            }
        }
        return list.isEmpty() ? List.of("DEEPSEEK") : list;
    }

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 单大模型量化决策推演
     */
    private LlmDecisionDto executeSingleLlmEvaluation(String provider, String symbol, MarketSnapshot snapshot,
                                                      MultiTimeframeMarketContext mtfContext,
                                                      String systemPrompt, String userPrompt, long startTime) {
        LlmClient client = getClient(provider);

        LlmDecisionDto decision = client.generateDecision(systemPrompt, userPrompt, snapshot, symbol);
        long latency = System.currentTimeMillis() - startTime;

        int guardedLeverage = applyAtrLeverageGuard(decision.getSuggestedLeverage(), mtfContext);
        decision.setSuggestedLeverage(guardedLeverage);

        boolean passed = true;
        String interceptReason = null;

        // 80% 置信度红线门禁
        if (!isConfidenceQualified(decision.getConfidence())) {
            passed = false;
            interceptReason = String.format("模型置信度 %d%% 低于 %d%% 决策红线，拦截开仓操作", decision.getConfidence(), CONFIDENCE_THRESHOLD);
        } else if (!riskGuard.isSafeToOpen(snapshot, guardedLeverage)) {
            passed = false;
            interceptReason = "黑天鹅风控守卫(点差或波动率)检测异常，拦截开仓操作";
        }

        String originalDecision = decision.getDecision();
        String originalReasoning = decision.getReasoning();

        String timeStr = LocalDateTime.now().format(TIME_FORMATTER);
        BigDecimal currentPrice = (snapshot != null && snapshot.getCurrentPrice() != null) ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        String metaPrefix = String.format("【目标币种: %s | 时间线: %s | 市场现价: %s USDT】\n", symbol, timeStr, currentPrice);

        String finalReasoning;
        if (!passed) {
            decision.setDecision("HOLD");
            finalReasoning = metaPrefix + "【" + CONFIDENCE_THRESHOLD + "%风控门禁拦截】" + interceptReason + "\n• 原研判推演: " + originalReasoning;
        } else {
            if (originalReasoning != null && originalReasoning.contains("【" + symbol)) {
                finalReasoning = originalReasoning;
            } else {
                finalReasoning = metaPrefix + "【" + provider + " 研判达成】\n" + (originalReasoning != null ? originalReasoning : "");
            }
        }
        decision.setReasoning(finalReasoning);

        decision.setPrimaryProvider(provider);
        decision.setIsCrossValidated(0);
        decision.setCrossValidationDetail("单模型运行模式 (" + CONFIDENCE_THRESHOLD + "%置信度门禁)");
        decision.setSystemPrompt(systemPrompt);
        decision.setUserPrompt(userPrompt);
        if (decision.getRawResponse() == null || decision.getRawResponse().isBlank()) {
            decision.setRawResponse(finalReasoning);
        }

        Object logContext = mtfContext != null ? mtfContext : snapshot;
        saveDecisionLog(provider, provider, symbol, logContext, decision, passed, interceptReason, latency);
        return decision;
    }

    /**
     * 双大模型交叉验证决策推演
     * 规则:
     * 1. 2种LLM交叉验证，方向必须一致 (同为 BUY_LONG 或 同为 SELL_SHORT)；
     * 2. 两者置信度均需在 80% 以上，综合平均置信度 >= 80%；
     * 3. 任一条件不满足则判定交叉验证未通过，综合决策强制降级为 HOLD，不进行仓位操作。
     */
    private LlmDecisionDto executeDualLlmCrossValidation(String providerA, String providerB, String symbol,
                                                         MarketSnapshot snapshot, MultiTimeframeMarketContext mtfContext,
                                                         String systemPrompt, String userPrompt, long startTime) {
        LlmClient clientA = getClient(providerA);
        LlmClient clientB = getClient(providerB);

        CompletableFuture<LlmDecisionDto> futureA = CompletableFuture.supplyAsync(
                () -> clientA.generateDecision(systemPrompt, userPrompt, snapshot, symbol), DUAL_LLM_EXECUTOR);
        CompletableFuture<LlmDecisionDto> futureB = CompletableFuture.supplyAsync(
                () -> clientB.generateDecision(systemPrompt, userPrompt, snapshot, symbol), DUAL_LLM_EXECUTOR);

        LlmDecisionDto decisionA = futureA.join();
        LlmDecisionDto decisionB = futureB.join();
        long latency = System.currentTimeMillis() - startTime;

        boolean directionAgreed = decisionA.getDecision().equalsIgnoreCase(decisionB.getDecision());
        int avgConfidence = (decisionA.getConfidence() + decisionB.getConfidence()) / 2;
        int minConfidence = Math.min(decisionA.getConfidence(), decisionB.getConfidence());
        int rawLeverage = Math.min(decisionA.getSuggestedLeverage(), decisionB.getSuggestedLeverage());
        int suggestedLeverage = applyAtrLeverageGuard(rawLeverage, mtfContext);

        boolean passed = true;
        String interceptReason = null;
        String finalDecision = "HOLD";

        if (!directionAgreed) {
            passed = false;
            interceptReason = String.format("双模型交叉验证分歧: %s判定为[%s], %s判定为[%s]，观点未达成共识",
                    providerA, decisionA.getDecision(), providerB, decisionB.getDecision());
        } else if (!isConfidenceQualified(avgConfidence) || !isConfidenceQualified(minConfidence)) {
            passed = false;
            interceptReason = String.format("双模型置信度未达 %d%% 门槛 (综合均值: %d%%, %s: %d%%, %s: %d%%)",
                    CONFIDENCE_THRESHOLD, avgConfidence, providerA, decisionA.getConfidence(), providerB, decisionB.getConfidence());
        } else if (!riskGuard.isSafeToOpen(snapshot, suggestedLeverage)) {
            passed = false;
            interceptReason = "黑天鹅风控守卫(点差或波动率)检测异常，拦截开仓操作";
        } else {
            finalDecision = decisionA.getDecision();
        }

        String timeStr = LocalDateTime.now().format(TIME_FORMATTER);
        BigDecimal currentPrice = (snapshot != null && snapshot.getCurrentPrice() != null) ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        String metaPrefix = String.format("【目标币种: %s | 时间线: %s | 市场现价: %s USDT】\n", symbol, timeStr, currentPrice);

        String combinedReasoning;
        if (passed) {
            combinedReasoning = String.format("%s【双LLM交叉验证达成共识 | 综合置信度 %d%%】\n• %s 观点: %s\n• %s 观点: %s",
                    metaPrefix, avgConfidence, providerA, decisionA.getReasoning(), providerB, decisionB.getReasoning());
        } else {
            combinedReasoning = String.format("%s【交叉验证门禁拦截: %s】\n• %s 判定: %s (置信度 %d%%) - %s\n• %s 判定: %s (置信度 %d%%) - %s",
                    metaPrefix, interceptReason,
                    providerA, decisionA.getDecision(), decisionA.getConfidence(), decisionA.getReasoning(),
                    providerB, decisionB.getDecision(), decisionB.getConfidence(), decisionB.getReasoning());
        }

        String combinedRisk = String.format("%s风险: %s | %s风险: %s",
                providerA, decisionA.getRiskWarning() != null ? decisionA.getRiskWarning() : "无",
                providerB, decisionB.getRiskWarning() != null ? decisionB.getRiskWarning() : "无");

        String combinedRawResponse = String.format(
                "=== %s 返回内容 ===\n%s\n\n=== %s 返回内容 ===\n%s",
                providerA, decisionA.getRawResponse() != null ? decisionA.getRawResponse() : (decisionA.getReasoning() != null ? decisionA.getReasoning() : ""),
                providerB, decisionB.getRawResponse() != null ? decisionB.getRawResponse() : (decisionB.getReasoning() != null ? decisionB.getReasoning() : "")
        );

        LlmDecisionDto finalResult = LlmDecisionDto.builder()
                .decision(finalDecision)
                .targetSymbol(symbol)
                .confidence(avgConfidence)
                .suggestedLeverage(suggestedLeverage > 0 ? suggestedLeverage : 5)
                .marketRegime(decisionA.getMarketRegime())
                .reasoning(combinedReasoning)
                .riskWarning(combinedRisk)
                .primaryProvider(providerA)
                .secondaryProvider(providerB)
                .isCrossValidated(1)
                .crossValidationDetail(directionAgreed && isConfidenceQualified(avgConfidence) && isConfidenceQualified(minConfidence)
                        ? "双模型达成" + CONFIDENCE_THRESHOLD + "%+强共识"
                        : "模型观点分歧或置信度不足")
                .systemPrompt(systemPrompt)
                .userPrompt(userPrompt)
                .rawResponse(combinedRawResponse)
                .build();

        String providerLabel = providerA + "+" + providerB;
        if (providerLabel.length() > 32) {
            providerLabel = providerLabel.substring(0, 32);
        }

        Object logContext = mtfContext != null ? mtfContext : snapshot;
        saveDecisionLog(providerLabel, "Dual-CrossValidate(" + providerA + "," + providerB + ")",
                symbol, logContext, finalResult, passed, interceptReason, latency);

        return finalResult;
    }

    private void saveDecisionLog(String provider, String modelName, String symbol, Object marketContext,
                                 LlmDecisionDto decision, boolean passed, String interceptReason, long latency) {
        if (!isStrategyRunning()) {
            log.info("【大模型大脑】策略已停止，跳过写入推演日志: symbol={}", symbol);
            return;
        }
        try {
            LlmDecisionLog logEntity = new LlmDecisionLog();
            logEntity.setProvider(truncateToMax(provider, 32));
            logEntity.setModelName(truncateToMax(modelName, 64));
            logEntity.setSymbol(truncateToMax(symbol, 32));
            logEntity.setMarketContextJson(objectMapper.writeValueAsString(marketContext));
            logEntity.setDecision(truncateToMax(decision.getDecision(), 16));
            logEntity.setConfidence(decision.getConfidence());
            logEntity.setReasoning(decision.getReasoning());
            logEntity.setRiskWarning(decision.getRiskWarning());
            logEntity.setPassedRiskGuard(passed ? 1 : 0);
            logEntity.setRiskInterceptReason(truncateToMax(interceptReason, 255));
            logEntity.setLlmPrompt(LlmModelUtil.formatLlmPrompt(decision));
            logEntity.setLlmRawResponse(LlmModelUtil.resolveLlmRawResponse(decision));
            logEntity.setLatencyMs(latency);
            logEntity.setCreateTime(LocalDateTime.now());
            decisionLogMapper.insert(logEntity);
        } catch (Exception e) {
            log.warn("保存大模型量化决策日志异常: {}", e.getMessage());
        }
    }

    private int applyAtrLeverageGuard(int rawLeverage, MultiTimeframeMarketContext mtfContext) {
        int lev = rawLeverage > 0 ? Math.max(2, Math.min(10, rawLeverage)) : 5;
        if (mtfContext == null || mtfContext.getTimeframeSnapshots() == null) {
            return lev;
        }
        double maxAtrPct = 0.0;
        for (TimeframeSnapshot tf : mtfContext.getTimeframeSnapshots()) {
            if (tf != null && tf.getAtrPct() != null) {
                maxAtrPct = Math.max(maxAtrPct, tf.getAtrPct().doubleValue());
            }
        }
        if (maxAtrPct >= 0.025) {
            return Math.min(lev, 3);
        }
        if (maxAtrPct >= 0.018) {
            return Math.min(lev, 4);
        }
        return lev;
    }

    private String truncateToMax(String val, int maxLen) {
        if (val == null || val.length() <= maxLen) {
            return val;
        }
        return val.substring(0, maxLen);
    }

    public LlmClient getClient(String provider) {
        if (provider == null) {
            return deepSeekLlmClient;
        }
        return switch (provider.toUpperCase()) {
            case "OPENAI" -> openAiLlmClient;
            case "CLAUDE" -> claudeLlmClient;
            case "GEMINI" -> geminiLlmClient;
            case "MINIMAX" -> minimaxLlmClient;
            case "KIMI" -> kimiLlmClient;
            case "GLM" -> glmLlmClient;
            default -> deepSeekLlmClient;
        };
    }
}
