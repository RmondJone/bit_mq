package com.bitmq.brain.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.LlmShadowDecision;
import com.bitmq.mapper.LlmShadowDecisionMapper;
import com.bitmq.market.model.KlineBar;
import com.bitmq.market.model.KlineTimeframe;
import com.bitmq.market.service.MarketDataService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 影子评估定时任务：为已录制的 LLM 决策回填 1h/4h/24h 后的方向收益。
 * 只记录方向收益，不模拟具体止盈止损；离场规则对比可用录制的决策 + 历史 K 线离线回放。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShadowDecisionEvaluationService {

    private static final long HOUR_MS = 3_600_000L;
    private static final int MAX_ROWS_PER_RUN = 200;
    private static final int LOOKBACK_DAYS = 7;

    private final LlmShadowDecisionMapper shadowDecisionMapper;
    private final MarketDataService marketDataService;

    // 独立单线程：避免影子回填占用 Spring 默认的单线程调度器，阻塞每秒一次的 strategyTickLoop
    private final ExecutorService evaluationExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "shadow-decision-evaluator");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean evaluationRunning = new AtomicBoolean(false);

    @PreDestroy
    public void shutdownEvaluationExecutor() {
        evaluationExecutor.shutdownNow();
    }

    @Scheduled(fixedDelay = 300_000L)
    public void evaluatePending() {
        if (!evaluationRunning.compareAndSet(false, true)) {
            return;
        }
        evaluationExecutor.submit(() -> {
            try {
                doEvaluatePending();
            } catch (Exception e) {
                log.warn("【影子评估】任务执行异常: {}", e.getMessage(), e);
            } finally {
                evaluationRunning.set(false);
            }
        });
    }

    private void doEvaluatePending() {
        List<LlmShadowDecision> rows;
        try {
            rows = shadowDecisionMapper.selectList(new LambdaQueryWrapper<LlmShadowDecision>()
                    .isNull(LlmShadowDecision::getEvaluatedTime)
                    .ge(LlmShadowDecision::getCreateTime, LocalDateTime.now().minusDays(LOOKBACK_DAYS))
                    .orderByAsc(LlmShadowDecision::getId)
                    .last("LIMIT " + MAX_ROWS_PER_RUN));
        } catch (Exception e) {
            log.warn("【影子评估】查询待评估决策失败: {}", e.getMessage());
            return;
        }
        if (rows == null || rows.isEmpty()) {
            return;
        }
        int evaluated = 0;
        for (LlmShadowDecision row : rows) {
            try {
                if (evaluateOne(row)) {
                    evaluated++;
                }
            } catch (Exception e) {
                log.warn("【影子评估】单条评估异常 id={}, symbol={}, err={}",
                        row.getId(), row.getSymbol(), e.getMessage());
            }
        }
        if (evaluated > 0) {
            log.info("【影子评估】本轮完成 {} 条决策的后续收益回填", evaluated);
        }
    }

    private boolean evaluateOne(LlmShadowDecision row) {
        if (row.getCreateTime() == null || row.getDecisionPrice() == null
                || row.getDecisionPrice().compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        long baseMs = row.getCreateTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

        List<KlineBar> bars = new ArrayList<>(marketDataService.getKlineHistory(row.getSymbol(), KlineTimeframe.H1));
        if (bars.isEmpty()) {
            return false;
        }
        bars.sort(Comparator.comparingLong(KlineBar::getOpenTime));

        boolean changed = false;
        if (row.getForward1hPct() == null && now >= baseMs + HOUR_MS) {
            BigDecimal price = priceAt(bars, baseMs + HOUR_MS);
            if (price != null) {
                applyForward(row, 1, price);
                changed = true;
            }
        }
        if (row.getForward4hPct() == null && now >= baseMs + 4 * HOUR_MS) {
            BigDecimal price = priceAt(bars, baseMs + 4 * HOUR_MS);
            if (price != null) {
                applyForward(row, 4, price);
                changed = true;
            }
        }
        if (row.getForward24hPct() == null && now >= baseMs + 24 * HOUR_MS) {
            BigDecimal price = priceAt(bars, baseMs + 24 * HOUR_MS);
            if (price != null) {
                applyForward(row, 24, price);
                changed = true;
            }
        }
        if (row.getForward1hPct() != null && row.getForward4hPct() != null
                && row.getForward24hPct() != null && row.getEvaluatedTime() == null) {
            row.setEvaluatedTime(LocalDateTime.now());
            changed = true;
        }
        if (changed) {
            shadowDecisionMapper.updateById(row);
        }
        return changed;
    }

    /**
     * 取目标时间点之前最后一根已收盘 1h K 线的收盘价，避免使用未来数据。
     */
    private BigDecimal priceAt(List<KlineBar> bars, long targetMs) {
        BigDecimal price = null;
        for (KlineBar bar : bars) {
            if (bar == null || !bar.isClosed() || bar.getClose() == null) {
                continue;
            }
            long closeTime = bar.getCloseTime() > 0 ? bar.getCloseTime() : bar.getOpenTime() + HOUR_MS;
            if (closeTime <= targetMs) {
                price = bar.getClose();
            } else {
                break;
            }
        }
        return price;
    }

    private void applyForward(LlmShadowDecision row, int horizon, BigDecimal targetPrice) {
        BigDecimal entry = row.getDecisionPrice();
        BigDecimal raw = targetPrice.subtract(entry).divide(entry, 8, RoundingMode.HALF_UP);
        String decision = row.getDecision() != null ? row.getDecision().toUpperCase() : "";
        BigDecimal directed = raw;
        Integer correct = null;
        if ("BUY_LONG".equals(decision)) {
            directed = raw;
            correct = raw.compareTo(BigDecimal.ZERO) > 0 ? 1 : 0;
        } else if ("SELL_SHORT".equals(decision)) {
            directed = raw.negate();
            correct = raw.compareTo(BigDecimal.ZERO) < 0 ? 1 : 0;
        }
        if (horizon == 1) {
            row.setForward1hPct(directed);
            row.setCorrect1h(correct);
        } else if (horizon == 4) {
            row.setForward4hPct(directed);
            row.setCorrect4h(correct);
        } else if (horizon == 24) {
            row.setForward24hPct(directed);
            row.setCorrect24h(correct);
        }
    }
}
