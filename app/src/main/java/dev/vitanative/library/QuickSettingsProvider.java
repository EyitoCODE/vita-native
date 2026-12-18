package dev.vitanative.library;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** Private main-process bridge: :game and the library must not write the same prefs independently. */
public final class QuickSettingsProvider extends ContentProvider {
    static Uri uri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".quick-settings");
    }

    /** Safe display-only options for the isolated patched-launch path. */
    static Bundle patchedOverlay(Context context, String title, String profile) {
        try {
            var request = new Bundle();
            request.putString("profile", profile);
            Bundle result = context.getContentResolver().call(uri(context), "read", title, request);
            if (result != null) return result;
        } catch (RuntimeException unavailable) {
            // A settings failure must not obstruct a verified, otherwise playable patched build.
        }
        return new Bundle();
    }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String title, Bundle args) {
        if (Binder.getCallingUid() != Process.myUid()) throw new SecurityException("Only Vita Native may edit settings");
        Context context = getContext();
        if (context == null || args == null || title == null || !title.matches("PCS[A-I][0-9]{5}"))
            throw new IllegalArgumentException("Missing game information");
        var profiles = new UserProfiles(context);
        var profile = profiles.active();
        if (!profile.id().equals(args.getString("profile"))) throw new IllegalStateException("The active profile changed");
        SharedPreferences prefs = profiles.settings(profile);
        String prefix = "game." + title + ".";
        return switch (method) {
            case "read" -> read(prefs, prefix);
            case "save" -> {
                var values = args.getBundle("values");
                if (values == null || values.isEmpty() || values.size() > QuickSettingValues.OPTIONS.length)
                    throw new IllegalArgumentException("Missing settings");
                var edit = prefs.edit();
                for (String key : values.keySet()) {
                    var option = QuickSettingValues.option(key);
                    String value = values.getString(key);
                    if (option == null || !option.accepts(value)) throw new IllegalArgumentException("Unsupported setting");
                    if (option.alsoRuntime()) edit.putString(prefix + key, value);
                    else edit.putInt(prefix + key, Integer.parseInt(value));
                }
                if (!edit.commit()) throw new IllegalStateException("Could not save settings");
                yield read(prefs, prefix);
            }
            default -> throw new UnsupportedOperationException("Unknown Quick Settings request");
        };
    }

    private static Bundle read(SharedPreferences prefs, String prefix) {
        Bundle result = new Bundle();
        for (var option : QuickSettingValues.OPTIONS) {
            String key = option.key(), value;
            boolean titleOnly = key.equals("runtime.frame_rate");
            if (option.alsoRuntime()) {
                value = prefs.getString(prefix + key,
                        titleOnly ? option.fallback() : prefs.getString(key, option.fallback()));
            } else {
                value = Integer.toString(prefs.getInt(prefix + key, prefs.getInt(key, 0)));
            }
            result.putString(key, option.accepts(value) ? value : option.fallback());
        }
        return result;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
