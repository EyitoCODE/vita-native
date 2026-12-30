package dev.vitanative.library;

import java.util.Map;

/** Optional phone reachability shortcut, never a second navigation bar or controller layout. */
enum LibraryOneHanded {
    OFF, LEFT, RIGHT;
    static final String KEY = "library_accessibility_one_handed";

    static LibraryOneHanded restore(Map<String, ?> settings) {
        Object raw = settings.get(KEY);
        return raw instanceof Integer index && index >= 0 && index < values().length ? values()[index] : OFF;
    }

    boolean available(int widthDp, int heightDp, boolean handheld, boolean setup) {
        return this != OFF && !handheld && !setup && widthDp >= 240 && widthDp <= 600
                && heightDp >= 480 && heightDp > widthDp;
    }

    boolean visible(boolean available, boolean touch, boolean controllerLastInput) {
        return this != OFF && available && touch && !controllerLastInput;
    }

    int reservedPadding(int ordinary, int buttonHeight, int margin) {
        return Math.max(0, ordinary) + Math.max(0, buttonHeight) + Math.max(0, margin);
    }
}
