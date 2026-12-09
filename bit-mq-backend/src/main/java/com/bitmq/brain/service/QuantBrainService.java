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
import com.bitmq.domain.dto.ShadowGateDetailDto;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.mapper.LlmDecisionLogMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.strategy.risk.BlackSwanRiskGuard;
import com.bitmq.strategy.rule.HardStopLossRule;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
    public static final int EXIT_CONFIDENCE_THRESHOLD = 75;
    /** 面板可配置的最大杠杆倍数，与前端滑块 1~20x 对齐 */
    public static final int MAX_LEVERAGE_LIMIT = 20;
    private static final double ENTRY_MIN_SPACE_RR = 1.2; // 开仓空间至少为止损价距的 1.2 倍
    private static final int FUNDING_ENTRY_BLACKOUT_MINUTES = 30; // 资金费结算前 30 分钟禁止向不利方向开仓
    private static final BigDecimal FUNDING_ADVERSE_MIN_RATE = new BigDecimal("0.0001"); // 费率绝对值低于 0.01% 视为影响可忽略
    private static final BigDecimal LONG_RSI_OVERBOUGHT_LIMIT = new BigDecimal("72.0");
    private static final BigDecimal SHORT_RSI_OVERSOLD_LIMIT = new BigDecimal("28.0");
    /** 趋势偏向：+1 多头排列、-1 空头排列、0 缠绕/中性 */
    private static final int TREND_BULL = 1;
    private static final int TREND_BEAR = -1;
    private static final int TREND_NEUTRAL = 0;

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
    private final HardStopLossRule hardStopLossRule;
    private final LlmDecisionLogMapper decisionLogMapper;
    private final StrategyConfigMapper strategyConfigMapper;
    private final ObjectMapper objectMapper;
    private final LlmShadowDecisionService shadowDecisionService;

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

        int panelMaxLeverage = resolvePanelMaxLeverage(config);
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        // 注释：杠杆由"面板净值止损 + 当前波动率"反推可行性，只做上限收敛，不放大也不拦截开单
        int promptLeverage = hardStopLossRule.resolveFeasibleLeverage(panelMaxLeverage, hardStopLossPct, mtfContext);
        // 注释：空间门槛仍按面板杠杆口径计算，保持与改造前完全一致，避免变相收紧开单条件
        double promptMinSpace = resolveRequiredEntrySpace(panelMaxLeverage, hardStopLossPct);
        String systemPrompt = (mtfContext != null && mtfContext.getTimeframeSnapshots() != null && !mtfContext.getTimeframeSnapshots().isEmpty())
                ? promptBuilder.buildMultiTimeframeSystemPrompt(timeframes, promptLeverage)
                : promptBuilder.buildSystemPrompt();
        String userPrompt = (mtfContext != null && mtfContext.getTimeframeSnapshots() != null && !mtfContext.getTimeframeSnapshots().isEmpty())
                ? promptBuilder.buildMultiTimeframeUserPrompt(mtfContext, symbol, promptMinSpace)
                : promptBuilder.buildUserPrompt(snapshot, symbol);

        String providerStr = "DEEPSEEK";
        if (config.getLlmProvider() != null && !config.getLlmProvider().trim().isEmpty()) {
            providerStr = config.getLlmProvider().trim();
        }

        List<String> providers = parseProviders(providerStr);

        LlmDecisionDto finalDecision;
        if (providers.size() >= 2) {
            finalDecision = executeDualLlmCrossValidation(
                    providers.get(0), providers.get(1), symbol, snapshot, mtfContext, config, systemPrompt, userPrompt, startTime);
        } else {
            finalDecision = executeSingleLlmEvaluation(
                    providers.get(0), symbol, snapshot, mtfContext, config, systemPrompt, userPrompt, startTime);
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
                                                      StrategyConfig config,
                                                      String systemPrompt, String userPrompt, long startTime) {
        LlmClient client = getClient(provider);

        LlmDecisionDto decision = client.generateDecision(systemPrompt, userPrompt, snapshot, symbol);
        long latency = System.currentTimeMillis() - startTime;

        // 注释：实际下单杠杆 = min(面板杠杆, 波动率可行性上限)，LLM 的 suggestedLeverage 仅作记录参考
        int panelMaxLeverage = resolvePanelMaxLeverage(config);
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        int guardedLeverage = hardStopLossRule.resolveFeasibleLeverage(panelMaxLeverage, hardStopLossPct, mtfContext);
        decision.setSuggestedLeverage(guardedLeverage);
        // 注释：marketRegime 改为代码侧统一计算，LLM 自报体制仅作参考，不再参与开仓门禁
        BigDecimal regimePrice = snapshot != null ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        decision.setMarketRegime(resolveComputedMarketRegime(mtfContext, regimePrice));

        boolean passed = true;
        // 注释：风控门禁仍按面板杠杆口径校验，与改造前一致，不新增拦截
        String interceptReason = validateHardEntryRiskGates(
                decision.getDecision(), decision.getConfidence(), decision.getConfidence(),
                snapshot, mtfContext, panelMaxLeverage,
                hardStopLossPct, null);
        if (interceptReason != null) {
            passed = false;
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
        // 注释：影子评估沿用面板杠杆口径，保持与历史样本可比（杠杆收敛不影响影子统计口径）
        ShadowGateDetailDto shadowGate = buildShadowGateDetail(originalDecision, decision, snapshot, mtfContext,
                panelMaxLeverage, hardStopLossRule.resolveHardStopLossPct(config), decision.getConfidence());
        shadowDecisionService.record(provider, symbol, originalDecision, decision, snapshot, mtfContext,
                panelMaxLeverage, decision.getConfidence(), hardStopLossRule.resolveHardStopLossPct(config),
                passed, interceptReason, latency, shadowGate);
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
                                                         StrategyConfig config,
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
        int panelMaxLeverage = resolvePanelMaxLeverage(config);
        BigDecimal hardStopLossPct = hardStopLossRule.resolveHardStopLossPct(config);
        // 注释：实际下单杠杆按波动率可行性收敛，风控门禁仍按面板杠杆口径校验
        int suggestedLeverage = hardStopLossRule.resolveFeasibleLeverage(panelMaxLeverage, hardStopLossPct, mtfContext);

        boolean passed = true;
        String interceptReason = null;
        String finalDecision = "HOLD";

        if (!directionAgreed) {
            passed = false;
            interceptReason = String.format("双模型交叉验证分歧: %s判定为[%s], %s判定为[%s]，观点未达成共识",
                    providerA, decisionA.getDecision(), providerB, decisionB.getDecision());
        } else {
            String confDetail = String.format("(综合均值: %d%%, %s: %d%%, %s: %d%%)",
                    avgConfidence, providerA, decisionA.getConfidence(), providerB, decisionB.getConfidence());
            interceptReason = validateHardEntryRiskGates(
                    decisionA.getDecision(), avgConfidence, minConfidence,
                    snapshot, mtfContext, panelMaxLeverage,
                    hardStopLossPct, confDetail);
            if (interceptReason != null) {
                passed = false;
            } else {
                finalDecision = decisionA.getDecision();
            }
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
                .marketRegime(resolveComputedMarketRegime(mtfContext,
                        snapshot != null ? snapshot.getCurrentPrice() : BigDecimal.ZERO))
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
        String shadowSignal = directionAgreed ? decisionA.getDecision() : "HOLD";
        ShadowGateDetailDto shadowGate = buildShadowGateDetail(shadowSignal, finalResult, snapshot, mtfContext,
                panelMaxLeverage, hardStopLossPct, minConfidence);
        shadowDecisionService.record(providerLabel, symbol, shadowSignal, finalResult, snapshot, mtfContext,
                panelMaxLeverage, minConfidence, hardStopLossPct,
                passed, interceptReason, latency, shadowGate);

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

    /**
     * 持仓期动态离场复核：当结构指标走弱或持仓久滞未盈利时，由大脑评估是否应提前 CLOSE 止损/落袋
     */
    public LlmDecisionDto evaluatePositionExit(TradingPosition position) {
        if (position == null || position.getSymbol() == null || !isStrategyRunning()) {
            return null;
        }
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config == null || !"RUNNING".equalsIgnoreCase(config.getStatus())) {
            return null;
        }
        String symbol = position.getSymbol().trim().toUpperCase();
        long startTime = System.currentTimeMillis();
        List<KlineTimeframe> timeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext mtfContext = marketDataService.getMultiTimeframeContext(symbol, timeframes);
        MarketSnapshot snapshot = (mtfContext != null && mtfContext.getBaseSnapshot() != null)
                ? mtfContext.getBaseSnapshot()
                : marketDataService.getSnapshot(symbol);

        String systemPrompt = promptBuilder.buildPositionExitSystemPrompt();
        String userPrompt = promptBuilder.buildPositionExitUserPrompt(position, mtfContext);
        List<String> providers = parseProviders(config.getLlmProvider());

        LlmDecisionDto result;
        if (providers.size() >= 2) {
            LlmClient clientA = getClient(providers.get(0));
            LlmClient clientB = getClient(providers.get(1));
            CompletableFuture<LlmDecisionDto> fA = CompletableFuture.supplyAsync(
                    () -> clientA.generateDecision(systemPrompt, userPrompt, snapshot, symbol), DUAL_LLM_EXECUTOR);
            CompletableFuture<LlmDecisionDto> fB = CompletableFuture.supplyAsync(
                    () -> clientB.generateDecision(systemPrompt, userPrompt, snapshot, symbol), DUAL_LLM_EXECUTOR);
            LlmDecisionDto dA = fA.join();
            LlmDecisionDto dB = fB.join();
            boolean bothClose = "CLOSE".equalsIgnoreCase(dA.getDecision()) && "CLOSE".equalsIgnoreCase(dB.getDecision());
            int avgConf = (dA.getConfidence() + dB.getConfidence()) / 2;
            int minConf = Math.min(dA.getConfidence(), dB.getConfidence());
            boolean closeApproved = bothClose && avgConf >= EXIT_CONFIDENCE_THRESHOLD && minConf >= EXIT_CONFIDENCE_THRESHOLD;
            result = LlmDecisionDto.builder()
                    .decision(closeApproved ? "CLOSE" : "HOLD")
                    .targetSymbol(symbol)
                    .confidence(avgConf)
                    .suggestedLeverage(position.getLeverage() != null ? position.getLeverage() : 2)
                    .marketRegime(dA.getMarketRegime())
                    .reasoning(String.format("【持仓退出复核 %s】%s:%s(%d%%) | %s:%s(%d%%)\n• %s\n• %s",
                            closeApproved ? "确认离场" : "继续持有",
                            providers.get(0), dA.getDecision(), dA.getConfidence(),
                            providers.get(1), dB.getDecision(), dB.getConfidence(),
                            dA.getReasoning(), dB.getReasoning()))
                    .riskWarning(dA.getRiskWarning())
                    .primaryProvider(providers.get(0))
                    .secondaryProvider(providers.get(1))
                    .isCrossValidated(1)
                    .systemPrompt(systemPrompt)
                    .userPrompt(userPrompt)
                    .build();
        } else {
            String provider = providers.get(0);
            LlmDecisionDto d = getClient(provider).generateDecision(systemPrompt, userPrompt, snapshot, symbol);
            boolean closeApproved = "CLOSE".equalsIgnoreCase(d.getDecision()) && d.getConfidence() >= EXIT_CONFIDENCE_THRESHOLD;
            if (!closeApproved && "CLOSE".equalsIgnoreCase(d.getDecision())) {
                d.setDecision("HOLD");
            }
            result = LlmDecisionDto.builder()
                    .decision("CLOSE".equalsIgnoreCase(d.getDecision()) ? "CLOSE" : "HOLD")
                    .targetSymbol(symbol)
                    .confidence(d.getConfidence())
                    .suggestedLeverage(position.getLeverage() != null ? position.getLeverage() : 2)
                    .marketRegime(d.getMarketRegime())
                    .reasoning("【持仓退出复核】" + d.getReasoning())
                    .riskWarning(d.getRiskWarning())
                    .primaryProvider(provider)
                    .isCrossValidated(0)
                    .systemPrompt(systemPrompt)
                    .userPrompt(userPrompt)
                    .rawResponse(d.getRawResponse())
                    .build();
        }

        long latency = System.currentTimeMillis() - startTime;
        if (isStrategyRunning()) {
            boolean isClose = "CLOSE".equalsIgnoreCase(result.getDecision());
            String providerLabel = result.getSecondaryProvider() != null
                    ? truncateToMax(result.getPrimaryProvider() + "+" + result.getSecondaryProvider(), 32)
                    : result.getPrimaryProvider();
            Object logContext = mtfContext != null ? mtfContext : snapshot;
            saveDecisionLog(providerLabel, "ExitReviewer", symbol, logContext, result,
                    isClose, isClose ? null : "持仓复核维持持有", latency);
        }
        return result;
    }

    /**
     * 开仓方向距最近 [强] 阻击位的动态最小空间：
     * max(0.5%, 按最终杠杆换算的止损价距 × 1.2)，避免门槛低于真实止损距离导致"贴墙开仓"。
     */
    private double resolveRequiredEntrySpace(int leverage, BigDecimal hardStopLossPct) {
        if (leverage <= 0 || hardStopLossPct == null || hardStopLossPct.compareTo(BigDecimal.ZERO) <= 0) {
            return QuantPromptBuilder.MIN_STRONG_SPACE_RATIO;
        }
        BigDecimal exchangeStopPct = hardStopLossRule.resolveExchangeStopLossPct(leverage, hardStopLossPct);
        double stopPricePct = exchangeStopPct.doubleValue() / leverage;
        return Math.max(QuantPromptBuilder.MIN_STRONG_SPACE_RATIO, stopPricePct * ENTRY_MIN_SPACE_RR);
    }

    /**
     * 代码层硬风控门禁：独立于大模型主观打分，强制拦截震荡市追单、大周期逆势、超买超卖极值追单以及贴脸 [强] 阻击位开仓
     */
    private String validateHardEntryRiskGates(String rawDecision, int avgConfidence, int minConfidence,
                                              MarketSnapshot snapshot,
                                              MultiTimeframeMarketContext mtfContext, int leverage,
                                              BigDecimal hardStopLossPct, String dualConfDetail) {
        if (!isConfidenceQualified(avgConfidence) || !isConfidenceQualified(minConfidence)) {
            if (dualConfDetail != null) {
                return String.format("双模型置信度未达 %d%% 门槛 %s", CONFIDENCE_THRESHOLD, dualConfDetail);
            }
            return String.format("模型置信度 %d%% 低于 %d%% 决策红线，拦截开仓操作", avgConfidence, CONFIDENCE_THRESHOLD);
        }

        boolean isLong = "BUY_LONG".equalsIgnoreCase(rawDecision);
        boolean isShort = "SELL_SHORT".equalsIgnoreCase(rawDecision);
        if (!isLong && !isShort) {
            return null;
        }

        if (!riskGuard.isSafeToOpen(snapshot, leverage)) {
            return "黑天鹅风控守卫(点差或波动率)检测异常，拦截开仓操作";
        }

        BigDecimal currentPrice = (snapshot != null && snapshot.getCurrentPrice() != null) ? snapshot.getCurrentPrice() : BigDecimal.ZERO;
        if (mtfContext != null && mtfContext.getTimeframeSnapshots() != null && !mtfContext.getTimeframeSnapshots().isEmpty()) {
            List<TimeframeSnapshot> tfs = mtfContext.getTimeframeSnapshots();
            TimeframeSnapshot macroTf = tfs.get(0);
            TimeframeSnapshot structureTf = tfs.size() >= 2 ? tfs.get(1) : macroTf;

            // 1. 代码计算的宏观主趋势逆势拦截（以最长周期 EMA20/EMA50 排列为准，不再采信 LLM 自报 marketRegime）
            if (currentPrice.compareTo(BigDecimal.ZERO) > 0) {
                int macroBias = resolveTrendBias(macroTf, currentPrice);
                int structureBias = resolveTrendBias(structureTf, currentPrice);
                if (isLong) {
                    if (macroBias == TREND_BEAR) {
                        return String.format("宏观周期(%s)为空头排列，硬风控拦截逆势做多",
                                macroTf.getTimeframe());
                    }
                    if (macroBias == TREND_NEUTRAL && structureBias == TREND_BEAR) {
                        return String.format("宏观周期(%s)缠绕且结构周期(%s)为空头排列，硬风控拦截做多",
                                macroTf.getTimeframe(), structureTf.getTimeframe());
                    }
                } else if (isShort) {
                    if (macroBias == TREND_BULL) {
                        return String.format("宏观周期(%s)为多头排列，硬风控拦截逆势做空",
                                macroTf.getTimeframe());
                    }
                    if (macroBias == TREND_NEUTRAL && structureBias == TREND_BULL) {
                        return String.format("宏观周期(%s)缠绕且结构周期(%s)为多头排列，硬风控拦截做空",
                                macroTf.getTimeframe(), structureTf.getTimeframe());
                    }
                }
            }

            // 2. 结构周期 RSI 超买/超卖极值防追单拦截
            if (structureTf != null && structureTf.getRsi14() != null) {
                if (isLong && structureTf.getRsi14().compareTo(LONG_RSI_OVERBOUGHT_LIMIT) > 0) {
                    return String.format("结构周期(%s) RSI=%s > 72 已处超买区间，硬风控拦截高位追多",
                            structureTf.getTimeframe(), structureTf.getRsi14());
                }
                if (isShort && structureTf.getRsi14().compareTo(SHORT_RSI_OVERSOLD_LIMIT) < 0) {
                    return String.format("结构周期(%s) RSI=%s < 28 已处超卖区间，硬风控拦截地板追空",
                            structureTf.getTimeframe(), structureTf.getRsi14());
                }
            }

            // 3. 临近资金费结算且费率对开仓方向不利时，拦截开仓
            if (isNearAdverseFunding(snapshot, isLong)) {
                return "临近 UTC 资金费结算且资金费率对开仓方向不利，硬风控拦截开仓";
            }

            // 4. 近端 [强] 支撑/阻力空间硬校验: 要求 >= max(0.5%, 止损价距 × 1.2)
            if (currentPrice.compareTo(BigDecimal.ZERO) > 0) {
                double nearestStrongDist = promptBuilder.findNearestStrongObstacleDistancePct(mtfContext, currentPrice, isLong);
                double requiredSpace = resolveRequiredEntrySpace(leverage, hardStopLossPct);
                if (nearestStrongDist >= 0.0 && nearestStrongDist < requiredSpace) {
                    String distPctStr = BigDecimal.valueOf(nearestStrongDist * 100.0)
                            .setScale(2, RoundingMode.HALF_UP).toPlainString();
                    String minSpaceStr = BigDecimal.valueOf(requiredSpace * 100.0)
                            .setScale(2, RoundingMode.HALF_UP).toPlainString();
                    return String.format("%s 方向距最近[强]%s仅 %s%% (< 要求 %s%%)，贴脸阻击位盈亏比不足，硬风控拦截",
                            isLong ? "做多" : "做空", isLong ? "阻力" : "支撑", distPctStr, minSpaceStr);
                }
            }
        }

        return null;
    }

    /**
     * 下单前空间二次校验：用最终杠杆重新计算动态最小空间，并取最新行情，
     * 防止 LLM 研判时达标、真正下单时价格已靠近强阻击位。
     *
     * @return null 表示通过；非 null 为拦截原因
     */
    public String checkEntrySpaceAtExecution(String symbol, String decision, int leverage, BigDecimal hardStopLossPct) {
        StrategyConfig config = strategyConfigMapper.selectById(1L);
        if (config == null || !"RUNNING".equalsIgnoreCase(config.getStatus())) {
            return "策略已停止";
        }
        boolean isLong = "BUY_LONG".equalsIgnoreCase(decision);
        if (!isLong && !"SELL_SHORT".equalsIgnoreCase(decision)) {
            return null;
        }
        List<KlineTimeframe> timeframes = KlineTimeframe.parseListOrDefault(config.getKlineTimeframes());
        MultiTimeframeMarketContext mtfContext = marketDataService.getMultiTimeframeContext(symbol, timeframes);
        MarketSnapshot snapshot = (mtfContext != null && mtfContext.getBaseSnapshot() != null)
                ? mtfContext.getBaseSnapshot()
                : marketDataService.getSnapshot(symbol);
        if (snapshot == null || snapshot.getCurrentPrice() == null
                || snapshot.getCurrentPrice().compareTo(BigDecimal.ZERO) <= 0) {
            return "行情快照未就绪";
        }
        double nearest = promptBuilder.findNearestStrongObstacleDistancePct(
                mtfContext, snapshot.getCurrentPrice(), isLong);
        double required = resolveRequiredEntrySpace(leverage, hardStopLossPct);
        if (nearest >= 0.0 && nearest < required) {
            return String.format("%s 方向距最近[强]%s仅 %.2f%% (< 要求 %.2f%%)，下单前空间校验拦截",
                    isLong ? "做多" : "做空", isLong ? "阻力" : "支撑",
                    nearest * 100.0, required * 100.0);
        }
        return null;
    }

    /**
     * 构建影子评估门禁明细：同时计算旧 0.5% 门槛与新动态门槛的放行结果，
     * 便于后续统计"新门槛拦掉的单是否真的更差"。
     */
    private ShadowGateDetailDto buildShadowGateDetail(String signalDecision, LlmDecisionDto decision,
                                                       MarketSnapshot snapshot,
                                                       MultiTimeframeMarketContext mtfContext, int leverage,
                                                       BigDecimal hardStopLossPct, int minConfidence) {
        BigDecimal price = snapshot != null ? snapshot.getCurrentPrice() : null;
        boolean isLong = "BUY_LONG".equalsIgnoreCase(signalDecision);
        boolean isShort = "SELL_SHORT".equalsIgnoreCase(signalDecision);
        double nearest = -1.0;
        if (price != null && price.compareTo(BigDecimal.ZERO) > 0 && (isLong || isShort)) {
            nearest = promptBuilder.findNearestStrongObstacleDistancePct(mtfContext, price, isLong);
        }
        double oldRequired = QuantPromptBuilder.MIN_STRONG_SPACE_RATIO;
        double newRequired = resolveRequiredEntrySpace(leverage, hardStopLossPct);
        boolean oldPass = nearest < 0 || nearest >= oldRequired;
        boolean newPass = nearest < 0 || nearest >= newRequired;
        double stopPricePct = 0.0;
        if (leverage > 0 && hardStopLossPct != null && hardStopLossPct.compareTo(BigDecimal.ZERO) > 0) {
            stopPricePct = hardStopLossRule.resolveExchangeStopLossPct(leverage, hardStopLossPct).doubleValue() / leverage;
        }
        String regime = decision.getMarketRegime() != null
                ? decision.getMarketRegime().trim().toUpperCase() : "";
        boolean regimePass = !"CHOPPY".equals(regime) && !"EXTREME_VOLATILE".equals(regime);
        return ShadowGateDetailDto.builder()
                .stopPricePct(BigDecimal.valueOf(stopPricePct).setScale(6, RoundingMode.HALF_UP))
                .oldRequiredSpacePct(BigDecimal.valueOf(oldRequired).setScale(6, RoundingMode.HALF_UP))
                .newRequiredSpacePct(BigDecimal.valueOf(newRequired).setScale(6, RoundingMode.HALF_UP))
                .nearestStrongDistPct(BigDecimal.valueOf(nearest).setScale(6, RoundingMode.HALF_UP))
                .oldSpacePass(oldPass)
                .newSpacePass(newPass)
                .confidencePass(isConfidenceQualified(minConfidence))
                .regimePass(regimePass)
                .build();
    }

    /**
     * 是否处于"资金费结算前 30 分钟 + 费率对开仓方向不利"的窗口。
     * 做多在正费率下付款、做空在负费率下付款，这两种情况视为不利。
     */
    private boolean isNearAdverseFunding(MarketSnapshot snapshot, boolean isLong) {
        if (snapshot == null || snapshot.getFundingRate() == null) {
            return false;
        }
        BigDecimal rate = snapshot.getFundingRate();
        if (rate.abs().compareTo(FUNDING_ADVERSE_MIN_RATE) < 0) {
            return false;
        }
        boolean adverse = isLong
                ? rate.compareTo(BigDecimal.ZERO) > 0
                : rate.compareTo(BigDecimal.ZERO) < 0;
        if (!adverse) {
            return false;
        }
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime next = resolveNextFundingBoundaryUtc(nowUtc);
        return Duration.between(nowUtc, next).toMinutes() <= FUNDING_ENTRY_BLACKOUT_MINUTES;
    }

    private LocalDateTime resolveNextFundingBoundaryUtc(LocalDateTime nowUtc) {
        LocalDateTime dayStart = nowUtc.toLocalDate().atStartOfDay();
        LocalDateTime next8 = dayStart.plusHours(8);
        LocalDateTime next16 = dayStart.plusHours(16);
        LocalDateTime next24 = dayStart.plusHours(24);
        if (nowUtc.isBefore(next8)) {
            return next8;
        }
        if (nowUtc.isBefore(next16)) {
            return next16;
        }
        return next24;
    }

    /**
     * 注释：根据周期快照的 EMA20/EMA50 排列与现价位置判断趋势偏向
     * 时间：2026/12/9
     * 作者：郭翰林
     * 说明：现价在 EMA20 上方且 EMA20>EMA50 视为多头排列；反之为空头排列；其余为缠绕。
     */
    private int resolveTrendBias(TimeframeSnapshot tf, BigDecimal price) {
        if (tf == null || price == null || price.compareTo(BigDecimal.ZERO) <= 0
                || tf.getEma20() == null || tf.getEma50() == null) {
            return TREND_NEUTRAL;
        }
        if (price.compareTo(tf.getEma20()) > 0 && tf.getEma20().compareTo(tf.getEma50()) > 0) {
            return TREND_BULL;
        }
        if (price.compareTo(tf.getEma20()) < 0 && tf.getEma20().compareTo(tf.getEma50()) < 0) {
            return TREND_BEAR;
        }
        return TREND_NEUTRAL;
    }

    /**
     * 注释：代码侧统一计算市场体制，避免直接采信大模型自报的 marketRegime
     * 时间：2026/12/9
     * 作者：郭翰林
     * 说明：以最长周期（配置含 1d 时即日线）EMA20/EMA50 排列为准；宏观缠绕时归为 CHOPPY。
     */
    public String resolveComputedMarketRegime(MultiTimeframeMarketContext mtfContext, BigDecimal currentPrice) {
        if (mtfContext == null || mtfContext.getTimeframeSnapshots() == null
                || mtfContext.getTimeframeSnapshots().isEmpty()) {
            return "UNKNOWN";
        }
        BigDecimal price = (currentPrice != null && currentPrice.compareTo(BigDecimal.ZERO) > 0)
                ? currentPrice
                : (mtfContext.getBaseSnapshot() != null ? mtfContext.getBaseSnapshot().getCurrentPrice() : null);
        int macroBias = resolveTrendBias(mtfContext.getTimeframeSnapshots().get(0), price);
        if (macroBias == TREND_BEAR) {
            return "TRENDING_DOWN";
        }
        if (macroBias == TREND_BULL) {
            return "TRENDING_UP";
        }
        return "CHOPPY";
    }

    private int resolvePanelMaxLeverage(StrategyConfig config) {
        if (config != null && config.getLeverage() != null && config.getLeverage() > 0) {
            return Math.max(1, Math.min(MAX_LEVERAGE_LIMIT, config.getLeverage()));
        }
        return 5;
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
