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
@Schema(description = "登录响应结果 (未开启2FA直接下发令牌，开启2FA则返回临时挑战令牌)")
public class AuthLoginResponseDto {

    @Schema(description = "是否需要二次 2FA 验证", example = "false")
    private Boolean requires2fa;

    @Schema(description = "2FA 临时挑战令牌 (requires2fa=true 时有值)")
    private String tempToken;

    @Schema(description = "访问令牌 Access Token")
    private String accessToken;

    @Schema(description = "刷新令牌 Refresh Token")
    private String refreshToken;

    @Schema(description = "Access Token 有效期 (秒)", example = "7200")
    private Long expiresIn;

    @Schema(description = "Refresh Token 有效期 (秒)", example = "604800")
    private Long refreshExpiresIn;

    @Schema(description = "当前用户名", example = "admin")
    private String username;

    @Schema(description = "是否已开启 2FA 双重认证", example = "false")
    private Boolean totpEnabled;
}
