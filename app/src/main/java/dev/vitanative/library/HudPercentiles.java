package dev.vitanative.library;

import java.util.Locale;

/** Low-FPS values from the filled prefix of the sorted HUD window. */
final class HudPercentiles {
    private HudPercentiles() {}

    static double lowRate(float[] sorted, int count, int divisor) {
        if (divisor <= 0 || count < divisor || count > sorted.length) return Double.NaN;
        int used = count / divisor;
        double totalMs = 0;
        for (int i = count - used; i < count; i++) {
            float interval = sorted[i];
            if (!Float.isFinite(interval) || interval <= 0) return Double.NaN;
            totalMs += interval;
        }
        return 1000.0 * used / totalMs;
    }

    static String csvValue(double value) {
        return Double.isFinite(value) && value > 0 ? String.format(Locale.US, "%.2f", value) : "";
    }
}
