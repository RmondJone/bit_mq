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
@Schema(description = "双令牌签发与续签响应结果")
public class AuthTokenResponseDto {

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
