package com.bitmq.domain.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "Token 续签请求参数")
public class AuthRefreshParamDto {

    @NotBlank(message = "Refresh Token 不能为空")
    @Schema(description = "刷新令牌")
    private String refreshToken;
}
