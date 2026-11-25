package com.bitmq.brain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型量化决策结构化输出 DTO")
public class LlmDecisionDto {

    @Schema(description = "操作决策: BUY_LONG, SELL_SHORT, HOLD, CLOSE")
    private String decision;

    @Schema(description = "决策目标币种")
    private String targetSymbol;

    @Schema(description = "决策置信度 (0-100)")
    private int confidence;

    @Schema(description = "建议杠杆倍数")
    private int suggestedLeverage;

    @Schema(description = "核心分析逻辑与依据")
    private String reasoning;

    @Schema(description = "量化风险提示")
    private String riskWarning;

    @Schema(description = "市场体制分类: TRENDING_UP, TRENDING_DOWN, CHOPPY, EXTREME_VOLATILE")
    private String marketRegime;

    @Schema(description = "主决策模型或引擎标识")
    private String primaryProvider;

    @Schema(description = "副决策模型或引擎标识 (双模型交叉验证)")
    private String secondaryProvider;

    @Schema(description = "是否已进行双模型交叉验证: 1-是, 0-否")
    private Integer isCrossValidated;

    @Schema(description = "交叉验证详情说明与各模型分歧/共识记录")
    private String crossValidationDetail;

    @Schema(description = "发送给大模型的系统提示词")
    private String systemPrompt;

    @Schema(description = "发送给大模型的用户行情提示词")
    private String userPrompt;

    @Schema(description = "大模型原始响应文本")
    private String rawResponse;
}
