package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型可用性检测与额度查询结果响应实体")
public class LlmCheckResultResponseDto {

    @Schema(description = "大模型是否真实连通并可用", example = "true")
    private Boolean available;

    @Schema(description = "大模型厂商名称/ID", example = "GLM")
    private String provider;

    @Schema(description = "实际测试的模型名称", example = "glm-4-flash")
    private String modelName;

    @Schema(description = "实际测试的 API Base URL", example = "https://open.bigmodel.cn/api/paas/v4")
    private String baseUrl;

    @Schema(description = "API 请求往返耗时 (毫秒)", example = "350")
    private Long responseTimeMs;

    @Schema(description = "测试检测详细状态说明或错误原因", example = "大模型握手成功，连通正常！")
    private String message;

    @Schema(description = "当前大模型配置是否识别为 Code Plan 专属套餐", example = "true")
    private Boolean isCodePlan;

    @Schema(description = "若为 Code Plan 套餐，对应的 5 小时与周额度消耗明细数据")
    private CodePlanQuotaInfoDto codePlanInfo;
}
