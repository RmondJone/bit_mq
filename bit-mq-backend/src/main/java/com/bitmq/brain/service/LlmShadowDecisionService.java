package com.bitmq.brain.service;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.util.LlmModelUtil;
import com.bitmq.domain.dto.ShadowGateDetailDto;
import com.bitmq.domain.entity.LlmShadowDecision;
import com.bitmq.mapper.LlmShadowDecisionMapper;
import com.bitmq.market.model.MarketSnapshot;
import com.bitmq.market.model.MultiTimeframeMarketContext;
import com.bitmq.market.model.TimeframeSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 影子决策录制：把每次 LLM 决策的行情快照、门禁明细、prompt/原始返回落库，
 * 供后续定时回填 1h/4h/24h 方向收益，验证真实 LLM 信号与新旧门禁的效果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmShadowDecisionService {

    private final LlmShadowDecisionMapper shadowDecisionMapper;
    private final ObjectMapper objectMapper;

    public void record(String provider, String symbol, String signalDecision, LlmDecisionDto decision,
                       MarketSnapshot snapshot, MultiTimeframeMarketContext mtfContext,
                       int leverage, int minConfidence, BigDecimal hardStopLossPct,
                       boolean passed, String interceptReason, long latencyMs,
                       ShadowGateDetailDto gate) {
        if (decision == null || symbol == null) {
            return;
        }
        // 注释：影子评估只关注方向性信号；HOLD/CLOSE 不再写入影子表，完整记录仍保留在 t_llm_decision_log
        boolean directional = "BUY_LONG".equalsIgnoreCase(signalDecision)
                || "SELL_SHORT".equalsIgnoreCase(signalDecision);
        if (!directional) {
            return;
        }
        try {
            LlmShadowDecision entity = new LlmShadowDecision();
            entity.setProvider(truncate(provider, 64));
            entity.setSymbol(truncate(symbol.toUpperCase(), 32));
            entity.setDecision(truncate(signalDecision, 16));
            entity.setConfidence(decision.getConfidence());
            entity.setMinConfidence(minConfidence);
            entity.setMarketRegime(truncate(decision.getMarketRegime(), 32));
            entity.setDecisionPrice(snapshot != null ? snapshot.getCurrentPrice() : null);
            entity.setAtr(resolveHourlyAtr(mtfContext, snapshot));
            entity.setLeverage(leverage);
            entity.setHardStopPct(hardStopLossPct);
            if (gate != null) {
                entity.setStopPricePct(gate.getStopPricePct());
                entity.setOldRequiredSpacePct(gate.getOldRequiredSpacePct());
                entity.setNewRequiredSpacePct(gate.getNewRequiredSpacePct());
                entity.setNearestStrongDistPct(gate.getNearestStrongDistPct());
                entity.setOldSpacePass(gate.isOldSpacePass() ? 1 : 0);
                entity.setNewSpacePass(gate.isNewSpacePass() ? 1 : 0);
                entity.setConfidencePass(gate.isConfidencePass() ? 1 : 0);
                entity.setRegimePass(gate.isRegimePass() ? 1 : 0);
            }
            entity.setOverallPass(passed ? 1 : 0);
            entity.setInterceptReason(truncate(interceptReason, 512));
            entity.setReasoning(decision.getReasoning());
            entity.setRiskWarning(truncate(decision.getRiskWarning(), 512));
            // 方向性决策保存完整的 prompt / 原始返回 / 行情快照，便于后续复盘
            entity.setPrompt(LlmModelUtil.formatLlmPrompt(decision));
            entity.setRawResponse(LlmModelUtil.resolveLlmRawResponse(decision));
            entity.setMarketContextJson(mtfContext != null ? objectMapper.writeValueAsString(mtfContext) : null);
            entity.setLatencyMs(latencyMs);
            entity.setCreateTime(LocalDateTime.now());
            shadowDecisionMapper.insert(entity);
        } catch (Exception e) {
            // 影子录制失败绝不影响真实交易链路
            log.warn("【影子决策录制】失败: symbol={}, err={}", symbol, e.getMessage());
        }
    }

    private String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }

    private BigDecimal resolveHourlyAtr(MultiTimeframeMarketContext mtfContext, MarketSnapshot snapshot) {
        if (mtfContext != null && mtfContext.getTimeframeSnapshots() != null) {
            for (TimeframeSnapshot tf : mtfContext.getTimeframeSnapshots()) {
                if (tf != null && "1h".equalsIgnoreCase(tf.getTimeframe())) {
                    return tf.getAtr();
                }
            }
        }
        return snapshot != null ? snapshot.getAtr() : null;
    }
}
