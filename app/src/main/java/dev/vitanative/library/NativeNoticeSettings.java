package dev.vitanative.library;

import android.content.Context;
import android.system.Os;
import android.view.accessibility.AccessibilityManager;

/** Bind the duration to the hosted profile before loading the native runtime.
 * Historical runtime binaries ignore this variable until rebuilt with the verified source overlay. */
public final class NativeNoticeSettings {
    private NativeNoticeSettings() {}

    public static void configureNative(Context context, String profile) {
        int minimum = LibraryNoticeDuration.TROPHY_MS;
        try {
            var prefs = new UserProfiles(context).settingsForNoticeProfile(profile);
            var duration = prefs == null ? LibraryNoticeDuration.SYSTEM : LibraryNoticeDuration.restore(prefs.getAll());
            int requested = duration.request(LibraryNoticeDuration.TROPHY_MS);
            var manager = context.getSystemService(AccessibilityManager.class);
            int recommended = manager == null ? requested : manager.getRecommendedTimeoutMillis(requested,
                    AccessibilityManager.FLAG_CONTENT_TEXT | AccessibilityManager.FLAG_CONTENT_ICONS);
            minimum = duration.nativeDuration(recommended);
        } catch (RuntimeException unavailable) {
            // A damaged preference or inaccessible service must not prevent game startup.
        }
        try {
            Os.setenv("VITANATIVE_TROPHY_NOTICE_MS", Integer.toString(minimum), true);
            TrophyNotificationSettings.configureNative(context,profile,minimum);
        } catch (android.system.ErrnoException | RuntimeException unavailable) {
            // Native runtime retains its default display time.
        }
    }
}
