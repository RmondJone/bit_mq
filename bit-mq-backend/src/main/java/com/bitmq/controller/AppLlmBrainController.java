package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ClosePositionParamDto;
import com.bitmq.domain.dto.LlmDecisionLogListResponseDto;
import com.bitmq.domain.dto.LlmDecisionLogPageParamDto;
import com.bitmq.domain.dto.LlmDecisionLogPageResponseDto;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.mapper.LlmDecisionLogMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Tag(name = "大模型量化大脑接口")
@RestController
@RequestMapping("/api/brain")
@RequiredArgsConstructor
public class AppLlmBrainController {

    private final QuantBrainService quantBrainService;
    private final LlmDecisionLogMapper decisionLogMapper;

    @Operation(summary = "手动触发大模型对指定币种进行量化推演评估")
    @PostMapping("/evaluate")
    public Result<LlmDecisionDto> evaluateSymbol(@RequestBody ClosePositionParamDto param) {
        String sym = param.getSymbol() != null && !param.getSymbol().trim().isEmpty() ? param.getSymbol().trim() : "BTCUSDT";
        LlmDecisionDto decision = quantBrainService.evaluateSymbol(sym);
        return Result.success(decision);
    }

    @Operation(summary = "获取大模型决策思考历史日志 (终端快速获取最近50条)")
    @GetMapping("/history")
    public Result<LlmDecisionLogListResponseDto> getDecisionHistory() {
        List<LlmDecisionLog> list = decisionLogMapper.selectList(
                new LambdaQueryWrapper<LlmDecisionLog>()
                        .orderByDesc(LlmDecisionLog::getCreateTime)
                        .last("LIMIT 50")
        );
        long count = decisionLogMapper.selectCount(new LambdaQueryWrapper<>());

        return Result.success(LlmDecisionLogListResponseDto.builder()
                .list(list)
                .total(count)
                .build());
    }

    @Operation(summary = "多条件分页查询大模型决策思考历史日志")
    @PostMapping("/history/page")
    public Result<LlmDecisionLogPageResponseDto> queryDecisionHistoryPage(@Valid @RequestBody LlmDecisionLogPageParamDto param) {
        int pageNo = param.getPageNo() != null && param.getPageNo() > 0 ? param.getPageNo() : 1;
        int pageSize = param.getPageSize() != null && param.getPageSize() > 0 ? param.getPageSize() : 20;

        Page<LlmDecisionLog> page = new Page<>(pageNo, pageSize);
        LambdaQueryWrapper<LlmDecisionLog> wrapper = new LambdaQueryWrapper<>();

        if (param.getSymbol() != null && !param.getSymbol().trim().isEmpty()) {
            String symbol = param.getSymbol().trim().toUpperCase();
            if (symbol.contains("%")) {
                wrapper.like(LlmDecisionLog::getSymbol, symbol.replace("%", ""));
            } else {
                wrapper.eq(LlmDecisionLog::getSymbol, symbol);
            }
        }

        if (param.getDecision() != null && !param.getDecision().trim().isEmpty()) {
            wrapper.eq(LlmDecisionLog::getDecision, param.getDecision().trim().toUpperCase());
        }

        LocalDateTime start = parseDateTime(param.getStartTime(), false);
        if (start != null) {
            wrapper.ge(LlmDecisionLog::getCreateTime, start);
        }

        LocalDateTime end = parseDateTime(param.getEndTime(), true);
        if (end != null) {
            wrapper.le(LlmDecisionLog::getCreateTime, end);
        }

        wrapper.orderByDesc(LlmDecisionLog::getCreateTime);

        Page<LlmDecisionLog> resultPage = decisionLogMapper.selectPage(page, wrapper);

        LlmDecisionLogPageResponseDto dto = LlmDecisionLogPageResponseDto.builder()
                .list(resultPage.getRecords())
                .total(resultPage.getTotal())
                .pageNo(pageNo)
                .pageSize(pageSize)
                .build();

        return Result.success(dto);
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
}
