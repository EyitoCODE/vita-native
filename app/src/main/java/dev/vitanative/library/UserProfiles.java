package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Stores the selected profile and per-profile preferences. Hosted saves are stored separately by title. */
final class UserProfiles {
    private static final String DEFAULT = "default";
    private static final String NAME = "name.";
    private static final String VITA3K = "vita3k.";

    record Profile(String id, String name, String vita3kFolder) {}

    private final Context context;
    private final SharedPreferences index;

    UserProfiles(Context context) {
        this.context = context;
        index = context.getSharedPreferences("profiles", Context.MODE_PRIVATE);
    }

    List<Profile> all() {
        List<Profile> profiles = new ArrayList<>();
        profiles.add(find(DEFAULT));
        index.getAll().keySet().stream()
                .filter(key -> key.startsWith(NAME))
                .map(key -> find(key.substring(NAME.length())))
                .sorted(Comparator.comparing(Profile::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Profile::id))
                .forEach(profiles::add);
        return profiles;
    }

    private Profile find(String id) {
        String name = DEFAULT.equals(id) ? "Default" : index.getString(NAME + id, null);
        return name == null ? null : new Profile(id, name, index.getString(VITA3K + id, null));
    }

    Profile active() {
        Profile profile = find(index.getString("active", DEFAULT));
        return profile == null ? find(DEFAULT) : profile;
    }

    void switchTo(Profile profile) {
        index.edit().putString("active", profile.id()).apply();
    }

    void add(String name, String vita3kFolder) {
        String id = UUID.randomUUID().toString();
        index.edit()
                .putString(NAME + id, name)
                .putString(VITA3K + id, vita3kFolder)
                .putString("active", id)
                .apply();
    }

    boolean canRemove(Profile profile) {
        return !DEFAULT.equals(profile.id());
    }

    void remove(Profile profile) {
        if (!canRemove(profile)) return;
        index.edit().putString("active", DEFAULT)
                .remove(NAME + profile.id()).remove(VITA3K + profile.id()).apply();
        context.deleteSharedPreferences(settingsFile(profile.id()));
        try {
            AchievementChime.write(context, profile.id(), null);
        } catch (java.io.IOException | SecurityException ignored) {
            // An inaccessible sound file is no longer selected by any profile.
        }
    }

    SharedPreferences settings() { return settings(active()); }

    SharedPreferences settings(Profile profile) {
        return context.getSharedPreferences(settingsFile(profile.id()), Context.MODE_PRIVATE);
    }

    // The Default profile still uses the original preference file so existing installs retain their settings.
    private String settingsFile(String id) {
        return DEFAULT.equals(id) ? "library" : "profile." + id;
    }
}
