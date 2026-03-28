package ru.vgsurvival.util;

import java.time.Duration;

/** Helpers for converting between Java time types and Bukkit scheduler ticks. */
public final class TimeUtil {

    private static final long TICKS_PER_SECOND = 20L;

    private TimeUtil() {}

    /** Convert a {@link Duration} to server ticks (minimum 1). */
    public static long toTicks(Duration d) {
        return Math.max(1L, d.getSeconds() * TICKS_PER_SECOND);
    }

    /** Format a duration as a human-readable Russian string, e.g. "2 мин 30 сек". */
    public static String format(Duration d) {
        long totalSeconds = d.getSeconds();
        long hours   = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        StringBuilder sb = new StringBuilder();
        if (hours   > 0) sb.append(hours).append(" ч ");
        if (minutes > 0) sb.append(minutes).append(" мин ");
        if (seconds > 0 || sb.isEmpty()) sb.append(seconds).append(" сек");
        return sb.toString().trim();
    }

    /** Format remaining seconds as "MM:SS". */
    public static String formatCountdown(long totalSeconds) {
        long m = totalSeconds / 60;
        long s = totalSeconds % 60;
        return String.format("%02d:%02d", m, s);
    }
}
