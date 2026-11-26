package com.bitmq.common.security;

import com.bitmq.domain.entity.SysUser;
import com.bitmq.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/**
 * 基于 Redis 的认证会话与安全状态存储组件
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthSessionStore {

    private static final String KEY_TOKEN_VERSION = "bitmq:auth:tv:";
    private static final String KEY_REFRESH_PREFIX = "bitmq:auth:refresh:";
    private static final String KEY_2FA_CHALLENGE = "bitmq:auth:2fa:challenge:";
    private static final String KEY_2FA_SETUP = "bitmq:auth:2fa:setup:";
    private static final String KEY_LOGIN_FAIL = "bitmq:auth:login-fail:";

    private final StringRedisTemplate redisTemplate;
    private final SysUserMapper sysUserMapper;

    public Integer getEffectiveTokenVersion(Long userId) {
        if (userId == null) {
            return null;
        }
        String key = KEY_TOKEN_VERSION + userId;
        String cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            try {
                return Integer.parseInt(cached);
            } catch (NumberFormatException ignored) {
            }
        }
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            return null;
        }
        int tv = user.getTokenVersion() != null ? user.getTokenVersion() : 1;
        cacheTokenVersion(userId, tv);
        return tv;
    }

    public void cacheTokenVersion(Long userId, int tokenVersion) {
        redisTemplate.opsForValue().set(KEY_TOKEN_VERSION + userId, String.valueOf(tokenVersion), Duration.ofDays(7));
    }

    public void saveRefreshToken(Long userId, String jti, int tokenVersion, long ttlSeconds) {
        String key = KEY_REFRESH_PREFIX + userId + ":" + jti;
        redisTemplate.opsForValue().set(key, String.valueOf(tokenVersion), Duration.ofSeconds(ttlSeconds));
    }

    public boolean consumeRefreshToken(Long userId, String jti, int expectedTokenVersion) {
        String key = KEY_REFRESH_PREFIX + userId + ":" + jti;
        String val = redisTemplate.opsForValue().getAndDelete(key);
        if (val == null) {
            return false;
        }
        try {
            return Integer.parseInt(val) == expectedTokenVersion;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public void deleteRefreshToken(Long userId, String jti) {
        if (userId != null && jti != null && !jti.isBlank()) {
            redisTemplate.delete(KEY_REFRESH_PREFIX + userId + ":" + jti);
        }
    }

    public void revokeAllRefreshTokens(Long userId) {
        String pattern = KEY_REFRESH_PREFIX + userId + ":*";
        Set<String> keysToDelete = new HashSet<>();
        try (Cursor<String> cursor = redisTemplate.scan(ScanOptions.scanOptions().match(pattern).count(100).build())) {
            while (cursor.hasNext()) {
                keysToDelete.add(cursor.next());
            }
        } catch (Exception e) {
            log.warn("扫描吊销用户 Refresh Token 异常: {}", e.getMessage());
        }
        if (!keysToDelete.isEmpty()) {
            redisTemplate.delete(keysToDelete);
        }
    }

    public void save2FaChallenge(String challengeId, Long userId) {
        String key = KEY_2FA_CHALLENGE + challengeId;
        redisTemplate.opsForValue().set(key, userId + ":0", Duration.ofMinutes(5));
    }

    public Long get2FaChallengeUserId(String challengeId) {
        String val = redisTemplate.opsForValue().get(KEY_2FA_CHALLENGE + challengeId);
        if (val == null) {
            return null;
        }
        String[] parts = val.split(":");
        try {
            return Long.parseLong(parts[0]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void record2FaChallengeFailure(String challengeId, Long userId, int maxAttempts) {
        String key = KEY_2FA_CHALLENGE + challengeId;
        String val = redisTemplate.opsForValue().get(key);
        if (val == null) {
            return;
        }
        int failCount = 1;
        String[] parts = val.split(":");
        if (parts.length == 2) {
            try {
                failCount = Integer.parseInt(parts[1]) + 1;
            } catch (NumberFormatException ignored) {
            }
        }
        if (failCount >= maxAttempts) {
            redisTemplate.delete(key);
        } else {
            Long ttl = redisTemplate.getExpire(key);
            Duration remaining = (ttl != null && ttl > 0) ? Duration.ofSeconds(ttl) : Duration.ofMinutes(5);
            redisTemplate.opsForValue().set(key, userId + ":" + failCount, remaining);
        }
    }

    public void delete2FaChallenge(String challengeId) {
        redisTemplate.delete(KEY_2FA_CHALLENGE + challengeId);
    }

    public void savePendingTotpSetup(Long userId, String encryptedSecret) {
        redisTemplate.opsForValue().set(KEY_2FA_SETUP + userId, encryptedSecret, Duration.ofMinutes(10));
    }

    public String getPendingTotpSetup(Long userId) {
        return redisTemplate.opsForValue().get(KEY_2FA_SETUP + userId);
    }

    public void deletePendingTotpSetup(Long userId) {
        redisTemplate.delete(KEY_2FA_SETUP + userId);
    }

    public boolean isLoginLocked(String clientIp, int maxAttempts) {
        String val = redisTemplate.opsForValue().get(KEY_LOGIN_FAIL + clientIp);
        if (val == null) {
            return false;
        }
        try {
            return Integer.parseInt(val) >= maxAttempts;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public void recordLoginFailure(String clientIp) {
        String key = KEY_LOGIN_FAIL + clientIp;
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, Duration.ofMinutes(15));
        }
    }

    public void clearLoginFailures(String clientIp) {
        redisTemplate.delete(KEY_LOGIN_FAIL + clientIp);
    }
}
