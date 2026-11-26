package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "修改用户名与密码请求参数")
public class UpdatePasswordParamDto {

    @NotBlank(message = "当前密码不能为空")
    @Schema(description = "当前登录密码")
    private String currentPassword;

    @Pattern(regexp = "^[a-zA-Z0-9_.-]{3,32}$", message = "新用户名需为3-32位字母、数字、下划线、点或短横线")
    @Schema(description = "新用户名 (可选，不填则保持原用户名)", example = "admin")
    private String newUsername;

    @NotBlank(message = "新密码不能为空")
    @Size(min = 8, max = 64, message = "新密码长度需在8-64位之间")
    @Schema(description = "新登录密码")
    private String newPassword;

    @Schema(description = "2FA 动态验证码 (已开启 2FA 时必填)", example = "123456")
    private String totpCode;
}
