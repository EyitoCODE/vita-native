package dev.vitanative.library;

import java.util.List;
import java.util.Map;

/** Profile-scoped launcher motion only. Individual choices survive temporary overrides. */
record LibraryAnimations(boolean master, boolean scroll, boolean menu, boolean launch, Speed speed) {
    static final String MASTER = "launcher_animations_master";
    static final String SCROLL = "launcher_animations_scroll";
    static final String MENU = "launcher_animations_menu";
    static final String LAUNCH = "launcher_animations_launch";
    static final String SPEED = "launcher_animations_speed";
    static final LibraryAnimations DEFAULT = new LibraryAnimations(true, true, true, true, Speed.NORMAL);

    enum Effect { SCROLL, MENU, LAUNCH }
    enum Speed {
        SLOW(350, 420), NORMAL(220, 260), FAST(120, 150);
        final int menuMs, scrollMs;
        Speed(int menuMs, int scrollMs) { this.menuMs = menuMs; this.scrollMs = scrollMs; }
    }

    static List<String> keys() { return List.of(MASTER, SCROLL, MENU, LAUNCH, SPEED); }

    static LibraryAnimations restore(Map<String, ?> preferences) {
        Object stored = preferences.get(SPEED);
        Speed speed = stored instanceof Integer i && i >= 0 && i < Speed.values().length
                ? Speed.values()[i] : Speed.NORMAL;
        return new LibraryAnimations(on(preferences, MASTER), on(preferences, SCROLL),
                on(preferences, MENU), on(preferences, LAUNCH), speed);
    }

    private static boolean on(Map<String, ?> preferences, String key) {
        return !Boolean.FALSE.equals(preferences.get(key));
    }

    boolean enabled(Effect effect, boolean reducedMotion, boolean systemAnimatorsEnabled) {
        if (!master || reducedMotion || !systemAnimatorsEnabled) return false;
        return switch (effect) {
            case SCROLL -> scroll;
            case MENU -> menu;
            case LAUNCH -> launch;
        };
    }
}
