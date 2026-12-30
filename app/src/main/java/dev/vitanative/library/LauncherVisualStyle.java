package dev.vitanative.library;

/** Android launcher visual dimensions. Never changes runtime/game input or scale preferences. */
final class LauncherVisualStyle {
    static final int TOUCH_MIN_DP = 48, ROW_MIN_DP = 53, CONTROL_RADIUS_DP = 12;
    static final int PANEL_RADIUS_DP = 18, FOCUS_DP = 3, CONTROL_SP = 16;
    private LauncherVisualStyle() {}
    static int headingSp(int requested) { return requested == 15 ? 16 : requested; }
    static boolean strongHeading(int requested) { return requested >= 20; }
    static boolean wrapAction(boolean vertical, boolean largeText) { return vertical || largeText; }
    static int rowInset(int screenDp, float effectiveFontScale) {
        return screenDp < 400 || effectiveFontScale >= 1.3f ? 12 : 16;
    }
}
