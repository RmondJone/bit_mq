package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ShadowDecisionListResponseDto;
import com.bitmq.domain.dto.ShadowDecisionPageParamDto;
import com.bitmq.domain.dto.ShadowDecisionPageResponseDto;
import com.bitmq.domain.dto.ShadowSummaryResponseDto;
import com.bitmq.domain.entity.LlmShadowDecision;
import com.bitmq.mapper.LlmShadowDecisionMapper;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

@Tag(name = "LLM 影子决策评估接口")
@RestController
@RequestMapping("/api/shadow")
@RequiredArgsConstructor
public class AppShadowController {

    private final LlmShadowDecisionMapper shadowDecisionMapper;

    @Operation(summary = "获取最近的影子决策记录 (轻量列，首页面板使用)")
    @GetMapping("/list")
    public Result<ShadowDecisionListResponseDto> list(@RequestParam(defaultValue = "20") int limit,
                                                      @RequestParam(defaultValue = "true") boolean directionalOnly) {
        int size = Math.max(1, Math.min(200, limit));
        LambdaQueryWrapper<LlmShadowDecision> wrapper = new LambdaQueryWrapper<>();
        applyLightColumns(wrapper);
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

    @Operation(summary = "多条件分页查询影子决策历史 (轻量列，不含 prompt/raw/context)")
    @PostMapping("/page")
    public Result<ShadowDecisionPageResponseDto> page(@Valid @RequestBody ShadowDecisionPageParamDto param) {
        int pageNo = param.getPageNo() != null && param.getPageNo() > 0 ? param.getPageNo() : 1;
        int pageSize = param.getPageSize() != null && param.getPageSize() > 0
                ? Math.min(param.getPageSize(), 200) : 20;

        LambdaQueryWrapper<LlmShadowDecision> wrapper = new LambdaQueryWrapper<>();
        applyLightColumns(wrapper);

        boolean directionalOnly = param.getDirectionalOnly() == null || Boolean.TRUE.equals(param.getDirectionalOnly());
        if (param.getDecision() != null && !param.getDecision().trim().isEmpty()) {
            wrapper.eq(LlmShadowDecision::getDecision, param.getDecision().trim().toUpperCase());
        } else if (directionalOnly) {
            wrapper.in(LlmShadowDecision::getDecision, "BUY_LONG", "SELL_SHORT");
        }

        if (param.getSymbol() != null && !param.getSymbol().trim().isEmpty()) {
            wrapper.eq(LlmShadowDecision::getSymbol, param.getSymbol().trim().toUpperCase());
        }
        if (param.getOverallPass() != null) {
            wrapper.eq(LlmShadowDecision::getOverallPass, param.getOverallPass());
        }

        LocalDateTime start = parseDateTime(param.getStartTime(), false);
        if (start != null) {
            wrapper.ge(LlmShadowDecision::getCreateTime, start);
        }
        LocalDateTime end = parseDateTime(param.getEndTime(), true);
        if (end != null) {
            wrapper.le(LlmShadowDecision::getCreateTime, end);
        }

        wrapper.orderByDesc(LlmShadowDecision::getCreateTime);

        Page<LlmShadowDecision> result = shadowDecisionMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        return Result.success(ShadowDecisionPageResponseDto.builder()
                .list(result.getRecords())
                .total(result.getTotal())
                .pageNo(pageNo)
                .pageSize(pageSize)
                .build());
    }

    @Operation(summary = "查询单条影子决策详情 (含完整 prompt/raw/context，按需加载)")
    @GetMapping("/detail")
    public Result<LlmShadowDecision> detail(@RequestParam Long id) {
        LlmShadowDecision row = id != null ? shadowDecisionMapper.selectById(id) : null;
        return Result.success(row);
    }

    @Operation(summary = "影子决策汇总: 门禁放行率、后续方向收益、方向准确率 (按方向性决策统计)")
    @GetMapping("/summary")
    public Result<ShadowSummaryResponseDto> summary(@RequestParam(defaultValue = "2000") int limit) {
        int size = Math.max(1, Math.min(5000, limit));
        LambdaQueryWrapper<LlmShadowDecision> wrapper = new LambdaQueryWrapper<>();
        // 注释：直接在 SQL 层过滤方向性决策，避免被海量 HOLD 稀释样本（原来 2000 行里只剩 ~40 条方向性）
        applyLightColumns(wrapper);
        wrapper.in(LlmShadowDecision::getDecision, "BUY_LONG", "SELL_SHORT")
                .orderByDesc(LlmShadowDecision::getCreateTime)
                .last("LIMIT " + size);
        List<LlmShadowDecision> directional = shadowDecisionMapper.selectList(wrapper);

        List<LlmShadowDecision> blocked = directional.stream()
                .filter(r -> Integer.valueOf(1).equals(r.getOldSpacePass())
                        && Integer.valueOf(0).equals(r.getNewSpacePass()))
                .toList();
        List<LlmShadowDecision> allowed = directional.stream()
                .filter(r -> Integer.valueOf(1).equals(r.getNewSpacePass()))
                .toList();

        long evaluated = directional.stream().filter(r -> r.getEvaluatedTime() != null).count();
        long correct1h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect1h())).count();
        long evaluated1h = directional.stream().filter(r -> r.getCorrect1h() != null).count();
        long correct4h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect4h())).count();
        long evaluated4h = directional.stream().filter(r -> r.getCorrect4h() != null).count();
        long correct24h = directional.stream().filter(r -> Integer.valueOf(1).equals(r.getCorrect24h())).count();
        long evaluated24h = directional.stream().filter(r -> r.getCorrect24h() != null).count();

        return Result.success(ShadowSummaryResponseDto.builder()
                .total((long) directional.size())
                .buyLongCount(directional.stream().filter(r -> "BUY_LONG".equalsIgnoreCase(r.getDecision())).count())
                .sellShortCount(directional.stream().filter(r -> "SELL_SHORT".equalsIgnoreCase(r.getDecision())).count())
                .holdCount(0L)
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

    /**
     * 注释：列表/汇总只查轻量列，排除 prompt/raw/context 三个大字段，避免轮询把大文本读出来
     * 时间：2026/12/9
     * 作者：郭翰林
     */
    private void applyLightColumns(LambdaQueryWrapper<LlmShadowDecision> wrapper) {
        wrapper.select(LlmShadowDecision.class, info ->
                !"prompt".equals(info.getColumn())
                        && !"raw_response".equals(info.getColumn())
                        && !"market_context_json".equals(info.getColumn()));
    }

    private LocalDateTime parseDateTime(String timeStr, boolean isEnd) {
        if (timeStr == null || timeStr.trim().isEmpty()) {
            return null;
        }
        String s = timeStr.trim().replace("T", " ");
        try {
            if (s.length() == 10) {
                return isEnd ? LocalDate.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd")).atTime(LocalTime.MAX)
                        : LocalDate.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd")).atStartOfDay();
            }
            if (s.length() >= 19) {
                return LocalDateTime.parse(s.substring(0, 19), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            }
        } catch (Exception ignored) {
        }
        return null;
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
