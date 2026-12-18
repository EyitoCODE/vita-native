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
import android.os.Build;

/** User-enabled alerts for finished background builds; never includes raw build logs or paths. */
final class BuildResultNotifications {
    static final String PREFERENCE = "notify_build_results";
    static final int PERMISSION_REQUEST = 76;
    private static final int RESULT_ID = 41;
    private static final String PREFIX = "build-result:";
    private static final String CHANNEL = "game_build_result";

    private BuildResultNotifications() {}

    static boolean available(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void post(Context context, String title, boolean patched, BuildAttempt completed, boolean reused) {
        try {
            boolean optedIn = context.getSharedPreferences("build_preferences", Context.MODE_PRIVATE)
                    .getBoolean(PREFERENCE, false);
            if (!optedIn || !available(context) || !HostedBuild.validTitle(title)) return;
            var process = new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(process);
            // A foreground service alone is not a foreground activity.
            boolean foreground = process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            if (!BuildResultPolicy.shouldAlert(optedIn, true, foreground, completed.outcome(), reused)) return;

            NotificationManager manager = context.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    context.getString(R.string.build_alerts_channel), NotificationManager.IMPORTANCE_DEFAULT));
            // Only opens the user's library. Never launches a title, retries a build or carries a path.
            PendingIntent open = PendingIntent.getActivity(context, RESULT_ID,
                    new Intent(context, LibraryActivity.class).setAction(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE);
            boolean failed = completed.outcome() == BuildAttempt.Outcome.FAILED;
            int heading = failed
                    ? patched ? R.string.build_alerts_patch_failed : R.string.build_alerts_failed
                    : patched ? R.string.build_alerts_patch_ready : R.string.build_alerts_ready;
            Notification notice = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_build_alert)
                    .setContentTitle(context.getString(heading))
                    .setContentText(context.getString(failed ? R.string.build_alerts_open_failed
                            : R.string.build_alerts_open_ready, title))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build();
            manager.notify(PREFIX + (patched ? "patch:" : "stock:") + title, RESULT_ID, notice);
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
