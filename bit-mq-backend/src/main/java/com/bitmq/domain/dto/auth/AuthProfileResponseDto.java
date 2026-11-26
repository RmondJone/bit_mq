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
@Schema(description = "当前管理员账户安全信息响应")
public class AuthProfileResponseDto {

    @Schema(description = "管理员用户名", example = "admin")
    private String username;

    @Schema(description = "是否已开启 2FA 双重认证", example = "true")
    private Boolean totpEnabled;

    @Schema(description = "最后登录时间", example = "2026-11-26 17:30:00")
    private String lastLoginTime;

    @Schema(description = "账号创建时间", example = "2026-11-26 12:00:00")
    private String createTime;
}
