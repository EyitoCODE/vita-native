package dev.vitanative.library;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Temporary, actionable notice for a freshly imported game; never reports raw paths or logs. */
final class LibraryNotices {
    static final String BUILD_NOW = "dev.vitanative.library.BUILD_NOW";
    static final String TITLE_ID_EXTRA = "library_add_title_id";

    private static final String CHANNEL = "library_add_done";
    private static final int ID = 9201;

    private final Context context;

    LibraryNotices(Context context) {
        this.context = context.getApplicationContext();
    }

    void postAdded(String titleId, int count) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) return;

        boolean hasTitle = titleId != null && !titleId.isEmpty();
        Intent openLibrary = new Intent(context, LibraryActivity.class)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(context, ID, openLibrary,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "Game additions", NotificationManager.IMPORTANCE_DEFAULT));
        }

        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setContentTitle(count > 1 ? count + " games added" : "Game added")
                .setContentText(hasTitle
                        ? (count > 1 ? count + " games ready · open the library to build"
                                : titleId + " · open the library to build")
                        : "Open the library to build")
                .setSmallIcon(android.R.drawable.ic_menu_add)
                .setContentIntent(contentIntent)
                .setTimeoutAfter(30_000)
                .setOngoing(false)
                .setAutoCancel(true);

        if (hasTitle && count == 1) {
            Intent launch = new Intent(context, LibraryActivity.class)
                    .setAction(BUILD_NOW).setIdentifier(titleId)
                    .putExtra(TITLE_ID_EXTRA, titleId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent buildNow = PendingIntent.getActivity(context, ID + 1, launch,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            builder.addAction(android.R.drawable.ic_menu_add, "Build Now", buildNow);
        }

        try {
            manager.notify(ID, builder.build());
        } catch (SecurityException ignored) {}
    }
}
