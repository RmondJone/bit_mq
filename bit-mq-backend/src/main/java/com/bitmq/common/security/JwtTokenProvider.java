package com.bitmq.common.security;

import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.ResultCode;
import com.bitmq.domain.entity.SysUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Slf4j
@Component
public class JwtTokenProvider {

    public static final String TOKEN_TYPE_ACCESS = "ACCESS";
    public static final String TOKEN_TYPE_REFRESH = "REFRESH";
    private static final String CLAIM_UID = "uid";
    private static final String CLAIM_TOKEN_VERSION = "tv";
    private static final String CLAIM_TOKEN_TYPE = "tokenType";

    @Value("${bitmq.security.auth.jwt-secret:}")
    private String configuredJwtSecret;

    @Value("${bitmq.security.aes-master-key:U2FS1a-fPNtskj24gtbcUy5RfxGyEDA4cTLpBThkZFg}")
    private String aesMasterKey;

    @Value("${bitmq.security.auth.access-token-ttl-seconds:7200}")
    private long accessTokenTtlSeconds;

    @Value("${bitmq.security.auth.refresh-token-ttl-seconds:604800}")
    private long refreshTokenTtlSeconds;

    private SecretKey signingKey;

    @PostConstruct
    public void init() {
        try {
            String rawSecret = (configuredJwtSecret != null && !configuredJwtSecret.isBlank())
                    ? configuredJwtSecret.trim()
                    : ("BitQuantJwtKey:" + aesMasterKey);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(rawSecret.getBytes(StandardCharsets.UTF_8));
            this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        } catch (Exception e) {
            throw new IllegalStateException("初始化 JWT 签名密钥失败", e);
        }
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlSeconds;
    }

    public long getRefreshTokenTtlSeconds() {
        return refreshTokenTtlSeconds;
    }

    public String generateAccessToken(SysUser user) {
        return buildToken(user, TOKEN_TYPE_ACCESS, UUID.randomUUID().toString(), accessTokenTtlSeconds);
    }

    public String generateRefreshToken(SysUser user, String jti) {
        return buildToken(user, TOKEN_TYPE_REFRESH, jti, refreshTokenTtlSeconds);
    }

    private String buildToken(SysUser user, String tokenType, String jti, long ttlSeconds) {
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(ttlSeconds);
        return Jwts.builder()
                .id(jti)
                .subject(user.getUsername())
                .claim(CLAIM_UID, user.getId())
                .claim(CLAIM_TOKEN_VERSION, user.getTokenVersion() != null ? user.getTokenVersion() : 1)
                .claim(CLAIM_TOKEN_TYPE, tokenType)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey)
                .compact();
    }

    public JwtClaims parseAndValidate(String token, String expectedTokenType) {
        if (token == null || token.isBlank()) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "缺少认证令牌");
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String tokenType = claims.get(CLAIM_TOKEN_TYPE, String.class);
            if (!expectedTokenType.equals(tokenType)) {
                throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "令牌类型无效");
            }

            Number uidNum = claims.get(CLAIM_UID, Number.class);
            Number tvNum = claims.get(CLAIM_TOKEN_VERSION, Number.class);
            if (uidNum == null || tvNum == null || claims.getSubject() == null) {
                throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "令牌载荷缺失");
            }

            return JwtClaims.builder()
                    .userId(uidNum.longValue())
                    .username(claims.getSubject())
                    .tokenVersion(tvNum.intValue())
                    .tokenType(tokenType)
                    .jti(claims.getId())
                    .expiresAtMillis(claims.getExpiration().getTime())
                    .build();
        } catch (ExpiredJwtException e) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "登录状态已过期，请重新登录");
        } catch (BusinessException e) {
            throw e;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("JWT 解析校验失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "认证令牌无效");
        }
    }

    @Getter
    @Builder
    public static class JwtClaims {
        private final Long userId;
        private final String username;
        private final Integer tokenVersion;
        private final String tokenType;
        private final String jti;
        private final long expiresAtMillis;
    }
}
