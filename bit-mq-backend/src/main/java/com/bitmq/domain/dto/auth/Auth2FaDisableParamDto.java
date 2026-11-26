package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
@Schema(description = "关闭 2FA 双重认证请求参数")
public class Auth2FaDisableParamDto {

    @NotBlank(message = "当前密码不能为空")
    @Schema(description = "当前登录密码")
    private String currentPassword;

    @NotBlank(message = "动态验证码不能为空")
    @Pattern(regexp = "^\\d{6}$", message = "请输入6位数字动态验证码")
    @Schema(description = "验证器生成的6位数字动态码", example = "123456")
    private String code;
}
