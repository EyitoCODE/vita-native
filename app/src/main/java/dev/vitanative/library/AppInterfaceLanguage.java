package dev.vitanative.library;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

/** Application-wide launcher language, independent of profiles and native game settings. */
public final class AppInterfaceLanguage {
    private static final String FILE = "app_interface";
    private static final String KEY = "locale";
    private static final String[] TAGS = {"", "en", "de"};

    private AppInterfaceLanguage() {}

    private static SharedPreferences legacy(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Index of System, English or German; -1 for an unrecognized platform selection. */
    public static int selected(Context context) {
        String tags;
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = context.getSystemService(LocaleManager.class);
            tags = manager == null ? "" : manager.getApplicationLocales().toLanguageTags();
        } else {
            tags = legacy(context).getString(KEY, "");
        }
        for (int i = 0; i < TAGS.length; i++) if (TAGS[i].equals(tags)) return i;
        return -1;
    }

    /** The OS owns per-app locale on Android 13+; only older releases use a private app preference. */
    public static boolean set(Context context, int index) {
        if (index < 0 || index >= TAGS.length) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = context.getSystemService(LocaleManager.class);
            if (manager == null) return false;
            try {
                manager.setApplicationLocales(LocaleList.forLanguageTags(TAGS[index]));
                return true;
            } catch (RuntimeException unavailable) {
                return false;
            }
        }
        SharedPreferences prefs = legacy(context);
        String original = prefs.getString(KEY, "");
        SharedPreferences.Editor edit = prefs.edit();
        if (index == 0) edit.remove(KEY);
        else edit.putString(KEY, TAGS[index]);
        if (edit.commit()) return true;
        // A failed commit may still have affected the in-memory preference.
        if (original.isEmpty()) prefs.edit().remove(KEY).commit();
        else prefs.edit().putString(KEY, original).commit();
        return false;
    }

    /** No global locale mutation; native activities keep their own host/system locale path. */
    public static Context wrap(Context base) {
        if (Build.VERSION.SDK_INT >= 33) return base;
        int index = selected(base);
        if (index <= 0) return base;
        // Override only locale/layout direction, not screen size, theme or font scale.
        Configuration configuration = new Configuration();
        configuration.setLocales(LocaleList.forLanguageTags(TAGS[index]));
        return base.createConfigurationContext(configuration);
    }
}
