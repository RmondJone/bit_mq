package com.bitmq.controller;

import com.bitmq.common.response.Result;
import com.bitmq.common.security.AuthPrincipal;
import com.bitmq.domain.dto.auth.*;
import com.bitmq.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "用户认证与 2FA 安全接口")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AppAuthController {

    private final AuthService authService;

    @Operation(summary = "查询系统管理员初始化状态与当前登录态")
    @GetMapping("/status")
    public Result<AuthStatusResponseDto> getStatus(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.success(authService.getAuthStatus(principal));
    }

    @Operation(summary = "首次进入强制设置管理员用户名与密码")
    @PostMapping("/setup")
    public Result<AuthTokenResponseDto> setup(@Valid @RequestBody AuthSetupParamDto param) {
        return Result.success(authService.setupInitialUser(param));
    }

    @Operation(summary = "管理员账号密码登录")
    @PostMapping("/login")
    public Result<AuthLoginResponseDto> login(
            HttpServletRequest request,
            @Valid @RequestBody AuthLoginParamDto param
    ) {
        String clientIp = resolveClientIp(request);
        return Result.success(authService.login(param, clientIp));
    }

    @Operation(summary = "登录二次 2FA 动态验证码校验")
    @PostMapping("/login/2fa")
    public Result<AuthTokenResponseDto> verifyLogin2Fa(@Valid @RequestBody Auth2FaVerifyParamDto param) {
        return Result.success(authService.verifyLogin2Fa(param));
    }

    @Operation(summary = "滑动刷新续签双令牌")
    @PostMapping("/refresh")
    public Result<AuthTokenResponseDto> refresh(@Valid @RequestBody AuthRefreshParamDto param) {
        return Result.success(authService.refreshTokens(param));
    }

    @Operation(summary = "退出登录并吊销当前或全部会话")
    @PostMapping("/logout")
    public Result<Void> logout(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestBody(required = false) AuthLogoutParamDto param
    ) {
        authService.logout(principal != null ? principal.getUserId() : null, param);
        return Result.success();
    }

    @Operation(summary = "获取当前管理员账户安全资料")
    @GetMapping("/profile")
    public Result<AuthProfileResponseDto> getProfile(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.success(authService.getProfile(principal != null ? principal.getUserId() : null));
    }

    @Operation(summary = "修改管理员用户名与登录密码")
    @PostMapping("/password/update")
    public Result<AuthTokenResponseDto> updatePassword(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody UpdatePasswordParamDto param
    ) {
        return Result.success(authService.updatePasswordAndUsername(
                principal != null ? principal.getUserId() : null,
                param
        ));
    }

    @Operation(summary = "发起 2FA 绑定并生成密钥与二维码 URI")
    @PostMapping("/2fa/setup")
    public Result<TotpSetupResponseDto> setup2Fa(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody Auth2FaSetupParamDto param
    ) {
        return Result.success(authService.initiateTotpSetup(
                principal != null ? principal.getUserId() : null,
                param
        ));
    }

    @Operation(summary = "校验 6 位动态码并正式开启 2FA")
    @PostMapping("/2fa/enable")
    public Result<Void> enable2Fa(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody Auth2FaCodeParamDto param
    ) {
        authService.confirmAndEnableTotp(principal != null ? principal.getUserId() : null, param);
        return Result.success();
    }

    @Operation(summary = "验证密码与动态码后关闭 2FA")
    @PostMapping("/2fa/disable")
    public Result<Void> disable2Fa(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody Auth2FaDisableParamDto param
    ) {
        authService.disableTotp(principal != null ? principal.getUserId() : null, param);
        return Result.success();
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
