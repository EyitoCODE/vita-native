package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;

/** App-private recent feedback; never used to resume, retry or launch a build. */
final class BuildQueueHistoryStore {
    private static final String KEY = "history_v1";
    private static String cachedData;
    private static BuildQueueHistory cachedHistory = new BuildQueueHistory();
    private static final java.util.Set<String> unconfirmed = new java.util.HashSet<>();

    private BuildQueueHistoryStore() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("build_queue_recent", Context.MODE_PRIVATE);
    }

    private static BuildQueueHistory current(SharedPreferences prefs) {
        String data;
        try { data = prefs.getString(KEY, ""); }
        catch (ClassCastException corrupt) { data = ""; }
        if (!data.equals(cachedData)) {
            cachedHistory = BuildQueueHistory.decode(data);
            cachedData = data;
        }
        return cachedHistory;
    }

    static synchronized List<BuildQueueHistory.Entry> recent(Context context) {
        return current(preferences(context)).newestFirst();
    }

    static synchronized List<BuildQueueHistory.Entry> recoveryResults(Context context) {
        return recent(context).stream().filter(entry -> entry.attemptToken() != null
                && !unconfirmed.contains(entry.attemptToken())).collect(java.util.stream.Collectors.toList());
    }

    static synchronized boolean record(Context context, BuildQueueHistory.Entry entry, boolean durable) {
        var prefs = preferences(context);
        var history = current(prefs);
        history.record(entry);
        cachedData = history.encode();
        String token = entry.attemptToken();
        if (token != null) unconfirmed.add(token);
        unconfirmed.retainAll(history.newestFirst().stream().map(BuildQueueHistory.Entry::attemptToken)
                .collect(java.util.stream.Collectors.toSet()));
        var edit = prefs.edit().putString(KEY, cachedData);
        if (durable) {
            // The build worker commits before the notification is posted.
            if (!edit.commit()) {
                android.util.Log.w("VitaNativeBuild", "Recent build result could not be saved");
                return false;
            }
            unconfirmed.clear();
        } else edit.apply();
        return durable;
    }
}
