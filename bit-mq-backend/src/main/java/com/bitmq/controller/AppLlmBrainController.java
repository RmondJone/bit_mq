package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.brain.dto.LlmDecisionDto;
import com.bitmq.brain.service.QuantBrainService;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.ClosePositionParamDto;
import com.bitmq.domain.dto.LlmDecisionLogListResponseDto;
import com.bitmq.domain.entity.LlmDecisionLog;
import com.bitmq.mapper.LlmDecisionLogMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    @Operation(summary = "获取大模型决策思考历史日志")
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
}
