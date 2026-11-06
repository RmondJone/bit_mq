package com.bitmq.domain.dto;

import com.bitmq.domain.entity.LlmDecisionLog;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型决策日志分页响应 DTO")
public class LlmDecisionLogListResponseDto {

    @Schema(description = "决策日志列表")
    private List<LlmDecisionLog> list;

    @Schema(description = "总条数")
    private long total;
}
