package com.bitmq.exchange.gateway;

import com.bitmq.domain.entity.ExchangeAccount;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 实盘交易所账户余额短时缓存与降级兜底器
 * 避免前端高频遥测 (500ms) 重复请求交易所余额接口触发限流，并在瞬时失败时保留最近有效值
 */
final class LiveBalanceCache {

    private static final long CACHE_TTL_MS = 2000L;

    record BalancePair(BigDecimal totalEquity, BigDecimal availableBalance) {
    }

    private record CacheEntry(
            String credentialFingerprint,
            BalancePair balance,
            long fetchedAtMs
    ) {
    }

    private volatile CacheEntry cachedEntry;

    BalancePair getOrFetch(ExchangeAccount acc, Supplier<BalancePair> fetcher) {
        if (acc == null || isBlank(acc.getApiKey())) {
            return new BalancePair(BigDecimal.ZERO, BigDecimal.ZERO);
        }

        String fingerprint = buildFingerprint(acc);
        long now = System.currentTimeMillis();
        CacheEntry current = cachedEntry;
        if (current != null
                && Objects.equals(current.credentialFingerprint(), fingerprint)
                && (now - current.fetchedAtMs()) < CACHE_TTL_MS) {
            return current.balance();
        }

        synchronized (this) {
            now = System.currentTimeMillis();
            current = cachedEntry;
            if (current != null
                    && Objects.equals(current.credentialFingerprint(), fingerprint)
                    && (now - current.fetchedAtMs()) < CACHE_TTL_MS) {
                return current.balance();
            }

            BalancePair fresh = fetcher.get();
            if (fresh != null) {
                cachedEntry = new CacheEntry(fingerprint, fresh, System.currentTimeMillis());
                return fresh;
            }

            // 交易所瞬时超时或限流时，优先回退同一凭证的最近有效缓存，其次回退数据库缓存余额
            if (current != null && Objects.equals(current.credentialFingerprint(), fingerprint)) {
                return current.balance();
            }
            BigDecimal dbTotal = acc.getBalanceUsdt() != null ? acc.getBalanceUsdt() : BigDecimal.ZERO;
            BigDecimal dbAvail = acc.getAvailableBalanceUsdt() != null ? acc.getAvailableBalanceUsdt() : BigDecimal.ZERO;
            return new BalancePair(dbTotal, dbAvail);
        }
    }

    private String buildFingerprint(ExchangeAccount acc) {
        return String.join("|",
                safeStr(acc.getApiKey()),
                safeStr(acc.getSecretKey()),
                safeStr(acc.getPassphrase()),
                String.valueOf(acc.getIsTestnet())
        );
    }

    private String safeStr(String val) {
        return val != null ? val : "";
    }

    private boolean isBlank(String val) {
        return val == null || val.trim().isEmpty();
    }
}
