package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
@Schema(description = "登录二次 2FA 校验请求参数")
public class Auth2FaVerifyParamDto {

    @NotBlank(message = "临时挑战令牌不能为空")
    @Schema(description = "账密通过后下发的临时 2FA 挑战令牌")
    private String tempToken;

    @NotBlank(message = "动态验证码不能为空")
    @Pattern(regexp = "^\\d{6}$", message = "请输入6位数字动态验证码")
    @Schema(description = "6位 TOTP 动态验证码", example = "123456")
    private String code;
}
