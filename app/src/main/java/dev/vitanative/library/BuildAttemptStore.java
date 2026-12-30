package dev.vitanative.library;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** One small record per recent title, written at milestones, not per log line. */
final class BuildAttemptStore {
    private static final int LIMIT = 24;
    private static final long MAX_HISTORY_AGE = 24L * 60 * 60 * 1000;
    private static final java.util.Set<String> LIVE = new java.util.HashSet<>();

    private BuildAttemptStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("last_build_attempts", Context.MODE_PRIVATE);
    }

    static synchronized BuildAttempt start(Context context, String title, String token) {
        var attempt = new BuildAttempt(token == null ? UUID.randomUUID().toString() : token, android.os.Process.myPid(),
                System.currentTimeMillis(), 0, BuildAttempt.Outcome.RUNNING, BuildFeedback.Cause.UNKNOWN, 0);
        LIVE.add(attempt.token());
        try {
            var prefs = prefs(context);
            var editor = prefs.edit();
            var keys = new java.util.ArrayList<String>();
            for (var item : prefs.getAll().entrySet()) {
                if (item.getKey().equals(title)) continue;
                if (item.getValue() instanceof String text && BuildAttempt.decode(text) != null)
                    keys.add(item.getKey());
                else editor.remove(item.getKey());
            }
            keys.sort(java.util.Comparator.comparingLong(
                    key -> BuildAttempt.decode(prefs.getString(key, null)).started()));
            for (int i = 0; i <= keys.size() - LIMIT; i++) editor.remove(keys.get(i));
            if (!editor.putString(title, attempt.encode()).commit())
                android.util.Log.w("VitaNativeBuild", "Could not record build attempt");
        } catch (RuntimeException ignored) {
            android.util.Log.w("VitaNativeBuild", "Build attempt storage unavailable");
        }
        try {
            var manager = context.getSystemService(ActivityManager.class);
            if (manager != null) manager.setProcessStateSummary(attempt.token().getBytes(StandardCharsets.US_ASCII));
        } catch (RuntimeException ignored) { /* An unavailable summary must not stop a build. */ }
        return attempt;
    }

    static synchronized void write(Context context, String title, BuildAttempt attempt) {
        if (attempt.outcome() != BuildAttempt.Outcome.RUNNING) LIVE.remove(attempt.token());
        if (!HostedBuild.validTitle(title)) return;
        try {
            if (!prefs(context).edit().putString(title, attempt.encode()).commit())
                android.util.Log.w("VitaNativeBuild", "Could not update build attempt");
        } catch (RuntimeException ignored) {
            android.util.Log.w("VitaNativeBuild", "Build attempt storage unavailable");
        }
    }

    static synchronized BuildAttempt latest(Context context, String title) {
        if (!HostedBuild.validTitle(title)) return null;
        try {
            BuildAttempt attempt = BuildAttempt.decode(prefs(context).getString(title, null));
            if (attempt == null || attempt.outcome() != BuildAttempt.Outcome.RUNNING) return attempt;
            if (LIVE.contains(attempt.token())) return null;
            BuildAttempt completed = null;
            try {
                completed = attempt.recordedCompletion(title, BuildQueueHistoryStore.recoveryResults(context));
            } catch (RuntimeException unavailable) { /* Exit diagnostics still work without queue history. */ }
            if (completed != null) {
                write(context, title, completed);
                return completed;
            }
            BuildFeedback.Cause cause = exitCause(context, attempt);
            var interrupted = attempt.finish(BuildAttempt.Outcome.INTERRUPTED, cause, 0);
            write(context, title, interrupted);
            return interrupted;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static BuildFeedback.Cause exitCause(Context context, BuildAttempt attempt) {
        long now = System.currentTimeMillis();
        if (now < attempt.started() || now - attempt.started() > MAX_HISTORY_AGE)
            return BuildFeedback.Cause.INTERRUPTED;
        try {
            var manager = context.getSystemService(ActivityManager.class);
            if (manager != null) for (var exit :
                    manager.getHistoricalProcessExitReasons(context.getPackageName(), attempt.pid(), 4)) {
                if (Application.getProcessName().equals(exit.getProcessName()) &&
                        attempt.matchesExit(exit.getPid(), exit.getTimestamp(), now, exit.getProcessStateSummary())) {
                    return exit.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY
                            ? BuildFeedback.Cause.LOW_MEMORY : BuildFeedback.Cause.INTERRUPTED;
                }
            }
        } catch (RuntimeException ignored) { /* Missing history does not imply low memory. */ }
        return BuildFeedback.Cause.INTERRUPTED;
    }
}
