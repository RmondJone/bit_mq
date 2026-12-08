package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ShadowDecisionListResponseDto;
import com.bitmq.domain.dto.ShadowSummaryResponseDto;
import com.bitmq.domain.entity.LlmShadowDecision;
import com.bitmq.mapper.LlmShadowDecisionMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

@Tag(name = "LLM 影子决策评估接口")
@RestController
@RequestMapping("/api/shadow")
@RequiredArgsConstructor
public class AppShadowController {

    private final LlmShadowDecisionMapper shadowDecisionMapper;

    @Operation(summary = "获取最近的影子决策记录")
    @GetMapping("/list")
    public Result<ShadowDecisionListResponseDto> list(@RequestParam(defaultValue = "50") int limit,
                                                      @RequestParam(defaultValue = "true") boolean directionalOnly) {
        int size = Math.max(1, Math.min(200, limit));
        LambdaQueryWrapper<LlmShadowDecision> wrapper = new LambdaQueryWrapper<>();
        if (directionalOnly) {
            wrapper.in(LlmShadowDecision::getDecision, "BUY_LONG", "SELL_SHORT");
        }
        wrapper.orderByDesc(LlmShadowDecision::getCreateTime).last("LIMIT " + size);
        List<LlmShadowDecision> list = shadowDecisionMapper.selectList(wrapper);
        Long total = shadowDecisionMapper.selectCount(new LambdaQueryWrapper<>());
        return Result.success(ShadowDecisionListResponseDto.builder()
                .list(list)
                .total(total)
                .build());
    }

    @Operation(summary = "影子决策汇总: 门禁放行率、后续方向收益、方向准确率")
    @GetMapping("/summary")
    public Result<ShadowSummaryResponseDto> summary(@RequestParam(defaultValue = "2000") int limit) {
        int size = Math.max(1, Math.min(5000, limit));
        List<LlmShadowDecision> rows = shadowDecisionMapper.selectList(
                new LambdaQueryWrapper<LlmShadowDecision>()
                        .orderByDesc(LlmShadowDecision::getCreateTime)
                        .last("LIMIT " + size));

        List<LlmShadowDecision> directional = rows.stream()
                .filter(r -> "BUY_LONG".equalsIgnoreCase(r.getDecision())
                        || "SELL_SHORT".equalsIgnoreCase(r.getDecision()))
                .toList();
        List<LlmShadowDecision> blocked = directional.stream()
                .filter(r -> Integer.valueOf(1).equals(r.getOldSpacePass())
                        && Integer.valueOf(0).equals(r.getNewSpacePass()))
                .toList();
        List<LlmShadowDecision> allowed = directional.stream()
                .filter(r -> Integer.valueOf(1).equals(r.getNewSpacePass()))
                .toList();

        long evaluated = rows.stream().filter(r -> r.getEvaluatedTime() != null).count();
        long correct1h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect1h())).count();
        long evaluated1h = directional.stream().filter(r -> r.getCorrect1h() != null).count();
        long correct4h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect4h())).count();
        long evaluated4h = directional.stream().filter(r -> r.getCorrect4h() != null).count();
        long correct24h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect24h())).count();
        long evaluated24h = directional.stream().filter(r -> r.getCorrect24h() != null).count();

        return Result.success(ShadowSummaryResponseDto.builder()
                .total((long) rows.size())
                .buyLongCount(rows.stream().filter(r -> "BUY_LONG".equalsIgnoreCase(r.getDecision())).count())
                .sellShortCount(rows.stream().filter(r -> "SELL_SHORT".equalsIgnoreCase(r.getDecision())).count())
                .holdCount(rows.stream().filter(r -> "HOLD".equalsIgnoreCase(r.getDecision())
                        || "CLOSE".equalsIgnoreCase(r.getDecision())).count())
                .oldSpacePassCount(directional.stream()
                        .filter(r -> Integer.valueOf(1).equals(r.getOldSpacePass())).count())
                .newSpacePassCount(directional.stream()
                        .filter(r -> Integer.valueOf(1).equals(r.getNewSpacePass())).count())
                .overallPassCount(directional.stream()
                        .filter(r -> Integer.valueOf(1).equals(r.getOverallPass())).count())
                .evaluatedCount(evaluated)
                .directionalCount((long) directional.size())
                .evaluated1hCount(evaluated1h)
                .evaluated4hCount(evaluated4h)
                .evaluated24hCount(evaluated24h)
                .blockedByNewGateCount((long) blocked.size())
                .blockedAvgForward1hPct(avg(blocked, LlmShadowDecision::getForward1hPct))
                .blockedAvgForward4hPct(avg(blocked, LlmShadowDecision::getForward4hPct))
                .blockedAvgForward24hPct(avg(blocked, LlmShadowDecision::getForward24hPct))
                .allowedAvgForward1hPct(avg(allowed, LlmShadowDecision::getForward1hPct))
                .allowedAvgForward4hPct(avg(allowed, LlmShadowDecision::getForward4hPct))
                .allowedAvgForward24hPct(avg(allowed, LlmShadowDecision::getForward24hPct))
                .accuracy1hPct(accuracy(correct1h, evaluated1h))
                .accuracy4hPct(accuracy(correct4h, evaluated4h))
                .accuracy24hPct(accuracy(correct24h, evaluated24h))
                .build());
    }

    private Double avg(List<LlmShadowDecision> rows, Function<LlmShadowDecision, BigDecimal> getter) {
        List<BigDecimal> values = rows.stream().map(getter).filter(Objects::nonNull).toList();
        if (values.isEmpty()) {
            return null;
        }
        return values.stream().mapToDouble(BigDecimal::doubleValue).average().orElse(0.0) * 100.0;
    }

    private Double accuracy(long correct, long evaluated) {
        return evaluated > 0 ? (double) correct / evaluated * 100.0 : null;
    }
}
