package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "系统动态配置单项入参 DTO")
public class SaveSystemConfigParamDto {

    @NotBlank(message = "配置键名不能为空")
    @Schema(description = "配置键名，如 DEEPSEEK_API_KEY", example = "DEEPSEEK_API_KEY")
    private String configKey;

    @Schema(description = "配置分组", example = "LLM")
    private String configGroup = "LLM";

    @Schema(description = "配置项值")
    private String configValue;

    @Schema(description = "是否加密存储: 1-是, 0-否", example = "1")
    private Integer isEncrypted = 1;

    @Schema(description = "配置说明")
    private String description;
}
