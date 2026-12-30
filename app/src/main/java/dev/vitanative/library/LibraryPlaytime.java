package dev.vitanative.library;

import android.content.SharedPreferences;
import java.util.concurrent.TimeUnit;

/** Per-profile game totals and the single timestamp used by the recent sort. */
final class LibraryPlaytime {
    static long total(SharedPreferences prefs, String title) {
        return Math.max(0, prefs.getLong("library_playtime." + title, 0));
    }

    static long plus(long previous, long elapsed) {
        if (previous < 0 || elapsed <= 0) throw new IllegalArgumentException("Invalid playtime");
        return previous > Long.MAX_VALUE - elapsed ? Long.MAX_VALUE : previous + elapsed;
    }

    static synchronized void add(SharedPreferences prefs, String title, long elapsed) {
        long next = plus(total(prefs, title), elapsed);
        prefs.edit().putLong("library_playtime." + title, next)
                .putLong("library_played." + title, System.currentTimeMillis()).apply();
    }

    static String format(long elapsed) {
        long minutes = TimeUnit.MILLISECONDS.toMinutes(elapsed);
        if (minutes == 0) return elapsed > 0 ? "Less than 1 min" : "0 min";
        return minutes < 60 ? minutes + " min" : minutes / 60 + " hr " + minutes % 60 + " min";
    }
}
