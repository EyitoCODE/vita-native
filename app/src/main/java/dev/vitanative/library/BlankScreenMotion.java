package dev.vitanative.library;

/** Bounded visual motion only. No settings, power, service or runtime state. */
final class BlankScreenMotion {
    static final int FRAME_MS = 33;
    static final float WINDOW_BRIGHTNESS = 0.06f;
    private BlankScreenMotion() {}
    static float position(float start, float end, float extent, double elapsedSeconds,
                          float pixelsPerSecond, double phase, boolean moving) {
        if (!Float.isFinite(start) || !Float.isFinite(end) || !Float.isFinite(extent)
                || end <= start) return Float.isFinite(start) ? start : 0;
        double span = Math.max(0, (double)end-start-Math.max(0,extent));
        if (span == 0) return start;
        if (!moving || !Double.isFinite(elapsedSeconds) || elapsedSeconds < 0
                || !Float.isFinite(pixelsPerSecond) || pixelsPerSecond <= 0 || !Double.isFinite(phase))
            return (float)(start+span/2);
        double period = 2*span, distance = (phase*span + elapsedSeconds*pixelsPerSecond) % period;
        if (!Double.isFinite(distance)) return (float)(start+span/2);
        if (distance < 0) distance += period;
        return (float)(start+Math.min(distance,period-distance));
    }
}
