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
@Schema(description = "TOTP 2FA 密钥与扫码绑定信息响应")
public class TotpSetupResponseDto {

    @Schema(description = "Base32 明文密钥 (供手动输入备份)")
    private String secret;

    @Schema(description = "标准 otpauth://totp/... URI (供前端生成二维码)")
    private String otpauthUri;
}
