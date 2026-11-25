package com.bitmq.market.model;

import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 支持的多周期 K 线枚举与解析工具
 */
@Getter
public enum KlineTimeframe {

    M1("1m", "1m", "candle1m", 60_000L, 15, 15_000L, 1, "微观入场时机"),
    M5("5m", "5m", "candle5m", 300_000L, 15, 20_000L, 2, "短线动能与防追高"),
    M15("15m", "15m", "candle15m", 900_000L, 20, 30_000L, 3, "中短期波段结构"),
    H1("1h", "1H", "candle1H", 3_600_000L, 20, 45_000L, 4, "主波段结构与强弱"),
    H4("4h", "4H", "candle4H", 14_400_000L, 12, 60_000L, 5, "中期趋势方向与支撑阻力"),
    D1("1d", "1D", "candle1D", 86_400_000L, 10, 60_000L, 6, "大级别宏观方向");

    public static final String DEFAULT_TIMEFRAMES_STR = "15m,1h,4h";
    public static final int MAX_SELECTED_TIMEFRAMES = 4;

    private final String code;
    private final String okxBar;
    private final String okxWsChannel;
    private final long durationMs;
    private final int promptBarCount;
    private final long scanThrottleMs;
    private final int sortOrder;
    private final String roleDescription;

    KlineTimeframe(String code, String okxBar, String okxWsChannel, long durationMs,
                   int promptBarCount, long scanThrottleMs, int sortOrder, String roleDescription) {
        this.code = code;
        this.okxBar = okxBar;
        this.okxWsChannel = okxWsChannel;
        this.durationMs = durationMs;
        this.promptBarCount = promptBarCount;
        this.scanThrottleMs = scanThrottleMs;
        this.sortOrder = sortOrder;
        this.roleDescription = roleDescription;
    }

    public static KlineTimeframe fromCode(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (KlineTimeframe tf : values()) {
            if (tf.code.equals(normalized)) {
                return tf;
            }
        }
        return null;
    }

    public static List<KlineTimeframe> defaultList() {
        return List.of(M15, H1, H4);
    }

    /**
     * 解析并按周期从小到大规范化排序；无效或为空时回退默认组合 15m,1h,4h
     */
    public static List<KlineTimeframe> parseListOrDefault(String rawCsv) {
        if (rawCsv == null || rawCsv.trim().isEmpty()) {
            return defaultList();
        }
        Set<KlineTimeframe> unique = new LinkedHashSet<>();
        for (String part : rawCsv.split(",")) {
            KlineTimeframe tf = fromCode(part);
            if (tf != null) {
                unique.add(tf);
            }
        }
        if (unique.isEmpty()) {
            return defaultList();
        }
        List<KlineTimeframe> list = new ArrayList<>(unique);
        list.sort(Comparator.comparingInt(KlineTimeframe::getSortOrder));
        if (list.size() > MAX_SELECTED_TIMEFRAMES) {
            return list.subList(0, MAX_SELECTED_TIMEFRAMES);
        }
        return Collections.unmodifiableList(list);
    }

    /**
     * 严格校验用户输入，返回规范化后的逗号分隔字符串；不合法则抛出 IllegalArgumentException
     */
    public static String validateAndNormalize(String rawCsv) {
        if (rawCsv == null || rawCsv.trim().isEmpty()) {
            throw new IllegalArgumentException("请至少选择一个 K 线周期 (可选: 1m, 5m, 15m, 1h, 4h, 1d)");
        }
        Set<KlineTimeframe> unique = new LinkedHashSet<>();
        for (String part : rawCsv.split(",")) {
            String trimmed = part != null ? part.trim() : "";
            if (trimmed.isEmpty()) {
                continue;
            }
            KlineTimeframe tf = fromCode(trimmed);
            if (tf == null) {
                throw new IllegalArgumentException("不支持的 K 线周期: " + trimmed + " (仅支持 1m, 5m, 15m, 1h, 4h, 1d)");
            }
            unique.add(tf);
        }
        if (unique.isEmpty()) {
            throw new IllegalArgumentException("请至少选择一个有效的 K 线周期");
        }
        if (unique.size() > MAX_SELECTED_TIMEFRAMES) {
            throw new IllegalArgumentException("最多同时选择 " + MAX_SELECTED_TIMEFRAMES + " 个 K 线周期，建议选择 2~3 个跨度组合");
        }
        return unique.stream()
                .sorted(Comparator.comparingInt(KlineTimeframe::getSortOrder))
                .map(KlineTimeframe::getCode)
                .collect(Collectors.joining(","));
    }

    /**
     * 根据最小启用周期计算大模型研判节流间隔（避免高频周期缺漏与低频周期无效刷屏）
     */
    public static long resolveMinThrottleMs(List<KlineTimeframe> timeframes) {
        if (timeframes == null || timeframes.isEmpty()) {
            return M15.getScanThrottleMs();
        }
        return timeframes.stream()
                .min(Comparator.comparingInt(KlineTimeframe::getSortOrder))
                .map(KlineTimeframe::getScanThrottleMs)
                .orElse(M15.getScanThrottleMs());
    }
}
