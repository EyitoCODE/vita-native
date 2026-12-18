package dev.vitanative.library;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Process;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Combines per-title hosted sessions with standalone activity events when Android Usage Access is granted. */
final class LibraryPlaytime {
    static boolean hasAccess(Context context) {
        return context.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    static Map<Game, Long> recent(Context context, List<Game> games) {
        Map<Game, Long> totals = standaloneRecent(context, games);
        for (Game game : games) {
            long hosted = HostedPlaytime.recent(context, game.titleId());
            if (hosted > 0) totals.merge(game, hosted, Long::sum);
        }
        return totals;
    }

    static Map<Game, Long> standaloneRecent(Context context, List<Game> games) {
        Map<Game, Long> totals = new HashMap<>();
        if (!hasAccess(context)) return totals;
        Map<String, Game> packages = new HashMap<>();
        for (Game game : games) packages.put(game.nativePackage(), game);
        Map<Game, Long> sessions = new HashMap<>();
        long now = System.currentTimeMillis();
        UsageEvents events = context.getSystemService(UsageStatsManager.class)
                .queryEvents(now - TimeUnit.DAYS.toMillis(7), now);
        if (events == null) return totals;
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            int type = event.getEventType();
            if (type == UsageEvents.Event.DEVICE_SHUTDOWN || type == UsageEvents.Event.DEVICE_STARTUP) {
                sessions.clear();
                continue;
            }
            Game game = packages.get(event.getPackageName());
            if (game == null || !"org.projectnativ.app.NativActivity".equals(event.getClassName())) continue;
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                sessions.putIfAbsent(game, event.getTimeStamp());
            } else if (type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                Long start = sessions.remove(game);
                if (start != null && event.getTimeStamp() > start) {
                    totals.merge(game, event.getTimeStamp() - start, Long::sum);
                }
            }
        }
        return totals;
    }

    static String format(long elapsed) {
        long minutes = TimeUnit.MILLISECONDS.toMinutes(elapsed);
        if (minutes == 0) return elapsed > 0 ? "Less than 1 min" : "0 min";
        return minutes < 60 ? minutes + " min" : minutes / 60 + " hr " + minutes % 60 + " min";
    }
}
