package dev.vitanative.library;

import android.app.Notification;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.zip.ZipInputStream;

/** Owns the foreground build queue and stages each title's private files before publishing the result. */
public final class AndroidBuildService extends Service {
    private static final String CHANNEL = "game_build";
    private static final int NOTIFICATION = 40;
    private static final String[] GUEST_FILES = {"guest_module.c", "guest_module.h", "guest_module.map"};

    static volatile boolean running;
    static volatile String state = "";
    static volatile int progress = -1;
    static volatile boolean cancelled;
    static volatile long startedAt;
    static volatile long stageStartedAt;
    private static volatile String activeTitle = "";
    // Main-thread display identity only. Do not retain a picker URI in the library.
    private static Game activeLibraryGame;
    private static String activeKind = "";
    private static final String BATCH_ACTION = "dev.vitanative.BUILD_BATCH";
    private static BatchRequest pendingBatch;
    private static final Map<String, QueueRow> recentQueueResults = new LinkedHashMap<>();

    record BatchItem(Game game, Uri source) {}
    private record BatchRequest(String token, java.util.List<BatchItem> items) {}
    record QueueRow(String id, String title, String kind, String detail) {}
    record QueueSnapshot(QueueRow active, int progress, boolean cancelling, String waitingReason,
                         java.util.List<QueueRow> waiting, java.util.List<QueueRow> recent) {}

