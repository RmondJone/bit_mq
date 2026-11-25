package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "持仓开仓 LLM 提示词与返回内容追溯响应 DTO")
public class PositionLlmTraceResponseDto {

    @Schema(description = "持仓ID")
    private Long positionId;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String side;

    @Schema(description = "决策大模型标识")
    private String llmProvider;

    @Schema(description = "开单决策置信度 (0-100)")
    private Integer confidence;

    @Schema(description = "决策时市场体制分类")
    private String marketRegime;

    @Schema(description = "开仓时间")
    private LocalDateTime openTime;

    @Schema(description = "开仓时发送给LLM的完整提示词")
    private String llmPrompt;

    @Schema(description = "开仓时LLM分析的原始返回内容")
    private String llmRawResponse;

    @Schema(description = "开仓决策原因与LLM分析依据")
    private String openReason;

    @Schema(description = "决策时大模型风险提示")
    private String riskWarning;
}
