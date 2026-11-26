package com.bitmq.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.ResultCode;
import com.bitmq.common.security.AuthPrincipal;
import com.bitmq.common.security.AuthSessionStore;
import com.bitmq.common.security.JwtTokenProvider;
import com.bitmq.common.security.TotpUtil;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.dto.auth.*;
import com.bitmq.domain.entity.SysUser;
import com.bitmq.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int MAX_LOGIN_FAIL_ATTEMPTS = 5;
    private static final int MAX_2FA_CHALLENGE_ATTEMPTS = 5;
    private static final DateTimeFormatter DT_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final AesCryptoUtil aesCryptoUtil;
    private final AuthSessionStore authSessionStore;

    @Value("${bitmq.security.auth.totp-issuer:BitQuant}")
    private String totpIssuer;

    public AuthStatusResponseDto getAuthStatus(AuthPrincipal principal) {
        long userCount = sysUserMapper.selectCount(new LambdaQueryWrapper<>());
        boolean initialized = userCount > 0;
        if (!initialized || principal == null) {
            return AuthStatusResponseDto.builder()
                    .initialized(initialized)
                    .authenticated(false)
                    .build();
        }
        SysUser user = sysUserMapper.selectById(principal.getUserId());
        if (user == null) {
            return AuthStatusResponseDto.builder()
                    .initialized(true)
                    .authenticated(false)
                    .build();
        }
        return AuthStatusResponseDto.builder()
                .initialized(true)
                .authenticated(true)
                .username(user.getUsername())
                .totpEnabled(isTotpEnabled(user))
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public AuthTokenResponseDto setupInitialUser(AuthSetupParamDto param) {
        long count = sysUserMapper.selectCount(new LambdaQueryWrapper<>());
        if (count > 0) {
            throw new BusinessException(ResultCode.AUTH_ALREADY_INITIALIZED);
        }

        SysUser user = new SysUser();
        user.setUsername(param.getUsername().trim());
        user.setPasswordHash(passwordEncoder.encode(param.getPassword()));
        user.setTotpEnabled(0);
        user.setTokenVersion(1);
        user.setLastLoginTime(LocalDateTime.now());

        try {
            sysUserMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.AUTH_ALREADY_INITIALIZED);
        }

        authSessionStore.cacheTokenVersion(user.getId(), 1);
        log.info("完成系统首次管理员初始化: username={}", user.getUsername());
        return issueTokenPair(user);
    }

    public AuthLoginResponseDto login(AuthLoginParamDto param, String clientIp) {
        if (authSessionStore.isLoginLocked(clientIp, MAX_LOGIN_FAIL_ATTEMPTS)) {
            throw new BusinessException(ResultCode.AUTH_TOO_MANY_ATTEMPTS.getCode(),
                    "密码连续错误次数过多，请 15 分钟后再试");
        }

        String username = param.getUsername().trim();
        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username).last("LIMIT 1")
        );
        if (user == null || !passwordEncoder.matches(param.getPassword(), user.getPasswordHash())) {
            authSessionStore.recordLoginFailure(clientIp);
            throw new BusinessException(ResultCode.AUTH_INVALID_CREDENTIALS);
        }

        authSessionStore.clearLoginFailures(clientIp);

        if (isTotpEnabled(user)) {
            String challengeId = UUID.randomUUID().toString().replace("-", "");
            authSessionStore.save2FaChallenge(challengeId, user.getId());
            return AuthLoginResponseDto.builder()
                    .requires2fa(true)
                    .tempToken(challengeId)
                    .username(user.getUsername())
                    .totpEnabled(true)
                    .build();
        }

        recordLastLogin(user);
        AuthTokenResponseDto tokens = issueTokenPair(user);
        return AuthLoginResponseDto.builder()
                .requires2fa(false)
                .accessToken(tokens.getAccessToken())
                .refreshToken(tokens.getRefreshToken())
                .expiresIn(tokens.getExpiresIn())
                .refreshExpiresIn(tokens.getRefreshExpiresIn())
                .username(tokens.getUsername())
                .totpEnabled(false)
                .build();
    }

    public AuthTokenResponseDto verifyLogin2Fa(Auth2FaVerifyParamDto param) {
        String challengeId = param.getTempToken().trim();
        Long userId = authSessionStore.get2FaChallengeUserId(challengeId);
        if (userId == null) {
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "二次验证会话已过期，请重新输入账号密码");
        }

        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || !isTotpEnabled(user) || user.getTotpSecret() == null) {
            authSessionStore.delete2FaChallenge(challengeId);
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID);
        }

        String plainSecret = aesCryptoUtil.decrypt(user.getTotpSecret());
        if (!TotpUtil.verifyCode(plainSecret, param.getCode())) {
            authSessionStore.record2FaChallengeFailure(challengeId, userId, MAX_2FA_CHALLENGE_ATTEMPTS);
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "2FA 动态验证码错误，请重试");
        }

        authSessionStore.delete2FaChallenge(challengeId);
        recordLastLogin(user);
        return issueTokenPair(user);
    }

    public AuthTokenResponseDto refreshTokens(AuthRefreshParamDto param) {
        JwtTokenProvider.JwtClaims claims = jwtTokenProvider.parseAndValidate(
                param.getRefreshToken().trim(),
                JwtTokenProvider.TOKEN_TYPE_REFRESH
        );

        boolean validAndConsumed = authSessionStore.consumeRefreshToken(
                claims.getUserId(),
                claims.getJti(),
                claims.getTokenVersion()
        );
        if (!validAndConsumed) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "刷新令牌已失效或已被吊销，请重新登录");
        }

        SysUser user = sysUserMapper.selectById(claims.getUserId());
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "账户不存在，请重新登录");
        }
        int currentVersion = user.getTokenVersion() != null ? user.getTokenVersion() : 1;
        if (!Objects.equals(currentVersion, claims.getTokenVersion())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "登录凭证已更新，请重新登录");
        }

        authSessionStore.cacheTokenVersion(user.getId(), currentVersion);
        return issueTokenPair(user);
    }

    public void logout(Long userId, AuthLogoutParamDto param) {
        if (userId == null) {
            return;
        }
        if (param != null && Boolean.TRUE.equals(param.getLogoutAll())) {
            SysUser user = sysUserMapper.selectById(userId);
            if (user != null) {
                int nextVersion = (user.getTokenVersion() != null ? user.getTokenVersion() : 1) + 1;
                user.setTokenVersion(nextVersion);
                sysUserMapper.updateById(user);
                authSessionStore.cacheTokenVersion(userId, nextVersion);
            }
            authSessionStore.revokeAllRefreshTokens(userId);
            return;
        }
        if (param != null && param.getRefreshToken() != null && !param.getRefreshToken().isBlank()) {
            try {
                JwtTokenProvider.JwtClaims claims = jwtTokenProvider.parseAndValidate(
                        param.getRefreshToken().trim(),
                        JwtTokenProvider.TOKEN_TYPE_REFRESH
                );
                if (Objects.equals(claims.getUserId(), userId)) {
                    authSessionStore.deleteRefreshToken(userId, claims.getJti());
                }
            } catch (Exception ignored) {
                // 即使传入的 refreshToken 已过期也静默忽略
            }
        }
    }

    public AuthProfileResponseDto getProfile(Long userId) {
        SysUser user = requireUser(userId);
        return AuthProfileResponseDto.builder()
                .username(user.getUsername())
                .totpEnabled(isTotpEnabled(user))
                .lastLoginTime(user.getLastLoginTime() != null ? user.getLastLoginTime().format(DT_FORMATTER) : null)
                .createTime(user.getCreateTime() != null ? user.getCreateTime().format(DT_FORMATTER) : null)
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public AuthTokenResponseDto updatePasswordAndUsername(Long userId, UpdatePasswordParamDto param) {
        SysUser user = requireUser(userId);
        if (!passwordEncoder.matches(param.getCurrentPassword(), user.getPasswordHash())) {
            throw new BusinessException(ResultCode.AUTH_INVALID_CREDENTIALS.getCode(), "当前登录密码验证失败");
        }

        if (isTotpEnabled(user)) {
            if (param.getTotpCode() == null || param.getTotpCode().isBlank()) {
                throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "已开启 2FA，请输入6位动态验证码");
            }
            String plainSecret = aesCryptoUtil.decrypt(user.getTotpSecret());
            if (!TotpUtil.verifyCode(plainSecret, param.getTotpCode())) {
                throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "2FA 动态验证码错误");
            }
        }

        if (param.getNewUsername() != null && !param.getNewUsername().isBlank()) {
            user.setUsername(param.getNewUsername().trim());
        }
        user.setPasswordHash(passwordEncoder.encode(param.getNewPassword()));
        int nextVersion = (user.getTokenVersion() != null ? user.getTokenVersion() : 1) + 1;
        user.setTokenVersion(nextVersion);
        sysUserMapper.updateById(user);

        authSessionStore.cacheTokenVersion(user.getId(), nextVersion);
        authSessionStore.revokeAllRefreshTokens(user.getId());
        log.info("管理员修改账号凭证并刷新会话版本: username={}, tokenVersion={}", user.getUsername(), nextVersion);
        return issueTokenPair(user);
    }

    public TotpSetupResponseDto initiateTotpSetup(Long userId, Auth2FaSetupParamDto param) {
        SysUser user = requireUser(userId);
        if (isTotpEnabled(user)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "当前已启用 2FA，请先关闭后再重新绑定");
        }
        if (!passwordEncoder.matches(param.getCurrentPassword(), user.getPasswordHash())) {
            throw new BusinessException(ResultCode.AUTH_INVALID_CREDENTIALS.getCode(), "当前登录密码错误");
        }

        String secret = TotpUtil.generateSecret();
        String encryptedSecret = aesCryptoUtil.encrypt(secret);
        authSessionStore.savePendingTotpSetup(user.getId(), encryptedSecret);
        String otpauthUri = TotpUtil.buildOtpAuthUri(totpIssuer, user.getUsername(), secret);

        return TotpSetupResponseDto.builder()
                .secret(secret)
                .otpauthUri(otpauthUri)
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirmAndEnableTotp(Long userId, Auth2FaCodeParamDto param) {
        SysUser user = requireUser(userId);
        if (isTotpEnabled(user)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "当前已启用 2FA 双重认证");
        }
        String encryptedSecret = authSessionStore.getPendingTotpSetup(user.getId());
        if (encryptedSecret == null || encryptedSecret.isBlank()) {
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "2FA 绑定会话已超时，请重新生成二维码");
        }

        String plainSecret = aesCryptoUtil.decrypt(encryptedSecret);
        if (!TotpUtil.verifyCode(plainSecret, param.getCode())) {
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "动态验证码校验失败，请确认设备时间准确后重试");
        }

        user.setTotpSecret(encryptedSecret);
        user.setTotpEnabled(1);
        sysUserMapper.updateById(user);
        authSessionStore.deletePendingTotpSetup(user.getId());
        log.info("管理员已成功启用 TOTP 2FA 双重认证: username={}", user.getUsername());
    }

    @Transactional(rollbackFor = Exception.class)
    public void disableTotp(Long userId, Auth2FaDisableParamDto param) {
        SysUser user = requireUser(userId);
        if (!isTotpEnabled(user)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "当前未启用 2FA 双重认证");
        }
        if (!passwordEncoder.matches(param.getCurrentPassword(), user.getPasswordHash())) {
            throw new BusinessException(ResultCode.AUTH_INVALID_CREDENTIALS.getCode(), "当前登录密码错误");
        }
        String plainSecret = aesCryptoUtil.decrypt(user.getTotpSecret());
        if (!TotpUtil.verifyCode(plainSecret, param.getCode())) {
            throw new BusinessException(ResultCode.AUTH_2FA_INVALID.getCode(), "2FA 动态验证码错误");
        }

        user.setTotpEnabled(0);
        user.setTotpSecret(null);
        sysUserMapper.updateById(user);
        log.info("管理员已关闭 TOTP 2FA 双重认证: username={}", user.getUsername());
    }

    private AuthTokenResponseDto issueTokenPair(SysUser user) {
        int tv = user.getTokenVersion() != null ? user.getTokenVersion() : 1;
        String accessToken = jwtTokenProvider.generateAccessToken(user);
        String refreshJti = UUID.randomUUID().toString().replace("-", "");
        String refreshToken = jwtTokenProvider.generateRefreshToken(user, refreshJti);

        authSessionStore.saveRefreshToken(
                user.getId(),
                refreshJti,
                tv,
                jwtTokenProvider.getRefreshTokenTtlSeconds()
        );

        return AuthTokenResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .expiresIn(jwtTokenProvider.getAccessTokenTtlSeconds())
                .refreshExpiresIn(jwtTokenProvider.getRefreshTokenTtlSeconds())
                .username(user.getUsername())
                .totpEnabled(isTotpEnabled(user))
                .build();
    }

    private void recordLastLogin(SysUser user) {
        user.setLastLoginTime(LocalDateTime.now());
        sysUserMapper.updateById(user);
    }

    private SysUser requireUser(Long userId) {
        if (userId == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "账户信息不存在");
        }
        return user;
    }

    private boolean isTotpEnabled(SysUser user) {
        return user.getTotpEnabled() != null && user.getTotpEnabled() == 1;
    }
}
