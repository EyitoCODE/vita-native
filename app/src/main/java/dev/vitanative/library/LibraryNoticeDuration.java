package dev.vitanative.library;

import java.util.Map;

/** Profile-specific minimum display duration; never shortens Android's accessibility recommendation. */
enum LibraryNoticeDuration {
    SYSTEM(0), TEN(10_000), TWENTY(20_000), THIRTY(30_000);
    static final String KEY = "library_accessibility_notice_duration";
    static final int SHORT_MS = 2000, LONG_MS = 3500, TROPHY_MS = 5000, MAX_NATIVE_MS = 60_000;
    final int minimumMs;
    LibraryNoticeDuration(int minimumMs) { this.minimumMs = minimumMs; }
    static LibraryNoticeDuration restore(Map<String, ?> prefs) {
        Object raw = prefs.get(KEY);
        return raw instanceof Integer i && i >= 0 && i < values().length ? values()[i] : SYSTEM;
    }
    int request(int usualMs) { return Math.max(usualMs, minimumMs); }
    int effective(int usualMs, int androidRecommended) {
        return Math.max(request(usualMs), androidRecommended);
    }
    boolean needsBanner(int usualMs, int recommended) { return effective(usualMs, recommended) > usualMs; }
    int nativeDuration(int recommended) {
        // The native overlay has no dismissal control. Retain the normal 5/6-second minimum,
        // but cap extension at sixty seconds; launcher banners can remain until dismissed.
        return Math.min(MAX_NATIVE_MS, effective(TROPHY_MS, recommended));
    }
}
