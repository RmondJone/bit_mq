package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "发起 2FA 绑定准备请求参数")
public class Auth2FaSetupParamDto {

    @NotBlank(message = "请输入当前登录密码以确认身份")
    @Schema(description = "当前登录密码")
    private String currentPassword;
}
