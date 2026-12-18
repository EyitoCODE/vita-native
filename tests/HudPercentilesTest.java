package dev.vitanative.library;

public final class HudPercentilesTest {
    public static void main(String[] args) {
        float[] times = new float[1000];
        java.util.Arrays.fill(times, 20f);
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 99, 100)).isEmpty());
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 100, 100)).equals("50.00"));
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 999, 1000)).isEmpty());
        times[999] = 50f;
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 1000, 1000)).equals("20.00"));
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 1000, 100)).equals("43.48"));
        times[999] = Float.NaN;
        check(HudPercentiles.csvValue(HudPercentiles.lowRate(times, 1000, 100)).isEmpty());
        check(Double.isNaN(HudPercentiles.lowRate(times, 1001, 100)));
        System.out.println("HUD low-FPS availability and CSV formatting tests passed.");
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Unexpected HUD low-FPS result");
    }
}
