package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "系统认证初始化与当前登录状态响应")
public class AuthStatusResponseDto {

    @Schema(description = "系统是否已完成管理员初始化", example = "true")
    private Boolean initialized;

    @Schema(description = "当前请求是否已通过登录鉴权", example = "true")
    private Boolean authenticated;

    @Schema(description = "当前已登录管理员用户名（未登录时为空）", example = "admin")
    private String username;

    @Schema(description = "是否已开启 2FA 双重认证（未登录时为空）", example = "false")
    private Boolean totpEnabled;
}
