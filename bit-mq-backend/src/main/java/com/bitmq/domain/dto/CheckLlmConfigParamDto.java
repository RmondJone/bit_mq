package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型连通性检测与套餐额度查询入参")
public class CheckLlmConfigParamDto {

    @NotBlank(message = "大模型厂商标识不能为空")
    @Schema(description = "大模型厂商ID，如 GLM, DEEPSEEK, OPENAI, CLAUDE, MINIMAX, KIMI, GEMINI", example = "GLM")
    private String provider;

    @Schema(description = "待测试的 API Key (若为空或含掩码***则读取后端数据库已配置的 Key)", example = "sk-...")
    private String apiKey;

    @Schema(description = "待测试的模型名称 (若为空则读取后端已配置的模型或厂商默认模型)", example = "glm-4-flash")
    private String modelName;

    @Schema(description = "待测试的 API Base URL (若为空则读取后端已配置地址或厂商默认地址)", example = "https://open.bigmodel.cn/api/paas/v4")
    private String baseUrl;
}
