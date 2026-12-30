package dev.vitanative.library;

/** The saved graphics values 1..3 predate the compact FPS-only mode. */
final class HudPresentation {
    enum Mode {
        OFF(1), FPS_ONLY(4), BASIC(2), FULL(3);

        final int setting;
        Mode(int setting) { this.setting = setting; }
    }

    static Mode fromSetting(int setting) {
        return switch (setting) {
            case 2 -> Mode.BASIC;
            case 3 -> Mode.FULL;
            case 4 -> Mode.FPS_ONLY;
            default -> Mode.OFF;
        };
    }

    static Mode next(Mode mode, boolean includeOff) {
        return switch (mode) {
            case OFF -> Mode.FPS_ONLY;
            case FPS_ONLY -> Mode.BASIC;
            case BASIC -> Mode.FULL;
            case FULL -> includeOff ? Mode.OFF : Mode.FPS_ONLY;
        };
    }

    static String fps(double gameRate, double generatedRate, double postedRate) {
        if (!Double.isFinite(gameRate) || gameRate < 0) return "-";
        String game = Long.toString(Math.round(gameRate));
        // A configured engine may be warming up, bypassed, or producing no output.
        return generatedRate > 0 && Double.isFinite(generatedRate)
                && postedRate > 0 && Double.isFinite(postedRate)
                ? game + " \u2192 " + Math.round(postedRate) : game;
    }

    static String rateText(double rate) {
        return Double.isFinite(rate) && rate >= 0 ? Long.toString(Math.round(rate)) : "-";
    }

    static double counterRate(long previous, long current, long elapsedMs) {
        return previous >= 0 && current >= previous && elapsedMs > 0
                ? (current - previous) * 1000.0 / elapsedMs : Double.NaN;
    }

    /** Match the painted rounded card (1 unit inset, radius 28). */
    static boolean insideCard(float x, float y, float width, float height, float scale) {
        if (!(scale > 0) || !Float.isFinite(scale) || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(width) || !Float.isFinite(height)) return false;
        x /= scale; y /= scale;
        if (width <= 2 || height <= 2 || x < 1 || y < 1 || x >= width-1 || y >= height-1) return false;
        float radius = Math.min(28f, Math.min((width-2)/2, (height-2)/2));
        float dx = x - Math.max(1+radius, Math.min(x, width-1-radius));
        float dy = y - Math.max(1+radius, Math.min(y, height-1-radius));
        return dx*dx + dy*dy <= radius*radius;
    }
    static boolean withinTapSlop(float dx, float dy, int slop) {
        return Float.isFinite(dx) && Float.isFinite(dy) && slop >= 0 && Math.hypot(dx,dy) <= slop;
    }

    static float clamp(float offset, int pane, int card) {
        return Math.max(0, Math.min(offset, Math.max(0, pane - card)));
    }

    static float offset(float fraction, int pane, int card, boolean trailing, float margin) {
        float origin = trailing ? pane - card - margin : Math.min(margin, Math.max(0, pane - card));
        return clamp(Float.isFinite(fraction) ? fraction * pane : origin, pane, card);
    }
}
