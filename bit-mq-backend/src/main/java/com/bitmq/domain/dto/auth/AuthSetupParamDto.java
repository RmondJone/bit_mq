package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "首次进入系统初始化管理员账号请求参数")
public class AuthSetupParamDto {

    @NotBlank(message = "用户名不能为空")
    @Pattern(regexp = "^[a-zA-Z0-9_.-]{3,32}$", message = "用户名需为3-32位字母、数字、下划线、点或短横线")
    @Schema(description = "管理员用户名", example = "admin")
    private String username;

    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 64, message = "密码长度需在8-64位之间")
    @Schema(description = "管理员登录密码", example = "StrongPass@2026")
    private String password;
}
