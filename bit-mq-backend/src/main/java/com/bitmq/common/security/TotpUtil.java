package com.bitmq.common.security;

import cn.hutool.core.codec.Base32;
import lombok.extern.slf4j.Slf4j;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;

/**
 * RFC 6238 标准 TOTP 动态口令工具类 (HmacSHA1, 6位数字, 30秒步长)
 */
@Slf4j
public final class TotpUtil {

    private static final int SECRET_BYTE_LENGTH = 20;
    private static final int TIME_STEP_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int WINDOW_STEPS = 1;
    private static final String HMAC_ALGORITHM = "HmacSHA1";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private TotpUtil() {
    }

    public static String generateSecret() {
        byte[] buffer = new byte[SECRET_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(buffer);
        return Base32.encode(buffer).replace("=", "").toUpperCase(Locale.ROOT);
    }

    public static String buildOtpAuthUri(String issuer, String username, String secret) {
        String safeIssuer = urlEncode(issuer);
        String safeLabel = urlEncode(issuer + ":" + username);
        return String.format(
                "otpauth://totp/%s?secret=%s&issuer=%s&algorithm=SHA1&digits=%d&period=%d",
                safeLabel,
                secret,
                safeIssuer,
                CODE_DIGITS,
                TIME_STEP_SECONDS
        );
    }

    public static boolean verifyCode(String base32Secret, String code) {
        if (base32Secret == null || base32Secret.isBlank() || code == null) {
            return false;
        }
        String normalizedCode = code.trim();
        if (!normalizedCode.matches("^\\d{6}$")) {
            return false;
        }
        try {
            byte[] keyBytes = Base32.decode(base32Secret.trim().replace(" ", "").toUpperCase(Locale.ROOT));
            long currentStep = Instant.now().getEpochSecond() / TIME_STEP_SECONDS;
            byte[] inputBytes = normalizedCode.getBytes(StandardCharsets.UTF_8);

            for (int offset = -WINDOW_STEPS; offset <= WINDOW_STEPS; offset++) {
                String candidate = generateCodeForStep(keyBytes, currentStep + offset);
                if (MessageDigest.isEqual(candidate.getBytes(StandardCharsets.UTF_8), inputBytes)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            log.warn("TOTP 校验异常: {}", e.getMessage());
            return false;
        }
    }

    private static String generateCodeForStep(byte[] keyBytes, long step) throws Exception {
        byte[] data = ByteBuffer.allocate(8).putLong(step).array();
        Mac mac = Mac.getInstance(HMAC_ALGORITHM);
        mac.init(new SecretKeySpec(keyBytes, HMAC_ALGORITHM));
        byte[] hash = mac.doFinal(data);

        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);
        int otp = binary % 1_000_000;
        return String.format("%06d", otp);
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
