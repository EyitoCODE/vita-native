package dev.vitanative.library;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

/** User-enabled alerts for finished background builds; never includes raw build logs or paths. */
final class BuildResultNotifications {
    static final String PREFERENCE = "notify_build_results";
    static final String OPEN_RESULTS = "dev.vitanative.library.OPEN_BUILD_RESULTS";
    static final String PLAY_BUILT = "dev.vitanative.library.PLAY_BUILT";
    static final String TITLE_ID_EXTRA = "build_result_title_id";
    static final int PERMISSION_REQUEST = 76;
    private static final int RESULT_ID = 41;
    private static final String PREFIX = "build-result:";
    static final String CHANNEL = "game_build_result";
    static final String SUCCESS = "notify_build_success";
    static final String FAILURE = "notify_build_failure";

    private BuildResultNotifications() {}

    // Both notifications open the live queue, independent of the title shown in the notice.
    static PendingIntent openQueue(Context context) {
        return PendingIntent.getActivity(context, RESULT_ID,
                new Intent(context, LibraryActivity.class).setAction(OPEN_RESULTS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean available(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void post(Context context, String title, BuildResultPolicy.Kind kind, BuildAttempt completed, boolean reused) {
        try {
            var prefs = context.getSharedPreferences("build_preferences", Context.MODE_PRIVATE);
            boolean optedIn = prefs.getBoolean(PREFERENCE, false)
                    && prefs.getBoolean(completed.failed() ? FAILURE : SUCCESS, true);
            if (!optedIn || !available(context) || !HostedBuild.validTitle(title)) return;
            var process = new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(process);
            // A foreground service alone is not a foreground activity.
            boolean foreground = process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            if (!BuildResultPolicy.shouldAlert(optedIn, true, foreground, completed.outcome(), reused)) return;

            NotificationManager manager = context.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    context.getString(R.string.build_alerts_channel), NotificationManager.IMPORTANCE_DEFAULT));
            boolean failed = completed.outcome() == BuildAttempt.Outcome.FAILED;
            int heading = switch (kind) {
                case GAME, PREPARED -> failed ? R.string.build_alerts_failed : R.string.build_alerts_ready;
                case UPDATE -> failed ? R.string.build_alerts_update_failed : R.string.build_alerts_update_ready;
                case PATCH -> failed ? R.string.build_alerts_patch_failed : R.string.build_alerts_patch_ready;
                case ENGINE -> failed ? R.string.build_alerts_engine_failed : R.string.build_alerts_engine_ready;
            };
            Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_build_alert)
                    .setContentTitle(context.getString(heading))
                    .setContentText(context.getString(failed ? R.string.build_alerts_open_failed
                            : R.string.build_alerts_open_ready, title))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setContentIntent(openQueue(context));
            if (!failed && (kind == BuildResultPolicy.Kind.GAME || kind == BuildResultPolicy.Kind.PREPARED)) {
                Intent play = new Intent(context, LibraryActivity.class)
                        .setAction(PLAY_BUILT)
                        // Intent extras do not distinguish PendingIntents. Bind the
                        // action to this title even when request-code hashes collide.
                        .setData(Uri.parse("vitanative://notification/play/" + title))
                        .putExtra(TITLE_ID_EXTRA, title)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent playIntent = PendingIntent.getActivity(context,
                        RESULT_ID + Math.abs(title.hashCode() % 1000) + 1, play,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                builder.addAction(android.R.drawable.ic_media_play, "Play", playIntent);
            }
            manager.notify(PREFIX + kind.name() + ":" + title, RESULT_ID, builder.build());
        } catch (RuntimeException notificationUnavailable) {
            // Android can change notification permission while a build finishes.
            android.util.Log.w("VitaNativeBuild", "Build result notification unavailable");
        }
    }

    static void cancel(Context context) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            for (var notice : manager.getActiveNotifications()) {
                String tag = notice.getTag();
                if (notice.getId() == RESULT_ID && tag != null && tag.startsWith(PREFIX)) {
                    manager.cancel(tag, RESULT_ID);
                }
            }
        } catch (RuntimeException notificationUnavailable) {
            android.util.Log.w("VitaNativeBuild", "Build result notifications could not be cleared");
        }
    }
}