    // This service runs in the app process. Keep URI references off Binder and out of persistence.
    static boolean submitBatch(android.app.Activity activity, java.util.List<BatchItem> items) {
        if (items.isEmpty() || pendingBatch != null) return false;
        var request = new BatchRequest(java.util.UUID.randomUUID().toString(), java.util.List.copyOf(items));
        pendingBatch = request;
        try {
            activity.startForegroundService(new Intent(activity, AndroidBuildService.class)
                    .setAction(BATCH_ACTION).putExtra("batch_token", request.token()));
        } catch (RuntimeException unavailable) {
            pendingBatch = null;
            return false;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (pendingBatch == request) pendingBatch = null;
        }, 15_000);
        return true;
    }

    private static String kind(Job job) {
        return job.patch() != null ? "Patch build" : job.updatePackage() != null ? "Game update" : "Game build";
    }

    private static QueueRow row(Job job, String detail) {
        return new QueueRow(job.target().titleId, job.target().gameName, kind(job), detail);
    }

    private static void rememberResult(Job job, String detail) {
        var id = job.target().titleId;
        recentQueueResults.remove(id);
        recentQueueResults.put(id, row(job, detail));
        while (recentQueueResults.size() > 24)
            recentQueueResults.remove(recentQueueResults.keySet().iterator().next());
    }

    static QueueSnapshot queueSnapshot() {
        Game active = activeLibraryGame;
        QueueRow head = active == null ? null : new QueueRow(active.titleId(), active.name(), activeKind,
                cancelled ? "Cancelling…" : status(active.titleId()));
        AndroidBuildService service = instance;
        var recent = new java.util.ArrayList<>(recentQueueResults.values());
        java.util.Collections.reverse(recent);
        return new QueueSnapshot(head, progress, cancelled,
                pendingBatch != null ? "Adding builds…"
                        : active == null && !queue.isEmpty() && service != null ? service.startRestriction() : null,
                queue.values().stream().map(job -> row(job, "")).collect(java.util.stream.Collectors.toList()), java.util.List.copyOf(recent));
    }

    private static final Map<String, Job> queue = new LinkedHashMap<>();
    private static final Map<String, String> results = new LinkedHashMap<>();
    private static final Map<String, String> patchResults = new LinkedHashMap<>();
    private static volatile PatchJob activePatch;
    private static final Map<String, BuildAttempt> diagnostics = new LinkedHashMap<>();
    // Main-thread only, bounded and never written to logs, preferences or shared storage.
    private static final Map<String, String> timingReports = new LinkedHashMap<>();
    private static volatile boolean userCancelled;
    private BuildAttempt attempt;
    private static AndroidBuildService instance;
    private static Process activeProcess;
    private static int activeGroup;
    private static final Object pauseLock = new Object();
    private static Path pauseMarker;
    private static volatile boolean pauseRequested;
    private static volatile boolean pausedAtCheckpoint;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable advance = this::startNext;
    private NotificationManager notifications;
    private String notificationTitle = "Building game";
    private volatile Stage stage;
    private long lastCopyUpdate;

    private enum Stage {
        FIRMWARE, GAME, EXECUTABLES, ANALYZE, TRANSLATE, COMPILE, LINK, INSTALL
    }

    private record Job(HostedBuild target, Uri game, Uri license, Uri updatePackage, long queuedAt,
                       PatchJob patch) {}

    private record PatchJob(String title, String profile, String selection) {
        String statusKey() { return profile + "/" + title + "/" + selection; }
    }

    static String patchStatus(String title, String profile, String selection) {
        PatchJob request = new PatchJob(title, profile, selection);
        if (request.equals(activePatch)) return status(title);
        return patchResults.getOrDefault(request.statusKey(), "");
    }

    private static void setPatchStatus(PatchJob job, String status) {
        patchResults.remove(job.statusKey());
        patchResults.put(job.statusKey(), status);
        while (patchResults.size() > 24) patchResults.remove(patchResults.keySet().iterator().next());
    }

    private static void cancelledQueue(Job job) {
        rememberResult(job, "Removed from queue.");
        if (job.patch() != null) setPatchStatus(job.patch(), "Patch build cancelled.");
        else results.put(job.target().titleId, "Build cancelled.");
    }

    private static final class PatchBuildRefused extends IOException {
        PatchBuildRefused(String message) { super(message); }
    }

    static boolean building(String id) { return id.equals(activeTitle); }
    static boolean queued(String id) { return queue.containsKey(id); }
    static String status(String id) {
        if (!building(id)) return results.getOrDefault(id, "");
        return pausedAtCheckpoint ? "Build paused." : pauseRequested ? "Pausing after current work." : state;
    }
    static boolean pauseRequested(String id) { return building(id) && pauseRequested; }
    static boolean canPause(String id) {
        AndroidBuildService service = instance;
        return building(id) && !cancelled && service != null && service.stage != Stage.INSTALL;
    }

    static boolean togglePause(String id) {
        synchronized (pauseLock) {
            if (!canPause(id)) return false;
            boolean next = !pauseRequested;
            try {
                if (pauseMarker != null) {
                    if (next) Files.write(pauseMarker, new byte[0]);
                    else Files.deleteIfExists(pauseMarker);
                }
            } catch (IOException failure) {
                android.util.Log.w("VitaNativeBuild", "Could not change build pause state", failure);
                return false;
            }
            pauseRequested = next;
            if (!next) pausedAtCheckpoint = false;
            pauseLock.notifyAll();
        }
        AndroidBuildService service = instance;
        if (service != null) service.notifications.notify(NOTIFICATION, service.notification(status(id)));
        return true;
    }

    private void waitForResume() throws IOException, InterruptedException {
        synchronized (pauseLock) {
            while (pauseRequested && !cancelled) {
                pausedAtCheckpoint = true;
                notifications.notify(NOTIFICATION, notification("Build paused."));
                pauseLock.wait();
            }
            pausedAtCheckpoint = false;
            checkCancelled();
        }
    }
    static BuildAttempt diagnostic(String id) { return diagnostics.get(id); }
    static String timingReport(String id) { return timingReports.getOrDefault(id, ""); }
    static void clearResult(String id) {
        results.remove(id);
        diagnostics.remove(id);
        timingReports.remove(id);
    }
    static int pendingCount() { return queue.size() + (running ? 1 : 0); }

    /** Read-only display snapshot. Call on the main thread, like other queue operations. */
    static java.util.List<Game> pendingLibraryGames() {
        var games = new java.util.ArrayList<Game>();
        if (activeLibraryGame != null) games.add(activeLibraryGame);
        for (Job job : queue.values()) {
            HostedBuild target = job.target();
            games.add(new Game(target.titleId, target.gameName, target.gameVersion));
        }
        return java.util.List.copyOf(games);
    }

    /** Read-only display summary, also called on the main thread. */
    static String queueSummary() {
        int waiting = queue.size();
        String queued = waiting == 1 ? "1 build queued" : waiting + " builds queued";
        if (running) {
            String current = pausedAtCheckpoint ? "Build paused" : pauseRequested ? "Build pausing" : "1 build active";
            return waiting == 0 ? current : current + " · " + queued;
        }
        if (waiting == 0) return "No builds queued";
        AndroidBuildService service = instance;
        String reason = service == null ? null : service.startRestriction();
        return reason == null ? queued : queued + " · " + reason;
    }

    // Queue mutations and service callbacks share Android's main thread.
    static void showQueue(android.app.Activity activity) {
        showQueue(activity, () -> {});
    }

    static void showQueue(android.app.Activity activity, Runnable onDismiss) {
        BuildQueueDialog.show(activity, onDismiss);
    }

    static void moveWaiting(String id, boolean next) {
        Job job = queue.remove(id);
        if (job == null) return;
        if (next) {
            var rest = new LinkedHashMap<>(queue);
            queue.clear();
            queue.put(id, job);
            queue.putAll(rest);
        } else queue.put(id, job);
        scheduleChanged();
    }

    private static BuildQueueRecovery recovery(android.content.Context context) {
        return new BuildQueueRecovery(context.getFilesDir().toPath());
    }

    private void remember(Job job, BuildQueueRecovery.Stage stage) {
        var kind = job.patch() != null ? BuildQueueRecovery.Kind.PATCH
                : job.updatePackage() != null ? BuildQueueRecovery.Kind.UPDATE : BuildQueueRecovery.Kind.GAME;
        try { recovery(this).put(new BuildQueueRecovery.Entry(job.target().titleId, kind, stage)); }
        catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("VitaNativeBuild", "Build queue recovery hint unavailable");
        }
    }

    private static void forget(android.content.Context context, String title) {
        try { recovery(context).remove(title); }
        catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("VitaNativeBuild", "Build queue recovery hint could not be cleared");
        }
    }

    static void showInterrupted(android.app.Activity activity) {
        java.util.List<BuildQueueRecovery.Entry> entries;
        try {
            entries = recovery(activity).entries().stream()
                    .filter(entry -> !building(entry.title()) && !queued(entry.title()))
                    .collect(java.util.stream.Collectors.toList());
        } catch (IOException | RuntimeException unavailable) {
            new android.app.AlertDialog.Builder(activity).setTitle("Interrupted builds")
                    .setMessage("Build recovery history is unavailable.")
                    .setPositiveButton("Close", null).show();
            return;
        }
        var dialog = new android.app.AlertDialog.Builder(activity).setTitle("Interrupted builds")
                .setNegativeButton("Close", null);
        if (entries.isEmpty()) dialog.setMessage("No interrupted builds to review. Nothing is resumed automatically.");
        else dialog.setItems(entries.stream().map(e -> e.title() + " - " + switch (e.kind()) {
            case GAME -> "Game build";
            case UPDATE -> "Game update";
            case PATCH -> "Patch build";
        } + (e.stage() == BuildQueueRecovery.Stage.WAITING ? " (was waiting)" : " (was building)"))
                .toArray(String[]::new), (d, index) -> {
            var e = entries.get(index);
            String instructions = switch (e.kind()) {
                case GAME -> "Open the normal build checklist and select or verify the source before building again.";
                case UPDATE -> "Open this game's update tools and choose the update again. No update was retained for replay.";
                case PATCH -> "Open this game's patch tools and review the current patch selections before building again.";
            };
            var review = new android.app.AlertDialog.Builder(activity).setTitle(e.title()).setMessage(instructions)
                    .setNegativeButton("Back", (choice, which) -> showInterrupted(activity))
                    .setNeutralButton("Dismiss reminder", (choice, which) -> {
                        if (!building(e.title()) && !queued(e.title())) forget(activity, e.title());
                        showInterrupted(activity);
                    });
            if (e.kind() == BuildQueueRecovery.Kind.GAME) review.setPositiveButton("Open build checklist",
                    (choice, which) -> activity.startActivity(new Intent(activity, AndroidBuildActivity.class)
                            .putExtra("title_id", e.title())));
            review.show();
        });
        dialog.show();
    }

    static void requestCancel(String id) {
        if (building(id)) {
            if (instance != null) forget(instance, id);
            stopActive(true);
        } else {
            Job job = queue.remove(id);
            if (job != null) {
                cancelledQueue(job);
                if (instance != null) { forget(instance, id); instance.startNext(); }
            }
        }
    }

    private static void stopActive(boolean requestedByUser) {
        if (requestedByUser) userCancelled = true;
        cancelled = true;
        synchronized (pauseLock) { pauseLock.notifyAll(); }
        stopProcess();
    }

    static void scheduleChanged() {
        if (instance != null) instance.startNext();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Game builds",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification(running ? state : "Checking build queue…"));
        if (BATCH_ACTION.equals(intent.getAction())) {
            BatchRequest request = pendingBatch;
            if (request != null && request.token().equals(intent.getStringExtra("batch_token"))) {
                pendingBatch = null;
                var hints = new java.util.ArrayList<BuildQueueRecovery.Entry>();
                for (BatchItem item : request.items()) {
                    Game game = item.game();
                    HostedBuild target = new HostedBuild(this, game.titleId(), game.name(), game.version());
                    if (target.ready() || building(target.titleId) || queued(target.titleId)) continue;
                    if (target.canBuild()) {
                        enqueueStock(target, item.source(), null, null);
                        hints.add(new BuildQueueRecovery.Entry(target.titleId, BuildQueueRecovery.Kind.GAME,
                                BuildQueueRecovery.Stage.WAITING));
                    }
                }
                try { recovery(this).putAll(hints); }
                catch (IOException | RuntimeException unavailable) {
                    android.util.Log.w("VitaNativeBuild", "Batch recovery hints unavailable");
                }
            }
            startNext();
            return START_NOT_STICKY;
        }
        HostedBuild target = new HostedBuild(this, intent.getStringExtra("title_id"),
                intent.getStringExtra("game_name"), intent.getStringExtra("game_version"));
        String selection = intent.getStringExtra("patch_selection");
        if (selection != null) {
            String profile = intent.getStringExtra("patch_profile");
            if (selection.matches("[a-f0-9]{64}") && profile != null && profile.matches("[a-z0-9-]{1,64}")
                    && HostedBuild.validTitle(intent.getStringExtra("title_id"))) {
                var patch = new PatchJob(target.titleId, profile, selection);
                if (building(target.titleId) || queued(target.titleId)) {
                    if (!patch.equals(activePatch) && (queue.get(target.titleId) == null
                            || !patch.equals(queue.get(target.titleId).patch()))) {
                        setPatchStatus(patch, "Wait for the current build of this title.");
                    }
                } else if (!target.ready() || !target.experimental()) {
                    setPatchStatus(patch, "A ready, generated stock build is required.");
                } else {
                    queue.put(target.titleId, new Job(target, null, null, null,
                            SystemClock.elapsedRealtime(), patch));
                    remember(queue.get(target.titleId), BuildQueueRecovery.Stage.WAITING);
                    setPatchStatus(patch, "Patch build queued.");
                }
            }
            startNext();
            return START_NOT_STICKY;
        }
        if ((!target.ready() || intent.getParcelableExtra("updatePackage") != null)
                && !building(target.titleId) && !queued(target.titleId)) {
            if (target.canBuild()) {
                remember(enqueueStock(target, intent.getParcelableExtra("game"),
                        intent.getParcelableExtra("license"), intent.getParcelableExtra("updatePackage")),
                        BuildQueueRecovery.Stage.WAITING);
            } else {
                diagnostics.remove(target.titleId);
                results.put(target.titleId, "Build failed. This title has no packaged build profile.");
            }
        }
        startNext();
        return START_NOT_STICKY;
    }

    private Job enqueueStock(HostedBuild target, Uri game, Uri license, Uri update) {
        var job = new Job(target, game, license, update, SystemClock.elapsedRealtime(), null);
        recentQueueResults.remove(target.titleId);
        queue.put(target.titleId, job);
        results.put(target.titleId, "Queued.");
        return job;
    }

    // Queue transitions run on the service's main thread. A single worker owns the active title and hands completion back here.
    private void startNext() {
        if (running) return;
        main.removeCallbacks(advance);
        var next = queue.values().iterator();
        if (!next.hasNext()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        Job job = next.next();
        HostedBuild target = job.target();
        String restriction = startRestriction();
        if (restriction != null) {
            String wait = getString(R.string.build_queued) + " · " + restriction;
            if (job.patch() != null) setPatchStatus(job.patch(), wait);
            else results.put(target.titleId, wait);
            notificationTitle = "Waiting to build " + target.gameName;
            notifications.notify(NOTIFICATION, notification(wait));
            main.postDelayed(advance, 30000);
            return;
        }
        next.remove();
        remember(job, BuildQueueRecovery.Stage.ACTIVE);
        synchronized (pauseLock) {
            pauseRequested = false;
            pausedAtCheckpoint = false;
            pauseMarker = null;
        }
        activeTitle = target.titleId;
        activeLibraryGame = new Game(target.titleId, target.gameName, target.gameVersion);
        activeKind = kind(job);
        recentQueueResults.remove(target.titleId);
        activePatch = job.patch();
        running = true;
        cancelled = false;
        userCancelled = false;
        if (job.patch() == null) {
            diagnostics.remove(target.titleId);
            timingReports.remove(target.titleId);
        }
        progress = -1;
        startedAt = SystemClock.elapsedRealtime();
        stageStartedAt = startedAt;
        stage = null;
        lastCopyUpdate = 0;
        state = "Preparing the build…";
        notificationTitle = job.patch() == null ? "Building " + target.gameName
                : "Building patches for " + target.gameName;
        notifications.notify(NOTIFICATION, notification(state));
        BuildTimings timing = new BuildTimings(job.queuedAt(), startedAt);
        new Thread(() -> {
            PowerManager.WakeLock wakeLock = null;
            BuildAttempt.Outcome outcome = BuildAttempt.Outcome.INTERRUPTED;
            BuildFeedback.Cause cause = BuildFeedback.Cause.INTERRUPTED;
            int exit = 0;
            boolean cached = false;
            attempt = job.patch() == null ? BuildAttemptStore.start(this, target.titleId)
                    : new BuildAttempt(java.util.UUID.randomUUID().toString(), android.os.Process.myPid(),
                            System.currentTimeMillis(), 0, BuildAttempt.Outcome.RUNNING, BuildFeedback.Cause.UNKNOWN, 0);
            try {
                wakeLock = getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VitaNative:GameBuild");
                wakeLock.acquire(45 * 60 * 1000L);
                checkCancelled();
                if (job.patch() == null) {
                    build(target, job.game(), job.license(), job.updatePackage(), timing);
                    state = "Build complete.";
                } else {
                    cached = buildPatch(target, job.patch(), timing);
                    state = cached ? "Exact patch build already verified; reused without compiling."
                            : "Separate patch build completed. Stock Play is unchanged.";
                }
                progress = 1000;
                outcome = BuildAttempt.Outcome.SUCCESS;
                cause = BuildFeedback.Cause.UNKNOWN;
            } catch (Exception | LinkageError failure) {
                if (cancelled) {
                    outcome = userCancelled ? BuildAttempt.Outcome.CANCELLED : BuildAttempt.Outcome.INTERRUPTED;
                    state = userCancelled ? "Build cancelled." : "Build interrupted.";
                } else {
                    outcome = BuildAttempt.Outcome.FAILED;
                    android.util.Log.e("VitaNativeBuild", "Game build failed", failure);
                    if (failure instanceof ToolExit tool) {
                        cause = BuildFeedback.Cause.TOOL_EXIT;
                        exit = tool.code;
                    } else {
                        cause = failure instanceof SecurityException
                                ? BuildFeedback.Cause.ACCESS : BuildFeedback.classify(failure.getMessage());
                    }
                    state = job.patch() == null ? "Build failed. " + BuildFeedback.detail(cause, attempt.step(), exit)
                            : BuildFeedback.patchFailure(attempt.step(), cause, exit,
                                    failure instanceof PatchBuildRefused ? failure.getMessage() : null);
                }
            } finally {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                BuildAttempt completed = attempt.finish(outcome, cause, exit);
                if (job.patch() == null) BuildAttemptStore.write(this, target.titleId, completed);
                attempt = null;
                String completedState = outcome == BuildAttempt.Outcome.INTERRUPTED ? "Build interrupted." : state;
                long finishedAt = SystemClock.elapsedRealtime();
                if (!timing.readyNoOp()) {
                    android.util.Log.i("VitaBuildTiming",
                            timing.summary(finishedAt, outcome.name().toLowerCase(java.util.Locale.ROOT)));
                }
                String timingReport = job.patch() == null ? timing.shareable(finishedAt, completed) : "";
                boolean reused = cached || timing.readyNoOp();
                main.post(() -> {
                    rememberResult(job, completedState);
                    if (job.patch() != null) setPatchStatus(job.patch(), completedState);
                    else {
                        results.put(target.titleId, completedState);
                        if (!timingReport.isEmpty()) {
                            timingReports.put(target.titleId, timingReport);
                            while (timingReports.size() > 24)
                                timingReports.remove(timingReports.keySet().iterator().next());
                        }
                        if (completed.failed()) diagnostics.put(target.titleId, completed);
                        else diagnostics.remove(target.titleId);
                    }
                    if (completed.outcome() != BuildAttempt.Outcome.INTERRUPTED) forget(this, target.titleId);
                    activePatch = null;
                    activeTitle = "";
                    activeLibraryGame = null;
                    running = false;
                    BuildResultNotifications.post(this, target.titleId, job.patch() != null, completed, reused);
                    scheduleChanged();
                });
            }
        }, "vita-android-build").start();
    }

    // The schedule gates the start of a job and supports windows that cross midnight.
    private String startRestriction() {
        var preferences = getSharedPreferences("build_preferences", MODE_PRIVATE);
        boolean requirePower = preferences.getBoolean("charging", false);
        boolean plugged = false;
        if (requirePower) {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            plugged = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        }
        var now = java.time.LocalTime.now();
        int start = preferences.getInt("start", 23 * 60);
        int end = preferences.getInt("end", 7 * 60);
        var wait = BuildStartWindow.check(requirePower, plugged, preferences.getBoolean("overnight", false),
                now.getHour() * 60 + now.getMinute(), start, end);
        return switch (wait) {
            case NONE -> null;
            case POWER -> getString(R.string.build_wait_power);
            case WINDOW -> getString(R.string.build_wait_window, formatBuildTime(this, start), formatBuildTime(this, end));
            case POWER_AND_WINDOW -> getString(R.string.build_wait_power_and_window,
                    formatBuildTime(this, start), formatBuildTime(this, end));
        };
    }

    static String formatBuildTime(android.content.Context context, int minute) {
        var format = android.text.format.DateFormat.getTimeFormat(context);
        format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date(minute * 60_000L));
    }

    @Override public void onDestroy() {
        main.removeCallbacks(advance);
        if (running) stopActive(false);
        if (instance == this) {
            queue.clear(); // Only redacted hints survive destruction, never the original inputs.
            instance = null;
        }
        super.onDestroy();
    }

    private Notification notification(String message) {
        String title = running ? activeTitle : queue.keySet().stream().findFirst().orElse(HostedBuild.TITLE);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AndroidBuildActivity.class)
                        .putExtra("title_id", title), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setContentTitle(notificationTitle)
                .setContentText(message).setContentIntent(open).setSmallIcon(android.R.drawable.stat_sys_download)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void update(Stage next, String detail, int stepProgress) {
        if (stage != next) {
            stage = next;
            stageStartedAt = SystemClock.elapsedRealtime();
            if (attempt != null) {
                attempt = attempt.stage(next.ordinal() + 1);
                if (activePatch == null) BuildAttemptStore.write(this, activeTitle, attempt);
            }
        }
        state = BuildFeedback.stageText(next.ordinal() + 1)
                + (detail.isEmpty() ? "" : "\n" + detail);
        progress = stepProgress;
        notifications.notify(NOTIFICATION, notification(state));
    }

    private void checkCancelled() throws IOException {
        if (cancelled) throw new IOException("Build cancelled.");
    }

    private static synchronized void stopProcess() {
        if (activeGroup > 1) {
            try {
                Os.kill(-activeGroup, OsConstants.SIGKILL);
            } catch (ErrnoException error) {
                if (error.errno != OsConstants.ESRCH) {
                    android.util.Log.w("VitaNativeBuild", "Could not stop the build process group", error);
                }
            }
        }
        if (activeProcess != null && activeProcess.isAlive()) activeProcess.destroyForcibly();
    }

    /** The request names only a profile, title and a digest; no path or patch bytes come from the Intent. */
    private java.util.List<PatchPlans.Choice> loadPatchSelection(PatchJob request) throws IOException {
        try { return PatchBuildIdentity.selected(this, request.profile(), request.title(), request.selection()); }
        catch (IOException refused) { throw new PatchBuildRefused(refused.getMessage()); }
    }
    private boolean buildPatch(HostedBuild target, PatchJob request, BuildTimings timing) throws Exception {
        timing.mark(BuildTimings.Phase.PREFLIGHT, SystemClock.elapsedRealtime());
        java.nio.channels.FileChannel lock;
        try {
            lock = new HostedSaves(getFilesDir(), target.titleId).openPatchBuildSession();
        } catch (IOException busy) {
            throw new PatchBuildRefused("Close the stock game or finish its recovery, then try again.");
        }
        try (var session = lock) {
            PatchBuildIdentity current;
            try { current = PatchBuildIdentity.read(this, target, request.profile(), request.selection(), this::waitForResume); }
            catch (IOException refused) {
                if (cancelled) throw refused;
                throw new PatchBuildRefused(refused.getMessage());
            }
            String key = current.fingerprint().artifactKey();
            Path root = getFilesDir().toPath().resolve("patch-artifacts").resolve(request.profile()).resolve(target.titleId);
            Path artifact = root.resolve(key);
            try {
                return PatchArtifacts.reuseOrBuild(artifact, key, target.moduleName, this::waitForResume,
                        () -> loadPatchSelection(request),
                        () -> compilePatch(target, request, current.plan(), current.app(), current.eboot(), current.firmware(), root, artifact, key, timing));
            } catch (PatchArtifacts.InvalidCache invalid) {
                if (cancelled) throw invalid;
                throw new PatchBuildRefused("An exact cached patch artifact failed validation; it was not overwritten.");
            }
        }
    }

    private void compilePatch(HostedBuild target, PatchJob request, PatchPlans.Plan plan, Path app, Path eboot,
                              FirmwareArchive firmware, Path root, Path artifact, String key, BuildTimings timing)
            throws Exception {
        if (getFilesDir().getUsableSpace() < BuildPreflight.REQUIRED_SPACE_BYTES)
            throw new PatchBuildRefused("Free at least 2 GB of internal storage.");
        Files.createDirectories(root);
        Path work = Files.createTempDirectory(root, ".patch-build-");
        FreeSpaceCleanup.markWorkspace(this, work);
        try {
            synchronized (pauseLock) {
                pauseMarker = work.resolve("user-paused");
                if (pauseRequested) Files.write(pauseMarker, new byte[0]);
            }
            waitForResume();
            Path firmwareDir = Files.createDirectory(work.resolve("firmware"));
            Path tools = Files.createDirectory(work.resolve("tools"));
            Path bin = Paths.get(getApplicationInfo().nativeLibraryDir);
            Path log = work.resolve("build.log");
            timing.mark(BuildTimings.Phase.FIRMWARE, SystemClock.elapsedRealtime());
            update(Stage.FIRMWARE, "Preparing firmware for the separate patch build", -1);
            firmware.extractTo(firmwareDir);
            timing.mark(BuildTimings.Phase.TOOLKIT, SystemClock.elapsedRealtime());
            update(Stage.FIRMWARE, "Unpacking the Android build tools", -1);
            unpackTools(tools, false);
            timing.mark(BuildTimings.Phase.EXECUTABLES, SystemClock.elapsedRealtime());
            update(Stage.EXECUTABLES, "Staging the verified patch mix without changing stock", -1);
            Path edited = work.resolve("selected-plan.elf");
            PatchPlans.materialize(plan, eboot, edited, this::waitForResume);
            Path overlay = Files.createDirectory(work.resolve("app0-view"));
            // Generic pack discovery prefers app0/eboot.bin.elf to elf/eboot.bin.elf.
            // Both paths must resolve to the verified patched executable, never the stock sidecar.
            try (var entries = Files.newDirectoryStream(app)) {
                for (Path entry : entries) {
                    String name = entry.getFileName().toString();
                    if (!"eboot.bin".equals(name) && !"eboot.bin.elf".equals(name))
                        Files.createSymbolicLink(overlay.resolve(name), entry);
                }
            }
            Files.createSymbolicLink(overlay.resolve("eboot.bin"), edited);
            Files.createSymbolicLink(overlay.resolve("eboot.bin.elf"), edited);
            Path generation = work.resolve("generated");
            timing.mark(BuildTimings.Phase.GUEST_GENERATION, SystemClock.elapsedRealtime());
            update(Stage.ANALYZE, "Generating native sources for the selected patch mix", -1);
            run(tools, work, log, "generate_guest.sh", bin.resolve("libvita_python.so"), tools.resolve("nativ"),
                    tools.resolve("packs"), Paths.get(target.titleId), Paths.get(plan.output()), edited,
                    firmwareDir, generation, overlay);
            waitForResume();
            Path generatedGame = generation.resolve("library/decrypted/" + target.titleId);
            Path verifiedElf = generatedGame.resolve("elf/eboot.bin.elf");
            if (!PatchArtifacts.fileHash(verifiedElf, 128L * 1024 * 1024, this::waitForResume)
                    .equals(plan.output())) throw new PatchBuildRefused("The generated executable did not match the patch plan.");
            Path primary = work.resolve("verify_patch_primary.py");
            try (var input = getAssets().open("build/verify_patch_primary.py")) {
                Files.copy(input, primary);
            }
            run(tools, work, log, "verify_patch_primary.py", bin.resolve("libvita_python.so"), primary,
                    tools.resolve("nativ"), generation, Paths.get(target.titleId));
            Path sources = generatedGame.resolve("recomp");
            for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
            Path module = Files.createDirectory(work.resolve("modules"));
            Path compiler = work.resolve("compile_guest.py");
            try (var input = getAssets().open("build/compile_guest.py")) {
                Files.copy(input, compiler);
            }
            var memory = new ActivityManager.MemoryInfo();
            getSystemService(ActivityManager.class).getMemoryInfo(memory);
            timing.mark(BuildTimings.Phase.PATCH_COMPILE_LINK, SystemClock.elapsedRealtime());
            update(Stage.COMPILE, "Compiling the selected patch mix using the verified object cache", -1);
            // Same compiler and keyed object cache as stock; no reduced validation or thread/memory override.
            run(tools, work, log, "compile_guest.py", bin.resolve("libvita_python.so"), compiler,
                    bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources, bin.resolve("libmain.so"),
                    Paths.get(target.moduleName), module,
                    Paths.get(Integer.toString(Runtime.getRuntime().availableProcessors())),
                    Paths.get(Long.toString(memory.availMem)), Paths.get("standard"));
            waitForResume();
            timing.mark(BuildTimings.Phase.PACKAGE_IMAGES, SystemClock.elapsedRealtime());
            try (var images = Files.newDirectoryStream(sources, "*.img")) {
                for (Path image : images) Files.copy(image, module.resolve(image.getFileName()));
            }
            Files.copy(sources.resolve("launch.txt"), module.resolve("launch.txt"));
            if (!target.completeModule(module)) throw new IOException("The compiler returned an incomplete build.");
            PatchArtifacts.seal(module, key, target.moduleName, this::waitForResume);
            loadPatchSelection(request);
            synchronized (pauseLock) {
                waitForResume();
                timing.mark(BuildTimings.Phase.VERIFY_PUBLISH, SystemClock.elapsedRealtime());
                update(Stage.INSTALL, "Finishing the separate patch build", -1);
                checkCancelled();
                new PatchPlanStore(getFilesDir().toPath(), request.profile(), request.title())
                        .withSelection(request.selection(), () -> {
                            if (!request.profile().equals(new UserProfiles(this).active().id()))
                                throw new PatchBuildRefused("The selected profile changed. Nothing was installed.");
                            if (!Files.notExists(artifact, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                                throw new PatchBuildRefused("The patch artifact already exists. Nothing was overwritten.");
                            HostedBuild.move(module, artifact);
                        });
            }
        } finally {
            synchronized (pauseLock) { pauseMarker = null; }
            timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
            HostedBuild.remove(work);
        }
    }

    // Use a work directory under the title root so staged artifacts can be moved into place on the same filesystem.
    private void build(HostedBuild target, Uri game, Uri license, Uri updatePackage, BuildTimings timing) throws Exception {
        timing.mark(BuildTimings.Phase.PREFLIGHT, SystemClock.elapsedRealtime());
        try (var session = new HostedSaves(getFilesDir(), target.titleId).openSession()) {
            try {
                buildLocked(new HostedBuild(this, target.titleId, target.gameName, target.gameVersion),
                        game, license, updatePackage, timing);
            } finally {
                timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
                GameUpdate.recover(target.root);
            }
        }
    }

    private void buildLocked(HostedBuild target, Uri game, Uri license, Uri updatePackage, BuildTimings timing) throws Exception {
        GameDataStorage.recoverMountsLocked(target);
        GameDataStorage.requireAvailable(target);
        FirmwareStore firmware = new FirmwareStore(this);
        if (!target.canBuild() || !firmware.ready()) throw new IOException("Set up firmware before building.");
        if (target.ready() && updatePackage == null) {
            timing.skipReady();
            return;
        }
        boolean imported = target.hasData();
        boolean upgrade = imported && updatePackage != null;
        if (updatePackage != null) {
            if (!HostedBuild.experimentalEnabled(this) || !supportsGameLicense(this))
                throw new IOException("This builder lacks update support.");
            target = new HostedBuild(this, target.titleId, target.gameName, target.gameVersion, true);
        }
        if (!imported && game == null) throw new IOException("Choose the " + target.gameName + " game files.");
        LibraryFiles inputs = new LibraryFiles(this);
        boolean folderInput = !imported && inputs.buildFolder(game);
        boolean canPrepareSelf = supportsGameLicense(this);
        if (getFilesDir().getUsableSpace() < BuildPreflight.REQUIRED_SPACE_BYTES) {
            throw new IOException("Free up at least 2 GB of internal storage.");
        }
        Files.createDirectories(target.root);
        // A child compiler can outlive a killed service. Unverified work from an
        // earlier attempt is left for the explicit, boot-verified Free Space action.
        Path work = Files.createTempDirectory(target.root, ".build-");
        FreeSpaceCleanup.markWorkspace(this, work);
        Path log = target.root.resolve("build.log");
        Files.deleteIfExists(log);
        Path bin = new java.io.File(getApplicationInfo().nativeLibraryDir).toPath();
        Path gameStage = null;
        try {
            synchronized (pauseLock) {
                pauseMarker = work.resolve("user-paused");
                if (pauseRequested) Files.write(pauseMarker, new byte[0]);
            }
            waitForResume();
            VitaExecutable folderExecutable = folderInput ? inputs.checkBuildFolder(game, target.titleId, canPrepareSelf) : null;
            Path tools = Files.createDirectory(work.resolve("tools"));
            Path firmwareDir = Files.createDirectory(work.resolve("firmware"));
            timing.mark(BuildTimings.Phase.FIRMWARE, SystemClock.elapsedRealtime());
            update(Stage.FIRMWARE, "Verifying the selected firmware", -1);
            checkCancelled();
            firmware.read().extractTo(firmwareDir);
            timing.mark(BuildTimings.Phase.TOOLKIT, SystemClock.elapsedRealtime());
            update(Stage.FIRMWARE, "Unpacking the Android build tools", -1);
            boolean cacheStock = updatePackage == null && target.usesStockGenerationCache();
            byte[] toolkitHash = unpackTools(tools, cacheStock);
            timing.mark(upgrade ? BuildTimings.Phase.GAME_UPDATE
                    : imported ? BuildTimings.Phase.GAME_REUSE : BuildTimings.Phase.GAME_COPY,
                    SystemClock.elapsedRealtime());
            update(Stage.GAME, upgrade ? "Staging installed game for update" :
                    imported ? "Using the existing game copy" : "Copying the selected game", -1);
            GameUpdate transaction = upgrade ? GameUpdate.begin(target.root) : null;
            if (!imported) gameStage = GameDataStorage.stageApp(this, target.titleId, work);
            Path app0 = upgrade ? transaction.copy(this::copiedBytes) : imported ? target.fs.resolve("app0") : gameStage;
            checkCancelled();
            if (!imported) {
                if (folderInput) {
                    inputs.copyTree(game, app0, target.dataLimit(app0), this::copiedBytes);
                } else {
                    try (var stream = new java.io.BufferedInputStream(inputs.input(game))) {
                        stream.mark(4);
                        boolean pkg = java.util.Arrays.equals(StreamReads.read(stream, 4), new byte[]{127, 'P', 'K', 'G'});
                        stream.reset();
                        if (pkg) {
                            if (!canPrepareSelf) throw new IOException("This builder lacks PKG support.");
                            Path archive = work.resolve("input.pkg");
                            long limit = target.dataLimit(app0);
                            long budget = work.toFile().getUsableSpace() - 512L * 1024 * 1024;
                            try (var out = Files.newOutputStream(archive)) {
                                byte[] buffer = new byte[262144];
                                long total = 0;
                                for (int n; (n = stream.read(buffer)) >= 0;) {
                                    checkCancelled();
                                    total += n;
                                    if (total > budget) throw new IOException("Free internal space for the temporary PKG copy.");
                                    out.write(buffer, 0, n);
                                    copiedBytes(total);
                                }
                            }
                            update(Stage.GAME, "Extracting the game package", -1);
                            run(tools, work, log, "prepare_game.sh", bin.resolve("libvita_python.so"), tools,
                                    app0, new java.io.File(target.titleId).toPath(), archive,
                                    new java.io.File(Long.toString(limit)).toPath());
                            Files.delete(archive);
                        } else {
                            VitaDump.extract(stream, app0, target.titleId,
                            target.experimental() ? null : target.dataId(), target.dataLimit(app0), this::copiedBytes);
                        }
                    }
                    if (target.experimental()) {
                        Path metadata = app0.resolve("sce_sys/param.sfo");
                        try (var input = Files.newInputStream(metadata)) {
                            if (!target.titleId.equals(LibraryFiles.readSfoTitleId(StreamReads.read(input, 128 * 1024)))) {
                                throw new IOException("The selected archive is for a different title. Choose " + target.titleId + ".");
                            }
                        }
                    }
                }
            }
            checkCancelled();
            if (!imported && !canPrepareSelf && Files.isDirectory(app0.resolve("sce_pfs"))) {
                throw new IOException(getString(R.string.build_game_pfs));
            }
            timing.mark(BuildTimings.Phase.EXECUTABLES, SystemClock.elapsedRealtime());
            update(Stage.EXECUTABLES, "Checking decrypted executables and available licenses", -1);
            checkCancelled();
            if ((!imported || upgrade) && canPrepareSelf) {
                Path licenseFile = work.resolve("game-license");
                Path sfo = app0.resolve("sce_sys/param.sfo");
                if (license == null && Files.isRegularFile(sfo)
                        && !Files.isRegularFile(app0.resolve("sce_sys/package/work.bin"))) {
                    try (var metadata = Files.newInputStream(sfo)) {
                        license = new LibraryFiles(this).vita3kLicense(StreamReads.read(metadata, 128 * 1024), target.titleId);
                    }
                    if (license != null) Files.write(log, "Using the linked Vita3K base-game license.\n".getBytes(StandardCharsets.UTF_8),
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                }
                if (license != null) {
                    try (var input = open(license)) {
                        byte[] bytes = StreamReads.read(input, 8193);
                        if (bytes.length > 8192) throw new IOException("The selected game license is too large.");
                        Files.write(licenseFile, bytes);
                    }
                }
                if (updatePackage != null) {
                    update(Stage.GAME, "Staging game update", -1);
                    Path archive = work.resolve("update.pkg");
                    try (var in = open(updatePackage); var out = Files.newOutputStream(archive)) {
                        long remaining = work.toFile().getUsableSpace() - 512L * 1024 * 1024;
                        byte[] buffer = new byte[262144];
                        for (int n; (n = in.read(buffer)) >= 0;) {
                            checkCancelled();
                            if ((remaining -= n) < 0) throw new IOException("Free space for the update package.");
                            out.write(buffer, 0, n);
                        }
                    }
                    run(tools, work, log, "prepare_game.sh", bin.resolve("libvita_python.so"), tools,
                            app0, Paths.get(target.titleId), licenseFile, Paths.get("--update"), archive);
                    Files.delete(archive);
                } else run(tools, work, log, "prepare_game.sh", bin.resolve("libvita_python.so"), tools,
                        app0, new java.io.File(target.titleId).toPath(), licenseFile);
                Files.deleteIfExists(licenseFile);
            }
            if (folderExecutable == VitaExecutable.PLAIN_SELF) {
                // Unwrap only into private work. Then add the validated sidecar
                // to our own new game copy, never to the linked Vita3K source.
                Path decoded = work.resolve("decoded-vita3k.elf");
                PlainVitaSelf.extract(app0.resolve("eboot.bin"), decoded, this::checkCancelled);
                checkCancelled();
                Files.copy(decoded, app0.resolve("eboot.bin.elf"));
                Files.delete(decoded);
            }
            Path eboot = VitaExecutable.requireElf(this, app0);
            String buildIdentity = BuildArchiveIdentity.current(app0, eboot, bin.resolve("libmain.so"), target.titleId);
            Path generation = work.resolve("generated");
            timing.mark(BuildTimings.Phase.GUEST_GENERATION, SystemClock.elapsedRealtime());
            update(Stage.ANALYZE, "Preparing the game profile and discovering functions", -1);
            String expectedHash = target.expectedEbootSha256.isEmpty() ? "any" : target.expectedEbootSha256;
            var generatorArgs = new java.util.ArrayList<>(java.util.List.of(bin.resolve("libvita_python.so"),
                    tools.resolve("nativ"), tools.resolve("packs"), new java.io.File(target.titleId).toPath(),
                    new java.io.File(expectedHash).toPath(), eboot, firmwareDir, generation));
            if (target.experimental()) generatorArgs.add(app0);
            Path sources = generation.resolve("library/decrypted/" + target.titleId + "/recomp");
            var cache = new GuestGenerationCache(getCacheDir().toPath().resolve("guest-generation"));
            byte[] generationKey = null;
            if (cacheStock) {
                try {
                    // Do not reuse sources for an executable on user-editable external storage.
                    if (eboot.toRealPath().startsWith(getFilesDir().toPath().toRealPath())) {
                        generationKey = GuestGenerationCache.key(target.titleId, expectedHash,
                                android.os.Build.FINGERPRINT, toolkitHash, bin.resolve("libvita_python.so"),
                                eboot, firmwareDir, this::waitForResume);
                    }
                } catch (IOException unavailable) {
                    // Optional: a missing identity or unreadable cache never blocks generation.
                }
            }
            waitForResume();
            boolean restored = false;
            if (generationKey != null) {
                Files.createDirectories(sources.getParent());
                restored = cache.restore(generationKey, sources, this::waitForResume);
                timing.generationCache(restored);
            }
            if (restored) {
                update(Stage.TRANSLATE, "Reusing verified native sources", -1);
            } else {
                run(tools, work, log, "generate_guest.sh", generatorArgs.toArray(new Path[0]));
                if (generationKey != null) cache.store(generationKey, sources, this::waitForResume);
            }
            waitForResume();
            timing.mark(BuildTimings.Phase.COMPILER_SETUP, SystemClock.elapsedRealtime());
            for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
            Path module = Files.createDirectory(work.resolve("modules"));
            Path compiler = work.resolve("compile_guest.py");
            try (var input = getAssets().open("build/compile_guest.py")) {
                Files.copy(input, compiler);
            }
            var memory = new ActivityManager.MemoryInfo();
            getSystemService(ActivityManager.class).getMemoryInfo(memory);
            int cpus = Runtime.getRuntime().availableProcessors();
            var graphics = new UserProfiles(this).settings();
            int linkMode = graphics.getInt("game." + target.titleId + ".guest_lto", graphics.getInt("guest_lto", 1));
            Path optimization = Paths.get(linkMode == 2 ? "thin" : "standard");
            prepareLayout(sources, target.titleId);
            timing.mark(BuildTimings.Phase.STOCK_COMPILE_LINK, SystemClock.elapsedRealtime());
            update(Stage.COMPILE, "Preparing the native compiler", -1);
            run(tools, work, log, "compile_guest.py", timing, bin.resolve("libvita_python.so"), compiler,
                    bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources, bin.resolve("libmain.so"),
                    Paths.get(target.moduleName), module, Paths.get(Integer.toString(cpus)),
                    Paths.get(Long.toString(memory.availMem)), optimization);
            timing.mark(BuildTimings.Phase.PACKAGE_IMAGES, SystemClock.elapsedRealtime());
            checkCancelled();
            if (target.experimental()) {
                try (var images = Files.newDirectoryStream(sources, "*.img")) {
                    for (Path image : images) Files.copy(image, module.resolve(image.getFileName()));
                }
                Files.copy(sources.resolve("launch.txt"), module.resolve("launch.txt"));
            } else {
                for (String image : HostedBuild.IMAGES) Files.copy(sources.resolve(image), module.resolve(image));
            }
            timing.mark(BuildTimings.Phase.VARIANTS, SystemClock.elapsedRealtime());
            buildVariants(target, app0, eboot, firmwareDir, generatorArgs, tools, work, log, module, bin, compiler,
                    cpus, memory.availMem, optimization);
            checkCancelled();
            Path shaders = work.resolve("shaders.bin");
            int mode = graphics.getInt("game." + target.titleId + ".shader_build", graphics.getInt("shader_build", 2));
            if (mode != 1) {
                timing.mark(BuildTimings.Phase.SHADERS, SystemClock.elapsedRealtime());
                update(Stage.LINK, "Preparing textures and SPIR-V shaders", -1);
                try {
                    Path shaderTool = work.resolve("precompile_shaders.py");
                    try (var input = getAssets().open("build/precompile_shaders.py")) {
                        Files.copy(input, shaderTool);
                    }
                    run(tools, work, log, "precompile_shaders.py", bin.resolve("libvita_python.so"), shaderTool,
                            bin.resolve("libmain.so"), app0, shaders, Paths.get(mode == 3 ? "maximum" : "balanced"));
                } catch (IOException unavailable) {
                    checkCancelled();
                    android.util.Log.w("VitaShaders", "Using runtime shader translation", unavailable);
                }
            }
            synchronized (pauseLock) {
                waitForResume();
                // Publication is transactional and is not a pause point once started.
                timing.mark(BuildTimings.Phase.VERIFY_PUBLISH, SystemClock.elapsedRealtime());
                update(Stage.INSTALL, "Verifying and installing the title’s build", -1);
            }
            // The loader needs both the compiled guest and its generated memory images.
            if (!target.completeModule(module)) throw new IOException("The compiler returned an incomplete build.");
            Files.write(module.resolve(BuildArchiveIdentity.MARKER), (buildIdentity + "\n").getBytes(StandardCharsets.US_ASCII));
            Files.createDirectories(target.fs);
            if (upgrade) {
                Path stamp = work.resolve("app0.id");
                Files.write(stamp, (target.dataId() + "\n").getBytes(StandardCharsets.UTF_8));
                checkCancelled();
                transaction.install(module, stamp);
                new VitaNativeStorage(this).syncBuildLocked(target);
                ShaderCache.publish(this, target.titleId, shaders);
                return;
            }
            HostedBuild destination = target;
            Path stagedData = app0;
            HostedBuild.publishUnreadyModules(module, target.modules, work.resolve("previous-modules"),
                    this::checkCancelled, () -> {
                if (imported) return;
                Path stamp = work.resolve("app0.id");
                Files.write(stamp, (destination.dataId() + "\n").getBytes(StandardCharsets.UTF_8));
                GameDataStorage.installApp(this, destination.titleId, stagedData);
                Files.move(stamp, destination.fs.resolve("app0.id"), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            });
            new VitaNativeStorage(this).syncBuildLocked(target);
            ShaderCache.publish(this, target.titleId, shaders);
        } catch (Exception failure) {
            try (var writer = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
                writer.write(cancelled ? "Build cancelled." : failure.toString());
                writer.newLine();
            } catch (IOException loggingFailed) {
                failure.addSuppressed(loggingFailed);
            }
            throw failure;
        } finally {
            timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
            synchronized (pauseLock) { pauseMarker = null; }
            if (gameStage != null) HostedBuild.remove(gameStage);
            HostedBuild.remove(work);
        }
    }

    private void buildVariants(HostedBuild target, Path app0, Path eboot, Path firmware, java.util.List<Path> stockArgs,
                               Path tools, Path work, Path log, Path module, Path bin, Path compiler,
                               int cpus, long memory, Path optimization) throws IOException {
        try {
            for (GamePatches.Patch patch : GamePatches.matching(this, target, app0, firmware)) {
                Path variant = Files.createDirectory(work.resolve(patch.id()));
                try {
                    update(Stage.ANALYZE, "Downloading and verifying the " + patch.fps() + " FPS patch", -1);
                    Path executable = GamePatches.apply(patch, eboot, variant.resolve("patched.elf"));
                    appendPatchLog(log, "Verified " + patch.id() + " (" + patch.payloadHash() + ")");
                    Path generated = variant.resolve("generated");
                    var args = new java.util.ArrayList<>(stockArgs);
                    args.set(4, new java.io.File("any").toPath());  // Both executable hashes were verified.
                    args.set(5, executable);
                    args.set(7, generated);
                    run(tools, work, log, "generate_guest.sh", args.toArray(new Path[0]));
                    checkCancelled();
                    Path sources = generated.resolve("library/decrypted/" + target.titleId + "/recomp");
                    for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
                    Path output = Files.createDirectory(variant.resolve("modules"));
                    prepareLayout(sources, target.titleId);
                    update(Stage.COMPILE, "Compiling the " + patch.fps() + " FPS variant", -1);
                    run(tools, work, log, "compile_guest.py", bin.resolve("libvita_python.so"), compiler,
                            bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources, bin.resolve("libmain.so"),
                            new java.io.File(target.moduleName).toPath(), output,
                            new java.io.File(Integer.toString(cpus)).toPath(), new java.io.File(Long.toString(memory)).toPath(),
                            optimization);
                    checkCancelled();
                    String prefix = patch.prefix();
                    try (var images = Files.newDirectoryStream(sources, "*.img")) {
                        for (Path image : images) Files.copy(image, module.resolve(prefix + image.getFileName()));
                    }
                    String launch = new String(Files.readAllBytes(sources.resolve("launch.txt")), StandardCharsets.UTF_8);
                    Files.write(module.resolve(prefix + "launch.txt"),
                            launch.replace("$FILES/", "$FILES/" + prefix).getBytes(StandardCharsets.UTF_8));
                    Files.copy(output.resolve(target.moduleName), module.resolve(prefix + target.moduleName));
                    Files.write(module.resolve(prefix + "revision.txt"), patch.revision().getBytes(StandardCharsets.US_ASCII));
                } catch (Exception unavailable) {
                    try (var files = Files.newDirectoryStream(module, patch.prefix() + "*")) {
                        for (Path file : files) Files.delete(file);
                    }
                    appendPatchLog(log, "Skipped " + patch.id() + ": " + unavailable);
                } finally {
                    HostedBuild.remove(variant);
                }
                if (cancelled) return;
            }
        } catch (IOException unavailable) {
            appendPatchLog(log, "Optional game patch unavailable: " + unavailable);
        }
    }

    private void prepareLayout(Path sources, String title) throws IOException {
        var graphics = new UserProfiles(this).settings();
        int layout = graphics.getInt("game." + title + ".guest_profile", graphics.getInt("guest_profile", 1));
        if (layout == 2) Files.createFile(sources.resolve("train"));
        if (layout == 3) {
            Path profile = ShaderCache.profile(this, title);
            if (ShaderCache.isTrainingProfile(profile))
                Files.copy(profile, sources.resolve("layout.bin"));
            else android.util.Log.i("VitaBuild", "No training data available for layout");
        }
    }

    private void appendPatchLog(Path log, String message) throws IOException {
        Files.write(log, (message + "\n").getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
    }

    private void copiedBytes(long bytes) {
        try {
            checkCancelled();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastCopyUpdate >= 1000) {
            lastCopyUpdate = now;
            update(Stage.GAME, android.text.format.Formatter.formatShortFileSize(this, bytes) + " copied", -1);
        }
    }

    private void run(Path tools, Path work, Path log, String script, Path... arguments)
            throws IOException, InterruptedException {
        run(tools, work, log, script, null, arguments);
    }

    private void run(Path tools, Path work, Path log, String script, BuildTimings primaryTiming, Path... arguments)
            throws IOException, InterruptedException {
        var words = new java.util.ArrayList<String>();
        // Register the isolated process group before letting it spawn workers,
        // so Cancel build stops the compiler and every child it started.
        words.addAll(java.util.List.of("/system/bin/setsid", "/system/bin/sh", "-c",
                "printf 'VITA_GROUP %s\\n' \"$$\"; IFS= read -r permit && [ \"$permit\" = start ] && exec \"$@\"",
                "vita-build"));
        int firstArgument = 0;
        if (script.endsWith(".py")) {
            words.add(arguments[0].toString());
            words.addAll(java.util.List.of("-B", "-u"));
            firstArgument = 1;
        } else {
            words.add("/system/bin/sh");
            words.add(tools.resolve(script).toString());
        }
        for (int i = firstArgument; i < arguments.length; i++) words.add(arguments[i].toString());
        ProcessBuilder command = new ProcessBuilder(words).directory(work.toFile()).redirectErrorStream(true);
        command.environment().put("PYTHONHOME", tools.resolve("python").toString());
        command.environment().put("PYTHONPATH", tools.resolve("bindings").toString());
        command.environment().put("PYTHONUNBUFFERED", "1");
        command.environment().put("LD_LIBRARY_PATH", tools.resolve("python/lib").toString());
        if (script.equals("precompile_shaders.py")) {
            command.environment().put("LD_LIBRARY_PATH", getApplicationInfo().nativeLibraryDir
                    + ":" + tools.resolve("python/lib"));
        }
        command.environment().put("ZIG_LIB_DIR", tools.resolve("zig-lib").toString());
        command.environment().put("ZIG_GLOBAL_CACHE_DIR", work.resolve("zig-cache").toString());
        command.environment().put("ZIG_LOCAL_CACHE_DIR", work.resolve("zig-local").toString());
        command.environment().put("TMPDIR", work.toString());
        command.environment().remove("VITA_BUILD_PAUSE_FILE");
        command.environment().remove("VITA_QA_COLD_PROFILE");
        command.environment().remove("VITA_QA_PEAK_MEMORY");
        if (script.equals("compile_guest.py")) {
            command.environment().put("VITA_BUILD_PAUSE_FILE", work.resolve("user-paused").toString());
            command.environment().put("VITA_OBJECT_CACHE",
                    getCacheDir().toPath().resolve("guest-objects").toString());
            command.environment().put("VITA_OBJECT_CACHE_LOCK",
                    getCacheDir().toPath().resolve(FreeSpaceFiles.OBJECT_LOCK).toString());
            command.environment().remove("VITA_QA_WORKER_CAP");

            if ("dev.vitanative.perfqa".equals(getPackageName())
                    && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                try (var cap = Files.newInputStream(getFilesDir().toPath().resolve("qa-worker-cap"))) {
                    int value = cap.read();
                    if ((value == '2' || value == '3') && cap.read() == -1) {
                        command.environment().put("VITA_QA_WORKER_CAP", Character.toString((char) value));
                    }
                } catch (IOException ignored) {
                    // No in-app option; absent, unreadable or invalid fixture leaves production behavior intact.
                }
            }
            if ("dev.vitanative.coldqa".equals(getPackageName())
                    && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                try (var profile = Files.newInputStream(getFilesDir().toPath().resolve("qa-cold-profile"))) {
                    if (profile.read() == '1' && profile.read() == -1)
                        command.environment().put("VITA_QA_COLD_PROFILE", "1");
                } catch (IOException ignored) {
                    // Opt-in only, even in the isolated QA app.
                }
                if (command.environment().containsKey("VITA_QA_COLD_PROFILE")) {
                    try (var peak = Files.newInputStream(getFilesDir().toPath().resolve("qa-peak-memory"))) {
                        if (peak.read() == '1' && peak.read() == -1)
                            command.environment().put("VITA_QA_PEAK_MEMORY", "1");
                    } catch (IOException ignored) {
                        // Optional second profiling switch; never used for scheduling.
                    }
                }
            }
        }
        waitForResume();
        Process process = command.start();
        synchronized (AndroidBuildService.class) {
            activeProcess = process;
            if (cancelled) stopProcess();
        }
        int compiled = 0;
        int sourceCount = 0;
        String workers = "";
        boolean finished = false;
        try (var input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                var output = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
            // Wait for the isolated process group before allowing it to spawn tools, so cancellation can reach its compiler workers.
            String group = input.readLine();
            if (group == null || !group.matches("VITA_GROUP [1-9][0-9]{0,9}")) {
                throw new IOException("Could not start an isolated Android build process.");
            }
            synchronized (AndroidBuildService.class) {
                activeGroup = Integer.parseInt(group.substring("VITA_GROUP ".length()));
                checkCancelled();
            }
            checkCancelled();
            try (var permit = process.getOutputStream()) {
                permit.write("start\n".getBytes(StandardCharsets.US_ASCII));
            }
            for (String line; (line = input.readLine()) != null; ) {
                output.write(line);
                output.newLine();
                output.flush();
                if (script.equals("compile_guest.py") && line.startsWith("VN_COMPILE_TIMING ") && line.matches(
                        "VN_COMPILE_TIMING v1 mode=(standard|thin)( [a-z_]+=[a-z0-9]+)+")) {
                    if (primaryTiming != null) primaryTiming.compilerReport(line);
                    android.util.Log.i("VitaBuildTiming", line);
                    continue;  // A successful compiler timing is not an error or progress message.
                }
                if (script.equals("compile_guest.py") && line.startsWith("VN_OBJECT_CACHE ")) {
                    if (primaryTiming != null) primaryTiming.objectCacheReport(line);
                    continue;
                }
                if (command.environment().containsKey("VITA_QA_WORKER_CAP")
                        && line.matches("VN_WORKER_TIMING v1 cpu_slots=[0-9]+ cap=[23] effective=[0-9]+"
                            + " peak=[0-9]+ min_free_mib=[0-9]+ known_free=[01] missing=[0-9]+"
                            + " budget_mib=[0-9]+ reserved_mib=[0-9]+ cap_wait_ms=[0-9]+"
                            + " budget_wait_ms=[0-9]+ live_wait_ms=[0-9]+ both_wait_ms=[0-9]+")) {
                    android.util.Log.i("VitaBuildTiming", line);
                    continue;
                }
                if (script.equals("compile_guest.py") && command.environment().containsKey("VITA_QA_COLD_PROFILE") && (
                        line.matches("VN_COLD_TIMING v1 slots=[0-9]+ peak=[0-9]+ samples=[0-9]+ omitted=[0-9]+"
                            + " min_free_mib=[0-9]+ known_free=[01] missing=[0-9]+ budget_mib=[0-9]+"
                            + " reserved_mib=[0-9]+ occupied_slot_ms=[0-9]+ pending_empty_slot_ms=[0-9]+"
                            + " cap_wait_ms=[0-9]+ budget_wait_ms=[0-9]+ live_wait_ms=[0-9]+ both_wait_ms=[0-9]+"
                            + " drain_wait_ms=[0-9]+ paused_wait_ms=[0-9]+")
                        || line.matches("VN_COLD_OBJECT v1 seq=[0-9]+ source_bucket_kib=[0-9]+"
                            + " reserve_mib=[0-9]+ observed_ms=[0-9]+"))) {
                    android.util.Log.i("VitaBuildTiming", line);
                    continue;
                }
                if (script.equals("compile_guest.py") && command.environment().containsKey("VITA_QA_PEAK_MEMORY")
                        && (line.matches("VN_RSS_TIMING v1 frames=[0-9]+ complete_frames=[0-9]+"
                                + " probe_ms=[0-9]+ peak_complete_rss_kib=[0-9]+")
                            || line.matches("VN_RSS_OBJECT v1 seq=[0-9]+ ticks=[0-9]+ root_ticks=[0-9]+"
                                + " complete_ticks=[0-9]+ root_hwm_kib=[0-9]+ tree_peak_rss_kib=[0-9]+"
                                + " descendants=[0-9]+"))) {
                    if (primaryTiming != null && line.startsWith("VN_RSS_TIMING "))
                        primaryTiming.compilerMemoryReport(line);
                    android.util.Log.i("VitaBuildTiming", line);
                    continue;
                }
                if (script.equals("compile_guest.py")
                        && (line.equals("VITA_BUILD_PAUSED") || line.equals("VITA_BUILD_RESUMED"))) {
                    synchronized (pauseLock) {
                        pausedAtCheckpoint = pauseRequested && line.equals("VITA_BUILD_PAUSED");
                    }
                    notifications.notify(NOTIFICATION, notification(status(activeTitle)));
                    continue;
                }
                if (script.equals("generate_guest.sh") && line.matches("Analyzing PCS[A-I][0-9]{5}")) {
                    update(Stage.ANALYZE, "Reading executable and firmware functions", -1);
                } else if (script.equals("generate_guest.sh") && line.matches("Generating PCS[A-I][0-9]{5} native sources")) {
                    update(Stage.TRANSLATE, "Generating native C and guest memory images", -1);
                } else if (script.equals("precompile_shaders.py") && line.startsWith("Shader scan ")) {
                    update(Stage.LINK, "Translating game shaders · " + line.substring(12), -1);
                } else if (script.equals("compile_guest.py")) {
                    if (line.matches("Compiling [0-9]+ native files")) {
                        sourceCount = Integer.parseInt(line.split(" ")[1]);
                        update(Stage.COMPILE, "0 of " + sourceCount + " files compiled", 0);
                    } else if (line.startsWith("Optimizing linked ARM64")) {
                        update(Stage.LINK, "Optimizing ARM64 functions across files", -1);
                    } else if (line.startsWith("ThinLTO ")) {
                        update(Stage.COMPILE, "Using standard compilation instead of ThinLTO", -1);
                    } else if (line.startsWith("Compiler workers: ")) {
                        workers = line.substring("Compiler workers: ".length());
                        update(Stage.COMPILE, compiled + " of " + sourceCount + " files compiled · " + workers,
                                sourceCount == 0 ? -1 : Math.min(1000, 1000 * compiled / sourceCount));
                    } else if (sourceCount > 0 && line.startsWith("Compiled ")) {
                        compiled++;
                        update(Stage.COMPILE, compiled + " of " + sourceCount + " files compiled"
                                + (workers.isEmpty() ? "" : " · Up to " + workers),
                                Math.min(1000, 1000 * compiled / sourceCount));
                    } else if (line.equals("Linking native module")) {
                        update(Stage.LINK, "Combining the compiled files into the Android library", -1);
                    }
                }
            }
            checkCancelled();
            int exitCode = process.waitFor();
            checkCancelled();
            if (exitCode != 0) throw new ToolExit(exitCode);
            finished = true;
        } finally {
            synchronized (AndroidBuildService.class) {
                if (!finished) stopProcess();
                activeGroup = 0;
                activeProcess = null;
            }
            if (!finished) process.waitFor();
        }
    }

    private static final class ToolExit extends IOException {
        final int code;
        ToolExit(int code) {
            super("Build tool exited with code " + code + ".");
            this.code = code;
        }
    }

    static boolean supportsPup(android.content.Context context) {
        return hasMarker(context, "firmware-pup.txt");
    }

    static boolean supportsGameLicense(android.content.Context context) {
        return hasMarker(context, "game-license.txt");
    }

    private static boolean hasMarker(android.content.Context context, String name) {
        try (var marker = context.getAssets().open(name)) {
            return marker.read() != -1;
        } catch (IOException missing) {
            return false;
        }
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream stream = getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Android could not open the selected file.");
        return stream;
    }

    private byte[] unpackTools(Path directory, boolean fingerprint) throws IOException {
        MessageDigest hash = fingerprint ? GuestGenerationCache.sha256() : null;
        try (var input = getAssets().open("builder.zip");
             InputStream raw = hash == null ? input : new DigestInputStream(input, hash);
             var zip = new ZipInputStream(raw)) {
            byte[] buffer = new byte[128 * 1024];
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                checkCancelled();
                Path target = directory.resolve(entry.getName()).normalize();
                if (!target.startsWith(directory)) throw new IOException("Invalid build toolkit.");
                if (entry.isDirectory()) continue;
                Files.createDirectories(target.getParent());
                try (var output = Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int count; (count = zip.read(buffer)) != -1; ) {
                        checkCancelled();
                        output.write(buffer, 0, count);
                    }
                }
            }
            if (hash != null) {
                // Cover ZIP bytes beyond the last local entry, not just the entries we read.
                while (raw.read(buffer) != -1) checkCancelled();
            }
        }
        return hash == null ? null : hash.digest();
    }
}
