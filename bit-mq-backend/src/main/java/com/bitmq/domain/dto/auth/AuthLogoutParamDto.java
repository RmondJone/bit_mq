package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "退出登录请求参数")
public class AuthLogoutParamDto {

    @Schema(description = "当前端持有的 Refresh Token")
    private String refreshToken;

    @Schema(description = "是否强制所有设备下线", example = "false")
    private Boolean logoutAll;
}
