package dev.vitanative.library;

/** Pure layout/focus decisions for the Android-hosted in-game Settings drawer only. */
final class GameSettingsPanePolicy {
    private GameSettingsPanePolicy() {}
    static final int GAP_DP = 12;
    enum Cross { NONE, OPTIONS, CATEGORIES }

    // Preserve compact drawer preference on narrow phones. On wide handhelds,
    // expand the Settings-only surface to give the options real usable width.
    // The normal drawer's side, opacity and animation remain independent.
    static int panelWidthDp(int availableDp, int ordinaryDp, int choice) {
        if (availableDp < 520) return ordinaryDp;
        int safe = Math.max(1, (int)(availableDp * .92f));
        int desired = switch (choice) {
            case 1 -> Math.min(600, Math.round(availableDp * .82f));
            case 3 -> Math.min(960, Math.round(availableDp * .92f));
            default -> Math.min(800, Math.round(availableDp * .88f));
        };
        return Math.min(safe, Math.max(ordinaryDp, desired));
    }

    // The actual panel interior already excludes safe insets and padding.
    // Larger accessibility text needs more space; fall back to the existing
    // stacked/horizontal navigation rather than clipping settings controls.
    static boolean twoPane(int interiorDp, float fontScale) {
        return interiorDp >= (int)Math.ceil(440 * Math.max(1f, fontScale));
    }

    static int railDp(int interiorDp, float fontScale) {
        float scale = Math.max(1f, fontScale);
        int min = (int)Math.ceil(112 * scale), max = (int)Math.ceil(144 * scale);
        return Math.min(max, Math.max(min, interiorDp / 4));
    }

    // Leave Android focus navigation within each pane alone. In particular,
    // left from a segmented setting must not leave the pane if another
    // enabled setting/control is to its left.
    static Cross crossing(boolean split, boolean left, boolean right,
                         boolean inCategory, boolean inOptions, boolean nearerLeftOption) {
        if (!split) return Cross.NONE;
        if (right && inCategory) return Cross.OPTIONS;
        if (left && inOptions && !nearerLeftOption) return Cross.CATEGORIES;
        return Cross.NONE;
    }
}
