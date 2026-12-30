package dev.vitanative.library;

import android.app.Notification;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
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
    static final String CHANNEL = "game_build";
    private static final String PAUSE = "dev.vitanative.library.PAUSE_JOB";
    private static final String RESUME = "dev.vitanative.library.RESUME_JOB";
    static final String CANCEL_REVIEW = "cancel_review";
    private static volatile String controlToken;
    private static volatile int overall;
    private static volatile int waitingCount;
    private static volatile long pausedAt, pausedTotal;

    static String currentToken() { return controlToken; }

    static boolean mayCancel(String token) {
        return BuildProgressEstimate.matches(controlToken, token) && running && !cancelled
                && instance != null && instance.stage != Stage.INSTALL;
    }

    static String estimate() {
        long now = SystemClock.elapsedRealtime(), stopped = pausedAt;
        return BuildProgressEstimate.summary(overall, (stopped == 0 ? now : stopped) - startedAt - pausedTotal,
                pauseControl.requested(), waitingCount);
    }

    private final Runnable progressClock = new Runnable() {
        @Override public void run() {
            if (instance != AndroidBuildService.this || !running) return;
            waitingCount = queue.size();
            long now = SystemClock.elapsedRealtime();
            if (pauseControl.atCheckpoint()) {
                if (pausedAt == 0) pausedAt = now;
            } else if (pausedAt != 0) {
                pausedTotal += now - pausedAt;
                pausedAt = 0;
            }
            if (now - lastProgressNotice >= 5000) {
                lastProgressNotice = now;
                refreshProgressNotification(status(activeTitle));
            }
            main.postDelayed(this, 1000);
        }
    };
    private static final int NOTIFICATION = 40;
    private static final String[] GUEST_FILES = {"guest_module.c", "guest_module.h", "guest_module.map"};

    static volatile boolean running;
    static volatile String state = "";
    static volatile int progress = -1;
    static volatile boolean cancelled;
    static volatile long startedAt;
    static volatile long stageStartedAt;
    static volatile long lastWorkerReportAt;
    private static volatile String activeTitle = "";
    // Main-thread display identity only. Do not retain a picker URI in the library.
    private static Game activeLibraryGame;
    private static String activeKind = "";
    static final String ENGINE_ACTION = "dev.vitanative.BUILD_FFX_ENGINE";
    private static final String BATCH_ACTION = "dev.vitanative.BUILD_BATCH";
    private static BatchRequest pendingBatch;

    record BatchItem(Game game, Uri source) {}
    private record BatchRequest(String token, java.util.List<BatchItem> items) {}
    record QueueRow(String id, String title, String kind, String detail, BuildQueueHistory.Entry history,
                    Object waitingHandle) {}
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
        return BuildQueueHistory.kindLabel(resultKind(job));
    }

    // Presentation only. A display label never enters request identity, source review or queue keys.
    static final String PREPARED_DISPLAY_NAME = "prepared_display_name";

    static String usableDisplayName(String id, String label) {
        if (label == null) return null;
        String name = label.replace('\n', ' ').replace('\r', ' ').trim();
        if (name.isEmpty() || name.length() > 256 || name.equals(id)
                || name.equals("Prepared ELF " + id)
                || name.codePoints().anyMatch(Character::isISOControl)) return null;
        return name;
    }

    static String preparedDisplayName(String id, String label) {
        String name = usableDisplayName(id, label);
        if (name != null) return name;
        Game known = Game.restore(id, null, "");
        return known == null ? id : known.name();
    }

    private static QueueRow row(Job job, String detail) {
        return new QueueRow(job.target().titleId, job.target().gameName, kind(job), detail, null,
                queue.handle(job.target().titleId));
    }

    private static BuildResultPolicy.Kind resultKind(Job job) {
        if (job.prepared() != null) return BuildResultPolicy.Kind.PREPARED;
        return BuildResultPolicy.kind(job.engineOnly(), job.patch() != null, job.updatePackage() != null);
    }

    static boolean recordTerminalResult(android.content.Context context, String id, String name,
                                     BuildResultPolicy.Kind kind, BuildAttempt completed, boolean reused) {
        try {
            return BuildQueueHistoryStore.record(context,
                    BuildQueueHistory.Entry.finished(id, name, kind, completed, reused), true);
        } catch (RuntimeException unavailable) {
            // History never controls the build, launch, or recovery state.
            android.util.Log.w("VitaNativeBuild", "Recent build result could not be saved");
            return false;
        }
    }

    static QueueSnapshot queueSnapshot(android.content.Context context) {
        Game active = activeLibraryGame;
        QueueRow head = active == null ? null : new QueueRow(active.titleId(), active.name(), activeKind,
                cancelled ? "Cancelling…" : status(active.titleId()), null, null);
        AndroidBuildService service = instance;
        var recent = BuildQueueHistoryStore.recent(context).stream()
                .filter(e -> e.status() != BuildQueueHistory.Status.REMOVED).limit(1)
                .map(e -> new QueueRow(e.id(), e.name(), BuildQueueHistory.kindLabel(e.kind()), e.detail(), e, null))
                .collect(java.util.stream.Collectors.toList());
        return new QueueSnapshot(head, overall, cancelled,
                pendingBatch != null ? "Adding builds…"
                        : active == null && !queue.isEmpty() && service != null ? BuildStartConditions.restriction(service) : null,
                queue.snapshot().stream().map(job -> row(job, "")).collect(java.util.stream.Collectors.toList()), java.util.List.copyOf(recent));
    }

    private static final PendingBuildQueue<Job> queue = new PendingBuildQueue<>();
    private static final Map<String, String> results = new LinkedHashMap<>();
    private static final Map<String, String> patchResults = new LinkedHashMap<>();
    private static volatile PatchJob activePatch;
    private static final Map<String, BuildAttempt> diagnostics = new LinkedHashMap<>();
    // Main-thread only, bounded and never written to logs, preferences or shared storage.
    private static final Map<String, String> timingReports = new LinkedHashMap<>();
    private static volatile boolean userCancelled;
    private BuildAttempt attempt;
    private BuildQueueRecovery.Entry activeRecovery;
    private static AndroidBuildService instance;
    private static Process activeProcess;
    private static int activeGroup;
    private static final BuildPauseControl pauseControl = new BuildPauseControl();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable advance = this::startNext;
    private NotificationManager notifications;
    private final java.util.concurrent.atomic.AtomicBoolean progressNotificationFailureLogged =
            new java.util.concurrent.atomic.AtomicBoolean();
    private String notificationTitle = "Building game";
    private volatile Stage stage;
    private long lastCopyUpdate;
    private String copySizeLabel;
    private long copyFiles;
    private volatile long lastProgressNotice;

    private enum Stage {
        FIRMWARE, GAME, EXECUTABLES, ANALYZE, TRANSLATE, COMPILE, LINK, INSTALL
    }

    private record Job(HostedBuild target, Uri game, Uri license, Uri updatePackage, long queuedAt,
                         PatchJob patch, boolean engineOnly, PreparedBuildRequest prepared, String updateApproval,
                         android.os.Bundle settingsRebuild) {
        Job(HostedBuild target, Uri game, Uri license, Uri updatePackage, long queuedAt,
            PatchJob patch, boolean engineOnly, PreparedBuildRequest prepared) {
            this(target, game, license, updatePackage, queuedAt, patch, engineOnly, prepared, null,null);
        }
        Job(HostedBuild target, Uri game, Uri license, Uri updatePackage, long queuedAt,
            PatchJob patch, boolean engineOnly, PreparedBuildRequest prepared,String updateApproval) {
            this(target,game,license,updatePackage,queuedAt,patch,engineOnly,prepared,updateApproval,null);
        }
    }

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
        // Removing an unstarted job must not displace the latest completed build or failure.
        if (job.patch() != null) setPatchStatus(job.patch(), "Patch build cancelled.");
        else results.put(job.target().titleId, "Build cancelled.");
    }

    private static final class PatchBuildRefused extends IOException {
        PatchBuildRefused(String message) { super(message); }
    }

    static boolean building(String id) { return id.equals(activeTitle); }
    // Main-thread only. A null title is the Build Queue, not a specific game.
    static boolean hasActiveBuildForScreen(String id) {
        return instance != null && running && (id == null || building(id));
    }

    static boolean keepBuildScreenBlank(String id) {
        if (hasActiveBuildForScreen(id)) return true;
        AndroidBuildService service = instance;
        // Stay blank between successive queue jobs, but reveal the screen if
        // nothing can start (empty queue or outside the scheduled window).
        return id == null && service != null && !queue.isEmpty() && BuildStartConditions.restriction(service) == null;
    }

    static boolean queued(String id) { return queue.contains(id); }
    static String status(String id) {
        if (!building(id)) return results.getOrDefault(id, "");
        if (pauseControl.storagePaused()) return "Storage full. Open the build queue to review space and retry this step.";
        if (pauseControl.gameplayPaused()) return pauseControl.atCheckpoint()
                ? "Paused during gameplay." : "Pausing for gameplay after current work.";
        return pauseControl.atCheckpoint() ? "Build paused." : pauseControl.requested() ? "Pausing after current work." : state;
    }
    static boolean storagePaused(String id) { return building(id) && pauseControl.storagePaused(); }
    static boolean pauseRequested(String id) { return building(id) && pauseControl.requested(); }
    static boolean canPause(String id) {
        AndroidBuildService service = instance;
        return building(id) && !cancelled && !pauseControl.gameplayPaused()
                && service != null && service.stage != Stage.INSTALL;
    }

    static void reviewStorage(android.app.Activity activity, String id, String token) {
        var review = pauseControl.review();
        if (review == null || !BuildProgressEstimate.matches(controlToken, token) || !canPause(id)) return;
        long available = activity.getFilesDir().getUsableSpace();
        var prompt = new ReviewSheet.Builder(activity)
                .setTitle(review.beforeWorkspace() ? "Ready to start this build?" : "Retry this build step?")
                .setMessage("Internal storage needs at least "
                        + android.text.format.Formatter.formatFileSize(activity, review.required())
                        + " free for this retry. Available now · "
                        + android.text.format.Formatter.formatFileSize(activity, available)
                        + ". The build may need more as it progresses.\n\n"
                        + (review.beforeWorkspace() ? "No new workspace has been created. Your earlier checkpoints stay in place."
                        : "Retry discards only temporary files from the failed step. Completed steps, reusable "
                        + "compiler objects, original files and installed builds stay in place."))
                .setNegativeButton("Stay paused", null);
        if (available >= review.required()) {
            prompt.setPositiveButton(review.beforeWorkspace() ? "Continue" : "Discard step and retry", (d, which) -> {
                boolean approved = pauseControl.resumeStorage(review,
                        BuildProgressEstimate.matches(controlToken, token) && canPause(id),
                        activity.getFilesDir().getUsableSpace());
                if (!approved) android.widget.Toast.makeText(activity, "Space or build changed. Review again.",
                        android.widget.Toast.LENGTH_LONG).show();
            });
        } else prompt.setNeutralButton("Review storage", (d, which) -> {
            try { activity.startActivity(new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)); }
            catch (RuntimeException unavailable) {
                android.widget.Toast.makeText(activity, "Review storage in Android settings.",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
        prompt.show();
    }

    static boolean togglePause(String id) {
        try {
            if (!pauseControl.toggle(() -> canPause(id))) return false;
        } catch (IOException failure) {
            android.util.Log.w("VitaNativeBuild", "Could not change build pause state", failure);
            return false;
        }
        AndroidBuildService service = instance;
        if (service != null) service.refreshProgressNotification(status(id));
        return true;
    }

    private void waitForResume() throws IOException, InterruptedException {
        pauseControl.awaitResume(() -> cancelled, () -> refreshProgressNotification(status(activeTitle)),
                this::checkCancelled);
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
        for (Job job : queue.snapshot()) {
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
            String current = pauseControl.atCheckpoint() ? "Build paused" : pauseControl.requested() ? "Build pausing" : "1 build active";
            return waiting == 0 ? current : current + " · " + queued;
        }
        if (waiting == 0) return "No builds queued";
        AndroidBuildService service = instance;
        String reason = service == null ? null : BuildStartConditions.restriction(service);
        return reason == null ? queued : queued + " · " + reason;
    }

    // Queue mutations and service callbacks share Android's main thread.
    static void showQueue(android.app.Activity activity) {
        showQueue(activity, () -> {});
    }

    static void showQueue(android.app.Activity activity, Runnable onDismiss) {
        BuildQueueDialog.show(activity, onDismiss);
    }

    static void moveWaiting(QueueRow reviewed, boolean next) {
        if (!queue.moveReviewed(reviewed.id(), reviewed.waitingHandle(), next)) return;
        if (instance != null) {
            try {
                recovery(instance).waitingOrder(queue.snapshot().stream().map(job -> job.target().titleId)
                        .collect(java.util.stream.Collectors.toList()));
            } catch (IOException | RuntimeException unavailable) {
                android.util.Log.w("VitaNativeBuild", "Could not save the waiting order");
            }
        }
        scheduleChanged();
    }

    private static BuildQueueRecovery recovery(android.content.Context context) {
        return new BuildQueueRecovery(context.getFilesDir().toPath());
    }

    private void remember(Job job, BuildQueueRecovery.Stage stage) {
        remember(job, stage, null);
    }

    private BuildQueueRecovery.Entry remember(Job job, BuildQueueRecovery.Stage stage, String token) {
        var kind = job.prepared() != null ? BuildQueueRecovery.Kind.PREPARED
                : job.patch() != null ? BuildQueueRecovery.Kind.PATCH
                : job.updatePackage() != null ? BuildQueueRecovery.Kind.UPDATE : BuildQueueRecovery.Kind.GAME;
        var entry = new BuildQueueRecovery.Entry(job.target().titleId, kind, stage, token,
                job.prepared() == null ? null : job.prepared().version(),
                job.prepared() == null ? null : PreparedCheckpoint.remember(getFilesDir().toPath(),
                        job.prepared().plan(), job.prepared().recovery()));
        try {
            var journal = recovery(this);
            journal.put(entry);
            if (entry.plan() != null && entry.plan().startup() != null && !journal.entries().contains(entry))
                return null;
        }
        catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("VitaNativeBuild", "Build queue recovery hint unavailable");
            if (entry.plan() != null && entry.plan().startup() != null) return null;
        }
        return entry;
    }

    private static void forget(android.content.Context context, String title) {
        try { recovery(context).remove(title); }
        catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("VitaNativeBuild", "Build queue recovery hint could not be cleared");
        }
    }

    private static void forget(android.content.Context context, BuildQueueRecovery.Entry entry) {
        if (entry == null) return;
        try { recovery(context).remove(entry); }
        catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("VitaNativeBuild", "Build queue recovery hint could not be cleared");
        }
    }

    static java.util.List<BuildQueueRecovery.Entry> pendingReviews(android.content.Context context)
            throws IOException {
        return recovery(context).reviewEntries(BuildQueueHistoryStore.recoveryResults(context),
                entry -> !building(entry.title()) && !queued(entry.title()));
    }

    static boolean stillPending(android.content.Context context, BuildQueueRecovery.Entry expected) {
        if (expected == null) return true;
        try { return pendingReviews(context).contains(expected); }
        catch (IOException | RuntimeException unavailable) { return false; }
    }

    static void showInterrupted(android.app.Activity activity) {
        java.util.List<BuildQueueRecovery.Entry> entries;
        try {
            entries = pendingReviews(activity);
        } catch (IOException | RuntimeException unavailable) {
            new ReviewSheet.Builder(activity).setTitle("Interrupted builds")
                    .setMessage("Build recovery history is unavailable.")
                    .setPositiveButton("Close", null).show();
            return;
        }
        var dialog = new ReviewSheet.Builder(activity).setTitle("Interrupted builds")
                .setNegativeButton("Close", null);
        if (entries.isEmpty()) dialog.setMessage("No interrupted builds to review. Nothing is resumed automatically.");
        else dialog.setItems(entries.stream().map(e -> e.title()
                + (e.revision() == null ? "" : " · " + e.revision()) + " - " + switch (e.kind()) {
            case GAME -> "Game build";
            case PREPARED -> "Prepared game build";
            case UPDATE -> "Game update";
            case PATCH -> "Patch build";
        } + (e.stage() == BuildQueueRecovery.Stage.WAITING ? " (was waiting)" : " (was building)"))
                .toArray(String[]::new), (d, index) -> {
            var e = entries.get(index);
            String phase = e.interruptedStage(BuildAttemptStore.latest(activity, e.title()));
            String instructions = switch (e.kind()) {
                case PREPARED -> "Review the linked edition or choose the original input again. Verified compiler objects can be reused. Nothing starts until you confirm.";
                case GAME -> "Open the normal build checklist and select or verify the source before building again.";
                case UPDATE -> "Open this game's update tools and choose the update again. No update was retained for replay.";
                case PATCH -> "Open this game's patch tools and review the current patch selections before building again.";
            };
            var review = new ReviewSheet.Builder(activity).setTitle(e.title())
                    .setMessage((phase.isEmpty() ? "" : "Last recorded step · " + phase + "\n\n") + instructions)
                    .setNegativeButton("Back", (choice, which) -> showInterrupted(activity))
                    .setNeutralButton("Dismiss reminder", (choice, which) -> {
                        if (!building(e.title()) && !queued(e.title())) forget(activity, e);
                        showInterrupted(activity);
                    });
            if (e.kind() == BuildQueueRecovery.Kind.PREPARED && activity instanceof LibraryActivity library)
                review.setPositiveButton("Review input", (choice, which) -> {
                    if (stillPending(activity, e)) {
                        library.reviewInterruptedInput(e);
                        return;
                    }
                    showInterrupted(activity);
                });
            if (e.kind() == BuildQueueRecovery.Kind.GAME) review.setPositiveButton("Open build checklist",
                    (choice, which) -> activity.startActivity(new Intent(activity, AndroidBuildActivity.class)
                            .putExtra("title_id", e.title())));
            review.show();
        });
        dialog.show();
    }

    static Object cancelHandle(String id) {
        if (!building(id)) return queue.handle(id);
        return mayCancel(controlToken) ? controlToken : null;
    }

    static void requestCancel(String id, Object reviewed) {
        if (reviewed instanceof String token) {
            synchronized (pauseControl) {
                if (!building(id) || !mayCancel(token)) return;
                cancelled = userCancelled = true;
                pauseControl.wakeWaiters();
            }
            if (instance != null) forget(instance, instance.activeRecovery);
            stopProcess();
        } else {
            Job job = queue.removeReviewed(id, reviewed);
            if (job != null) {
                cancelledQueue(job);
                if (instance != null) { forget(instance, id); instance.startNext(); }
            }
        }
    }

    private static void stopActive(boolean requestedByUser) {
        if (requestedByUser) userCancelled = true;
        cancelled = true;
        pauseControl.wakeWaiters();
        stopProcess();
    }

    static void scheduleChanged() {
        if (instance != null) instance.startNext();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        CrashEvidence.install(this);
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (PAUSE.equals(intent.getAction()) || RESUME.equals(intent.getAction())) {
            if (instance == this && BuildProgressEstimate.matches(controlToken, intent.getIdentifier())
                    && canPause(activeTitle) && PAUSE.equals(intent.getAction()) != pauseRequested(activeTitle))
                togglePause(activeTitle);
            if (instance != this) stopSelf(startId);
            return START_NOT_STICKY;
        }
        instance = this;
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Game builds",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification(running ? state : "Checking build queue…"));
        if (PreparedBuildRequest.preparedOnly(this) && !PreparedBuildRequest.ACTION.equals(intent.getAction())) {
            startNext();
            return START_NOT_STICKY;
        }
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
        if (PreparedBuildRequest.ACTION.equals(intent.getAction())) {
            try {
                var request = PreparedBuildRequest.from(intent);
                if (!building(request.title()) && !queued(request.title())) {
                    String displayName = null;
                    try { displayName = intent.getStringExtra(PREPARED_DISPLAY_NAME); }
                    catch (RuntimeException ignored) { /* Optional UI label, not a build requirement. */ }
                    var preparedTarget = new HostedBuild(this, request.title(),
                            preparedDisplayName(request.title(), displayName), request.version());
                    if (request.current(this) && request.matchesReview() && stillPending(this, request.recovery())
                            && PreparedBuildRequest.available(this)
                            && request.supportsReviewedTarget(preparedTarget) && request.sourceReviewedForQueue()
                            && request.targetAvailable(preparedTarget.root)) {
                        var job = new Job(preparedTarget, null, null, null,
                                SystemClock.elapsedRealtime(), null, false, request);
                        if (remember(job, BuildQueueRecovery.Stage.WAITING, null) == null) {
                            results.put(request.title(), "Could not save the startup review. Check storage and retry.");
                        } else {
                            queue.put(request.title(), job);
                            results.put(request.title(), "Prepared ELF build queued.");
                        }
                    } else results.put(request.title(), "Prepared build target or toolkit changed. Review the game again.");
                }
            } catch (IllegalArgumentException | SecurityException invalid) {
                android.util.Log.w("VitaNativeBuild", "Invalid prepared ELF request");
            }
            startNext();
            return START_NOT_STICKY;
        }
        HostedBuild target = new HostedBuild(this, intent.getStringExtra("title_id"),
                intent.getStringExtra("game_name"), intent.getStringExtra("game_version"));
        if (ENGINE_ACTION.equals(intent.getAction())) {
            if (GameExecRoute.TITLE.equals(target.titleId) && target.ready() && target.experimental()
                    && !building(target.titleId) && !queued(target.titleId)) {
                queue.put(target.titleId, new Job(target, null, null, null, SystemClock.elapsedRealtime(), null, true, null));
                results.put(target.titleId, "Final Fantasy engine queued.");
            }
            startNext();
            return START_NOT_STICKY;
        }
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
                            SystemClock.elapsedRealtime(), patch, false, null));
                    remember(queue.get(target.titleId), BuildQueueRecovery.Stage.WAITING);
                    setPatchStatus(patch, "Patch build queued.");
                }
            }
            startNext();
            return START_NOT_STICKY;
        }
        if(intent.hasExtra(SettingsRebuildRequest.EXTRA)){
            var reviewed=intent.getBundleExtra(SettingsRebuildRequest.EXTRA);
            if(!building(target.titleId)&&!queued(target.titleId)){
                if(SettingsRebuildRequest.matches(this,target,reviewed)
                        &&intent.getParcelableExtra("updatePackage")==null
                        &&intent.getParcelableExtra("game")==null){
                    var job=new Job(target,null,null,null,SystemClock.elapsedRealtime(),null,false,null,null,new android.os.Bundle(reviewed));
                    queue.put(target.titleId,job);
                    results.put(target.titleId,"Settings rebuild queued.");
                    // A recovery hint never authorizes a forced rebuild.
                    // The scoped pending setting remains available for re-review.
                    remember(job,BuildQueueRecovery.Stage.WAITING);
                }else results.put(target.titleId,"Settings rebuild review is stale. Reopen the game settings.");
            }
            startNext();
            return START_NOT_STICKY;
        }
        if ((!target.ready() || intent.getParcelableExtra("updatePackage") != null)
                && !building(target.titleId) && !queued(target.titleId)) {
            if (target.canBuild()) {
                remember(enqueueStock(target, intent.getParcelableExtra("game"),
                        intent.getParcelableExtra("license"), intent.getParcelableExtra("updatePackage"),
                        intent.getStringExtra(GameUpdateReview.APPROVAL_EXTRA)),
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
        return enqueueStock(target, game, license, update, null);
    }

    private Job enqueueStock(HostedBuild target, Uri game, Uri license, Uri update, String approval) {
        var job = new Job(target, game, license, update, SystemClock.elapsedRealtime(), null, false, null, approval);
        queue.put(target.titleId, job);
        results.put(target.titleId, "Queued.");
        return job;
    }

    // Queue transitions run on the service's main thread. A single worker owns the active title and hands completion back here.
    private final Runnable observePlay = new Runnable() {
        @Override public void run() {
            if (instance != AndroidBuildService.this || !running || cancelled || stage == Stage.INSTALL) return;
            try {
                boolean active = GameplayBuildLock.active(getFilesDir().toPath());
                if (active != pauseControl.gameplayPaused()) {
                    pauseControl.gameplay(active);
                    refreshProgressNotification(status(activeTitle));
                }
            } catch (IOException | SecurityException unavailable) {
                android.util.Log.w("VitaNativeBuild", "Cannot check hosted gameplay pause.");
            }
            main.postDelayed(this, 1000);
        }
    };

    private void startNext() {
        if (running) return;
        main.removeCallbacks(advance);
        Job job = queue.peek();
        if (job == null) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        HostedBuild target = job.target();
        String restriction = BuildStartConditions.restriction(this);
        if (restriction != null) {
            String wait = getString(R.string.build_queued) + " · " + restriction;
            if (job.patch() != null) setPatchStatus(job.patch(), wait);
            else results.put(target.titleId, wait);
            notificationTitle = "Waiting to build " + target.gameName;
            refreshProgressNotification(wait);
            main.postDelayed(advance, 30000);
            return;
        }
        if (!queue.removeFirst(job)) {
            main.post(advance);
            return;
        }
        String attemptToken = job.engineOnly() ? null : java.util.UUID.randomUUID().toString();
        var review = attemptToken == null
                ? null : remember(job, BuildQueueRecovery.Stage.ACTIVE, attemptToken);
        if (review == null && job.prepared() != null && job.prepared().startup() != null) {
            results.put(target.titleId, "Could not save the active startup review. No build was started.");
            main.post(advance);
            return;
        }
        activeRecovery = review;
        pauseControl.reset();
        controlToken = java.util.UUID.randomUUID().toString();
        waitingCount = queue.size();
        pausedAt = pausedTotal = overall = 0;
        activeTitle = target.titleId;
        activeLibraryGame = new Game(target.titleId, target.gameName, target.gameVersion);
        activeKind = kind(job);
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
        lastWorkerReportAt = 0;
        lastProgressNotice = startedAt;
        stage = null;
        lastCopyUpdate = 0;
        copySizeLabel = null;
        copyFiles = 0;
        state = "Checking build inputs and storage.";
        notificationTitle = job.patch() == null ? "Building " + target.gameName
                : "Building patches for " + target.gameName;
        refreshProgressNotification(state);
        main.post(progressClock);
        BuildTimings timing = new BuildTimings(job.queuedAt(), startedAt);
        boolean background = getSharedPreferences("build_preferences", MODE_PRIVATE)
                .getBoolean(GameplayBuildLock.CONTINUE, false);
        main.removeCallbacks(observePlay);
        if (!background) observePlay.run();
        new Thread(() -> {
            if (background) {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); }
                catch (RuntimeException unavailable) { android.util.Log.w("VitaNativeBuild", "Build priority unavailable"); }
            }
            PowerManager.WakeLock wakeLock = null;
            BuildAttempt.Outcome outcome = BuildAttempt.Outcome.INTERRUPTED;
            BuildFeedback.Cause cause = BuildFeedback.Cause.INTERRUPTED;
            int exit = 0;
            String compilerDiagnostic = "";
            // Local to this attempt; never inherit output/phase from another queued title.
            PkgInstallerDiagnostics.Phase[] packagePhase = {null};
            boolean cached = false;
            attempt = job.patch() == null ? BuildAttemptStore.start(this, target.titleId, attemptToken)
                    : new BuildAttempt(attemptToken, android.os.Process.myPid(),
                            System.currentTimeMillis(), 0, BuildAttempt.Outcome.RUNNING, BuildFeedback.Cause.UNKNOWN, 0);
            try {
                checkCancelled();
                wakeLock = getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VitaNative:GameBuild");
                wakeLock.acquire(45 * 60 * 1000L);
                checkCancelled();
                if (job.prepared() != null) {
                    buildPrepared(job.prepared(), timing, phase -> packagePhase[0] = phase);
                    state = "Prepared ELF build complete.";
                } else if (job.engineOnly()) {
                    cached = buildExistingFinalFantasyEngine(target, timing);
                    state = cached ? "Final Fantasy engine already prepared."
                            : "Final Fantasy engine ready. The existing game build and saves are unchanged.";
                } else if (job.patch() == null) {
                    build(target, job.game(), job.license(), job.updatePackage(), job.updateApproval(),job.settingsRebuild(), timing);
                    state = "Build complete.";
                } else {
                    cached = buildPatch(target, job.patch(), timing);
                    state = cached ? "Exact patch build already verified; reused without compiling."
                            : "Separate patch build completed. Stock Play is unchanged.";
                }
                overall = progress = 1000;
                outcome = BuildAttempt.Outcome.SUCCESS;
                cause = BuildFeedback.Cause.UNKNOWN;
            } catch (Exception | LinkageError failure) {
                if (cancelled) {
                    outcome = userCancelled ? BuildAttempt.Outcome.CANCELLED : BuildAttempt.Outcome.INTERRUPTED;
                    state = userCancelled ? "Build cancelled." : "Build interrupted.";
                } else {
                    outcome = BuildAttempt.Outcome.FAILED;
                    android.util.Log.e("VitaNativeBuild", "Game build failed at stage " + attempt.step());
                    if (failure instanceof QueuePreflightFailure check) {
                        cause = check.cause;
                    } else if (failure instanceof ToolExit tool) {
                        cause = BuildFeedback.Cause.TOOL_EXIT;
                        exit = tool.code;
                        if (job.prepared() != null) compilerDiagnostic = tool.diagnostic;
                    } else {
                        cause = failure instanceof SecurityException
                                ? BuildFeedback.Cause.ACCESS : failure instanceof IOException io && BuildWorkspaceFiles.exhausted(io)
                                ? BuildFeedback.Cause.STORAGE : BuildFeedback.classify(failure.getMessage());
                    }
                    if (compilerDiagnostic.isEmpty() && job.prepared() != null && attempt.step() == Stage.GAME.ordinal() + 1)
                        compilerDiagnostic = PkgInstallerDiagnostics.stopped(packagePhase[0]);
                    state = BuildFeedback.terminalFailure(resultKind(job), cause, attempt.step(), exit,
                            failure.getMessage());
                }
            } finally {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                BuildAttempt completed = attempt.finish(outcome, cause, exit);
                String completedState = outcome == BuildAttempt.Outcome.INTERRUPTED ? "Build interrupted." : state;
                long finishedAt = SystemClock.elapsedRealtime();
                if (!timing.readyNoOp()) {
                    android.util.Log.i("VitaBuildTiming",
                            timing.summary(finishedAt, outcome.name().toLowerCase(java.util.Locale.ROOT)));
                }
                String timingReport = timing.shareable(finishedAt, completed);
                boolean reused = cached || timing.readyNoOp();
                var resultKind = resultKind(job);
                // Write the correlated terminal record before the title-only diagnostic and hint cleanup.
                // Only generated phase labels, numeric counters, and allowlisted
                // compiler diagnostics. No raw tool output or source URIs.
                try {
                    var log = getSharedPreferences("build_queue_recent", MODE_PRIVATE).edit();
                    if (completed.failed() && BuildAttempt.validToken(completed.token())) {
                        log.putString("log_attempt", completed.token()).putString("phase_log", timingReport)
                                .putString("failed_revision", target.gameVersion)
                                .putString("compiler_diagnostic", compilerDiagnostic)
                                .putString("failure_detail", outcome == BuildAttempt.Outcome.FAILED ? completedState : "");
                    } else log.remove("log_attempt").remove("phase_log").remove("failed_revision").remove("compiler_diagnostic").remove("failure_detail");
                    log.apply();
                } catch (RuntimeException unavailable) {
                    android.util.Log.w("VitaNativeBuild", "Phase log unavailable");
                }
                boolean historySaved = recordTerminalResult(this, target.titleId, target.gameName, resultKind, completed, reused);
                if (job.patch() == null) BuildAttemptStore.write(this, target.titleId, completed);
                attempt = null;
                main.post(() -> {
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
                    if (historySaved && completed.outcome() != BuildAttempt.Outcome.INTERRUPTED) forget(this, review);
                    activeRecovery = null;
                    activePatch = null;
                    main.removeCallbacks(progressClock);
                    controlToken = null;
                    activeTitle = "";
                    activeLibraryGame = null;
                    running = false;
                    main.removeCallbacks(observePlay);
                    BuildResultNotifications.post(this, target.titleId, resultKind, completed, reused);
                    scheduleChanged();
                });
            }
        }, "vita-android-build").start();
    }

    // The schedule gates the start of a job and supports windows that cross midnight.

    @Override public void onDestroy() {
        main.removeCallbacks(progressClock);
        main.removeCallbacks(observePlay);
        main.removeCallbacks(advance);
        if (running) stopActive(false);
        if (instance == this) {
            queue.clear(); // Only redacted hints survive destruction, never the original inputs.
            instance = null;
        }
        super.onDestroy();
    }

    private Notification notification(String message) {
        String token = controlToken;
        String details = running ? estimate() + "\n" + message : message;
        var builder = new Notification.Builder(this, CHANNEL).setContentTitle(notificationTitle)
                .setContentText(details).setContentIntent(BuildResultNotifications.openQueue(this))
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setStyle(new Notification.BigTextStyle().bigText(details))
                .setOngoing(true).setOnlyAlertOnce(true);
        if (running) builder.setProgress(1000, overall, false);
        if (mayCancel(token)) {
            int flags = android.app.PendingIntent.FLAG_IMMUTABLE;
            if (canPause(activeTitle) && !pauseControl.storagePaused()) {
                boolean paused = pauseRequested(activeTitle);
                var command = new Intent(this, AndroidBuildService.class).setIdentifier(token)
                        .setAction(paused ? RESUME : PAUSE);
                builder.addAction(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                        paused ? "Resume" : "Pause", android.app.PendingIntent.getService(this, 0, command, flags));
            }
            var review = new Intent(this, LibraryActivity.class).setAction(BuildResultNotifications.OPEN_RESULTS)
                    .setIdentifier(token).putExtra(CANCEL_REVIEW, token)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            builder.addAction(android.R.drawable.ic_delete, "Cancel",
                    android.app.PendingIntent.getActivity(this, 0, review, flags));
        }
        return builder.build();
    }

    private void refreshProgressNotification(String message) {
        NotificationManager manager = notifications;
        if (manager != null && !tryProgressUpdate(() -> manager.notify(NOTIFICATION, notification(message)))
                && progressNotificationFailureLogged.compareAndSet(false, true)) {
            android.util.Log.w("VitaNativeBuild", "Build progress notification unavailable");
        }
    }

    /** Optional refreshes are isolated from the queue. Foreground service admission is separate. */
    static boolean tryProgressUpdate(Runnable refresh) {
        try {
            refresh.run();
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void update(Stage next, String detail, int stepProgress) {
        long now = SystemClock.elapsedRealtime();
        boolean changedStage = stage != next;
        if (changedStage) {
            stage = next;
            stageStartedAt = now;
            if (attempt != null) {
                attempt = attempt.stage(next.ordinal() + 1);
                if (activePatch == null) BuildAttemptStore.write(this, activeTitle, attempt);
            }
        }
        state = BuildFeedback.stageText(next.ordinal() + 1)
                + (detail.isEmpty() ? "" : "\n" + detail);
        progress = stepProgress;
        overall = BuildProgressEstimate.advance(overall, next.ordinal() + 1, stepProgress);
        lastWorkerReportAt = now;
        if (changedStage || now - lastProgressNotice >= 1000) {
            lastProgressNotice = now;
            refreshProgressNotification(state);
        }
    }

    static String progressTiming(android.content.Context context, long now) {
        String totalTime = android.text.format.DateUtils.formatElapsedTime(Math.max(0, now - startedAt) / 1000);
        String stageTime = android.text.format.DateUtils.formatElapsedTime(Math.max(0, now - stageStartedAt) / 1000);
        String clock = context.getString(R.string.build_elapsed, totalTime, stageTime);
        long report = lastWorkerReportAt;
        return clock + "\n" + (report == 0 ? context.getString(R.string.build_waiting_worker_update)
                : context.getString(R.string.build_last_worker_update,
                        android.text.format.DateUtils.formatElapsedTime(Math.max(0, now - report) / 1000)));
    }

    private static final class QueuePreflightFailure extends IOException {
        final BuildFeedback.Cause cause;
        QueuePreflightFailure(BuildFeedback.Cause cause) {
            super(BuildFeedback.hint(cause, 0).reason());
            this.cause = cause;
        }
    }

    // Recheck each job independently after any wait and before staging.
    // The existing locked validations still own build correctness.
    private void preflight(HostedBuild target, Uri game, Uri updatePackage,boolean settingsRebuild) throws QueuePreflightFailure {
        boolean installed = target.hasData();
        boolean reuse = !settingsRebuild && updatePackage == null && target.ready();
        var destination = AndroidBuildActivity.inspectDestination(this, target, installed);
        var cause = BuildPreflight.queued(target.canBuild(), reuse, destination == BuildPreflight.Destination.READY,
                new FirmwareStore(this).ready(), getFilesDir().getUsableSpace(), installed || game != null, true);
        if (cause != null) throw new QueuePreflightFailure(cause);
        if (reuse) return;
        var files = new LibraryFiles(this);
        if (!installed && !files.queuedSourceReadable(game, true))
            throw new QueuePreflightFailure(BuildFeedback.Cause.MISSING_SOURCE);
        if (updatePackage != null && !files.queuedSourceReadable(updatePackage, true))
            throw new QueuePreflightFailure(BuildFeedback.Cause.UPDATE_SOURCE);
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
            pauseControl.attachMarker(work.resolve("user-paused"));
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
            synchronized (pauseControl) {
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
            pauseControl.clearMarker();
            timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
            HostedBuild.remove(work);
        }
    }

    private void buildPrepared(PreparedBuildRequest request, BuildTimings timing,
                               java.util.function.Consumer<PkgInstallerDiagnostics.Phase> packagePhase) throws Exception {
        PreparedBuildWorker.build(this, request, new PreparedBuildWorker.Host() {
            @Override public void awaitStorage(long required, boolean beforeWorkspace)
                    throws IOException, InterruptedException {
                checkCancelled();
                do {
                    pauseControl.storageFull(required, beforeWorkspace);
                    waitForResume();
                } while (getFilesDir().getUsableSpace() < required);
                if (!request.current(AndroidBuildService.this) || !request.matchesReview()
                        || !request.targetAvailable(getFilesDir().toPath().resolve("games").resolve(request.title())))
                    throw new IOException("The prepared build destination changed during the pause.");
            }

            @Override public void attachPauseMarker(Path marker) throws IOException {
                pauseControl.attachMarker(marker);
            }

            @Override public void clearPauseMarker() {
                pauseControl.clearMarker();
            }

            @Override public void checkCancelled() throws IOException {
                AndroidBuildService.this.checkCancelled();
            }

            @Override public void waitForResume() throws IOException, InterruptedException {
                AndroidBuildService.this.waitForResume();
                if (!request.current(AndroidBuildService.this))
                    throw new IOException("The reviewed profile or location changed during the pause.");
            }

            @Override public void progress(PreparedBuildWorker.Step step, String detail, int percent) {
                update(step == PreparedBuildWorker.Step.INPUT ? Stage.GAME
                        : step == PreparedBuildWorker.Step.SHADERS ? Stage.LINK : Stage.ANALYZE, detail, percent);
            }

            @Override public void phase(PreparedBuildWorker.Phase phase) {
                var bucket = switch (phase) {
                    case PREFLIGHT -> BuildTimings.Phase.PREFLIGHT;
                    case PREPARED_INPUT -> BuildTimings.Phase.PREPARED_INPUT;
                    case TOOLKIT -> BuildTimings.Phase.TOOLKIT;
                    case GUEST_GENERATION -> BuildTimings.Phase.GUEST_GENERATION;
                    case SHADERS -> BuildTimings.Phase.SHADERS;
                    case VERIFY_PUBLISH -> BuildTimings.Phase.VERIFY_PUBLISH;
                    case CLEANUP -> BuildTimings.Phase.CLEANUP;
                };
                timing.mark(bucket, SystemClock.elapsedRealtime());
            }

            @Override public void runCompiler(Path toolkit, Path work, Path log, Path... args) throws Exception {
                run(toolkit, work, log, "compile_guest.py", timing, args);
            }

            @Override public void packageInputPhase(PkgInstallerDiagnostics.Phase phase) { packagePhase.accept(phase); }

            @Override public void runPackageInstaller(PkgInstallerDiagnostics.Phase phase, Path toolkit, Path work, Path log, Path... args) throws Exception {
                runWithPackagePhase(toolkit, work, log, "prepare_game.sh", null, phase, args);
            }

            @Override public void runShaderCompiler(Path toolkit, Path work, Path log, Path... args) throws Exception {
                run(toolkit, work, log, ShaderPreparation.SCRIPT, args);
            }

            @Override public boolean interruptedByService() {
                return cancelled && !userCancelled;
            }

            @Override public void beforePublish() throws IOException, InterruptedException {
                synchronized (pauseControl) {
                    AndroidBuildService.this.waitForResume();
                    AndroidBuildService.this.checkCancelled();
                    update(Stage.INSTALL, "Verifying and publishing the prepared build", -1);
                }
            }
        });
    }

    // Use a work directory under the title root so staged artifacts can be moved into place on the same filesystem.
    private void build(HostedBuild target, Uri game, Uri license, Uri updatePackage, String updateApproval,
                       android.os.Bundle settingsRebuild,BuildTimings timing) throws Exception {
        timing.mark(BuildTimings.Phase.PREFLIGHT, SystemClock.elapsedRealtime());
        String saveProfile = UserProfiles.activeId(this);
        try (var session = new HostedSaves(getFilesDir(), target.titleId).openSession()) {
            try {
                buildLocked(new HostedBuild(this, target.titleId, target.gameName, target.gameVersion),
                        game, license, updatePackage, updateApproval,settingsRebuild,timing,saveProfile);
            } finally {
                timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
                GameUpdate.recover(target.root);
            }
        }
    }

    /** Overlay only a verified, decrypted source into the private base-game
     * transaction stage. No original emulator directory or live game is changed. */
    private void prepareDecryptedUpdate(Path patch,Path app)throws IOException{
        var local=java.nio.file.LinkOption.NOFOLLOW_LINKS;
        if(Files.exists(patch.resolve("sce_pfs"),local))throw new IOException("Choose an already decrypted update folder or a compatible update PKG.");
        if(Files.isRegularFile(patch.resolve("eboot.bin"),local)){
            VitaExecutable executable=VitaExecutable.inspect(name->{
                Path file=patch.resolve(name);return Files.isRegularFile(file,local)?Files.newInputStream(file,local):null;
            });
            if(executable==VitaExecutable.SELF){
                Path input=patch.resolve("eboot.bin");
                try(var stream=Files.newInputStream(input,local)){
                    if(PlainVitaSelf.inspect(stream,Files.size(input))!=PlainVitaSelf.Kind.CONTIGUOUS)
                        throw new IOException("Linked update executable is not a supported decrypted Vita3K SELF.");
                }
                PlainVitaSelf.extract(input,patch.resolve("eboot.bin.elf"),this::checkCancelled);
            }else if(executable!=VitaExecutable.RAW_ELF&&executable!=VitaExecutable.SIDECAR_ELF)
                throw new IOException("Linked update executable is not compatible.");
            if(!Files.exists(patch.resolve("eboot.bin.elf"),local))
                Files.deleteIfExists(app.resolve("eboot.bin.elf")); // stale sidecar, transaction stage only
        }else if(Files.exists(patch.resolve("eboot.bin.elf"),local))
            throw new IOException("Update executable sidecar has no matching executable.");
        try(var paths=Files.walk(patch)){
            var iterator=paths.iterator();
            while(iterator.hasNext()){
                checkCancelled();
                Path source=iterator.next();if(source.equals(patch))continue;
                Path relative=patch.relativize(source),dest=app.resolve(relative).normalize();
                if(!dest.startsWith(app)||Files.isSymbolicLink(source)||Files.isSymbolicLink(dest))
                    throw new IOException("Unsafe update entry.");
                String first=relative.getName(0).toString().toLowerCase(java.util.Locale.ROOT);
                if(java.util.Set.of("savedata","savedata0","trophy","trophies","license","addcont","dlc","sce_pfs").contains(first))
                    throw new IOException("Update folder includes unrelated save, license or add-on data.");
                if(Files.isDirectory(source,local)){
                    if(Files.exists(dest,local)&&!Files.isDirectory(dest,local))throw new IOException("Update directory conflicts with a base file.");
                    Files.createDirectories(dest);
                }else if(Files.isRegularFile(source,local)){
                    if(Files.exists(dest,local)&&!Files.isRegularFile(dest,local))throw new IOException("Update file conflicts with a base directory.");
                    Files.createDirectories(dest.getParent());
                    Files.copy(source,dest,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }else throw new IOException("Unsupported update file.");
            }
        }
    }

    private void buildLocked(HostedBuild target, Uri game, Uri license, Uri updatePackage, String updateApproval,
                             android.os.Bundle settingsRebuild,BuildTimings timing,String saveProfile) throws Exception {
        GameDataStorage.recoverMountsLocked(target);
        if(settingsRebuild!=null&&!SettingsRebuildRequest.matches(this,target,settingsRebuild))
            throw new IOException("The reviewed settings rebuild is stale.");
        preflight(target, game, updatePackage,settingsRebuild!=null);
        checkCancelled();
        GameDataStorage.requireAvailable(target);
        FirmwareStore firmware = new FirmwareStore(this);
        if (!target.canBuild() || !firmware.ready()) throw new IOException("Set up firmware before building.");
        if (target.ready() && updatePackage == null && settingsRebuild==null) {
            timing.skipReady();
            return;
        }
        boolean imported = target.hasData();
        boolean upgrade = imported && updatePackage != null;
        GameUpdateReview.Installed updateBase = upgrade
                ? GameUpdateReview.installed(target.root, target.titleId, true) : null;
        if (updatePackage != null) {
            if (!HostedBuild.experimentalEnabled(this) || !supportsGameLicense(this)
                    || PreparedBuildRequest.preparedOnly(this) || PreparedPlay.ownsSlot(target.root))
                throw new IOException("This builder lacks update support.");
            if (upgrade) {
                var offered = new LibraryFiles(this).updateMetadata(updatePackage);
                String reviewed = GameUpdateReview.approvalToken(target.titleId, updateBase, offered);
                if (reviewed == null || !reviewed.equals(updateApproval))
                    throw new IOException("The installed revision or update changed. Review the update again.");
            }
            target = new HostedBuild(this, target.titleId, target.gameName, target.gameVersion, true);
        }
        if (!imported && game == null) throw new IOException("Choose the " + target.gameName + " game files.");
        LibraryFiles inputs = new LibraryFiles(this);
        boolean folderInput = !imported && inputs.buildFolder(game);
        boolean canPrepareSelf = supportsGameLicense(this);
        if (getFilesDir().getUsableSpace() < BuildPreflight.REQUIRED_SPACE_BYTES) {
            throw new IOException("Free up at least 2 GB of internal storage.");
        }
        // Existing title lock is still held; even a save-only title can have
        // progress. Do not snapshot other profiles or rotate their backups.
        if (!saveProfile.equals(UserProfiles.activeId(this)))
            throw new IOException("The active save profile changed. Review the build again.");
        update(Stage.FIRMWARE, "Verifying a private save safety backup", -1);
        try {
            new HostedSaves(getFilesDir(), target.titleId, saveProfile).backupBeforeBuildLocked();
        } catch (IOException unavailable) {
            throw new IOException("Could not verify the pre-build save backup. Game and saves were kept.", unavailable);
        }
        checkCancelled();
        if (!saveProfile.equals(UserProfiles.activeId(this)))
            throw new IOException("The active save profile changed. Review the build again.");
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
            pauseControl.attachMarker(work.resolve("user-paused"));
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
                    inputs.copyTree(game, app0, target.dataLimit(app0), 65_536, this::copiedBytes, this::copiedFileCount);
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
                            target.experimental() ? null : target.dataId(), target.dataLimit(app0),
                                    this::copiedBytes, this::copiedFileCount);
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
                if(updatePackage!=null&&inputs.updateFolder(updatePackage)){
                    if(!upgrade)throw new IOException("Install the matching base game before importing a decrypted update folder.");
                    update(Stage.GAME,"Staging linked decrypted update folder",-1);
                    Path patch=Files.createDirectory(work.resolve("reviewed-update-folder"));
                    long budget=Math.min(target.dataLimit(app0),work.toFile().getUsableSpace()-512L*1024*1024);
                    if(budget<=0)throw new IOException("Free space for the staged update folder.");
                    inputs.copyReviewedUpdateTree(updatePackage,patch,budget,this::copiedBytes);
                    GameUpdateReview.Revision stagedUpdate;
                    try(var meta=Files.newInputStream(patch.resolve("sce_sys/param.sfo"),java.nio.file.LinkOption.NOFOLLOW_LINKS)){
                        stagedUpdate=GameUpdateReview.read(StreamReads.read(meta,128*1024+1));
                    }
                    String reviewed=GameUpdateReview.approvalToken(target.titleId,updateBase,stagedUpdate);
                    if(reviewed==null||!reviewed.equals(updateApproval))throw new IOException("The staged folder differs from the approved update revision.");
                    prepareDecryptedUpdate(patch,app0);
                    // Source is already decrypted; only validate/prepare the private staged game.
                    run(tools,work,log,"prepare_game.sh",bin.resolve("libvita_python.so"),tools,app0,
                            Paths.get(target.titleId),licenseFile);
                    GameUpdateReview.Revision stagedResult;
                    try(var meta=Files.newInputStream(app0.resolve("sce_sys/param.sfo"),java.nio.file.LinkOption.NOFOLLOW_LINKS)){
                        stagedResult=GameUpdateReview.read(StreamReads.read(meta,128*1024+1));
                    }
                    if(stagedResult==null||!target.titleId.equals(stagedResult.title())
                            ||!stagedUpdate.version().equals(stagedResult.version())
                            ||!stagedUpdate.contentId().equals(stagedResult.contentId()))
                        throw new IOException("The staged game does not contain the reviewed folder update.");
                }else if (updatePackage != null) {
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
                    // Re-check the exact PKG copied into scratch before using the
                    // existing transaction/installer. A stale review cannot replace a build.
                    var stagedUpdate = LibraryFiles.stagedUpdateMetadata(archive);
                    if (upgrade) {
                        String checked = GameUpdateReview.approvalToken(target.titleId, updateBase, stagedUpdate);
                        if (checked == null || !checked.equals(updateApproval))
                            throw new IOException("The staged update differs from the approved revision.");
                    } else if (GameUpdateReview.compare(target.titleId, null, stagedUpdate)
                            != GameUpdateReview.Candidate.REVIEWED) {
                        throw new IOException("The staged package is not a verified update for this title.");
                    }
                    run(tools, work, log, "prepare_game.sh", bin.resolve("libvita_python.so"), tools,
                            app0, Paths.get(target.titleId), licenseFile, Paths.get("--update"), archive);
                    // The installer must actually publish the reviewed metadata to
                    // the staged game, not just return success.
                    GameUpdateReview.Revision stagedResult;
                    try (var input = Files.newInputStream(app0.resolve("sce_sys/param.sfo"))) {
                        stagedResult = GameUpdateReview.read(StreamReads.read(input, 128 * 1024 + 1));
                    }
                    if (stagedResult == null || !target.titleId.equals(stagedResult.title())
                            || !stagedUpdate.version().equals(stagedResult.version())
                            || (!stagedUpdate.contentId().isEmpty()
                                && !stagedUpdate.contentId().equals(stagedResult.contentId())))
                        throw new IOException("The staged game does not contain the reviewed update revision.");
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
            int linkMode = settingsRebuild==null
                    ?graphics.getInt("game." + target.titleId + ".guest_lto", graphics.getInt("guest_lto", 1))
                    :settingsRebuild.getInt(SettingsRebuildRequest.LTO);
            int layout=settingsRebuild==null
                    ?graphics.getInt("game."+target.titleId+".guest_profile",graphics.getInt("guest_profile",1))
                    :settingsRebuild.getInt(SettingsRebuildRequest.LAYOUT);
            Path optimization = Paths.get(linkMode == 2 ? "thin" : "standard");
            prepareLayout(sources, target.titleId,layout);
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
                    cpus, memory.availMem, optimization,layout);
            checkCancelled();
            Path shaders = work.resolve("shaders.bin");
            int mode = settingsRebuild==null?ShaderPreparation.buildMode(this, target.titleId):settingsRebuild.getInt(SettingsRebuildRequest.SHADERS);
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
            synchronized (pauseControl) {
                waitForResume();
                // Publication is transactional and is not a pause point once started.
                timing.mark(BuildTimings.Phase.VERIFY_PUBLISH, SystemClock.elapsedRealtime());
                update(Stage.INSTALL, "Verifying and installing the title’s build", -1);
            }
            if (!saveProfile.equals(UserProfiles.activeId(this)))
                throw new IOException("The active save profile changed. Review the build again.");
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
            if(settingsRebuild!=null){
                // Revalidate profile, reviewed old build, and options while
                // holding the title lock. No original app0 or save is replaced.
                if(!SettingsRebuildRequest.matches(this,target,settingsRebuild)
                        ||!buildIdentity.equals(settingsRebuild.getString("marker")))
                    throw new IOException("Settings, guest files or runtime changed while compiling; the existing build was kept.");
                checkCancelled();
                GameUpdate.replaceModules(target.root,module);
                new VitaNativeStorage(this).syncBuildLocked(target);
                ShaderCache.publish(this,target.titleId,shaders);
                SettingsRebuildRequest.complete(this,target,settingsRebuild);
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
            pauseControl.clearMarker();
            if (gameStage != null) HostedBuild.remove(gameStage);
            HostedBuild.remove(work);
        }
    }

    private boolean buildExistingFinalFantasyEngine(HostedBuild target, BuildTimings timing) throws Exception {
        timing.mark(BuildTimings.Phase.PREFLIGHT, SystemClock.elapsedRealtime());
        try (var lock = new HostedSaves(getFilesDir(), target.titleId).openPatchBuildSession()) {
            if (!GameExecRoute.TITLE.equals(target.titleId) || !target.ready() || !target.experimental())
                throw new PatchBuildRefused("Keep the existing Final Fantasy build installed first.");
            GameDataStorage.requireAvailable(target);
            Path app = target.fs.resolve("app0");
            Path eboot = app.resolve("eboot.bin.elf");
            if (!Files.isRegularFile(eboot, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !GameExecRoute.matchesInput(target.titleId, eboot, app))
                throw new PatchBuildRefused("The matching prepared US Final Fantasy executables are not installed.");
            if (getFilesDir().getUsableSpace() < BuildPreflight.REQUIRED_SPACE_BYTES)
                throw new PatchBuildRefused("Free at least 2 GB of internal storage for the engine build.");
            String identity = GameExecRoute.stockMarker(target.root);
            Path work = Files.createTempDirectory(target.root, ".build-");
            FreeSpaceCleanup.markWorkspace(this, work);
            try {
                pauseControl.attachMarker(work.resolve("user-paused"));
                // Use prepared inputs read-only; never run game import/update
                // or the stock game's publication or save-recovery operations.
                Path firmware = Files.createDirectory(work.resolve("firmware"));
                Path tools = Files.createDirectory(work.resolve("tools"));
                Path bin = Paths.get(getApplicationInfo().nativeLibraryDir);
                Path log = target.root.resolve("exec-engine.log");
                update(Stage.FIRMWARE, "Preparing the existing firmware for the engine", -1);
                new FirmwareStore(this).read().extractTo(firmware);
                unpackTools(tools, false);
                Path compiler = work.resolve("compile_guest.py");
                try (var input = getAssets().open("build/compile_guest.py")) { Files.copy(input, compiler); }
                var args = java.util.List.of(bin.resolve("libvita_python.so"),
                        tools.resolve("nativ"), tools.resolve("packs"), Paths.get(target.titleId),
                        Paths.get("any"), eboot, firmware, work.resolve("unused"), app);
                var memory = new ActivityManager.MemoryInfo();
                getSystemService(ActivityManager.class).getMemoryInfo(memory);
                timing.mark(BuildTimings.Phase.GUEST_GENERATION, SystemClock.elapsedRealtime());
                return buildFinalFantasyEngine(target, args, tools, work, log, bin, compiler,
                        Runtime.getRuntime().availableProcessors(), memory.availMem, Paths.get("standard"), identity);
            } finally {
                pauseControl.clearMarker();
                timing.mark(BuildTimings.Phase.CLEANUP, SystemClock.elapsedRealtime());
                HostedBuild.remove(work);
            }
        }
    }

    private boolean buildFinalFantasyEngine(HostedBuild target, java.util.List<Path> stockArgs,
                                         Path tools, Path work, Path log, Path bin, Path compiler,
                                         int cpus, long memory, Path optimization, String identity) throws IOException, InterruptedException {
        Path root = target.modules.getParent();
        Path installed = root.resolve(GameExecRoute.ENGINE);
        Path previous = root.resolve(GameExecRoute.PREVIOUS_ENGINE);
        if (Files.notExists(installed, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && Files.isDirectory(previous, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            HostedBuild.move(previous, installed);
        }
        try {
            BuildArchiveIdentity.checkMarker(installed, identity);
            GameExecRoute.checkRecipe(installed);
            GameExecRoute.checkRuntime(installed, bin.resolve("libmain.so"));
            PatchLaunchSpec.readFinalFantasyEngine(installed, root);
            return true;
        } catch (IOException stale) {
            // Compile into a private work directory. Keep both stock and any
            // previous engine unchanged until the new pack passes checks.
        }
        if (Files.exists(previous, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("A previous Final Fantasy engine is still retained; no engine was replaced.");
        Path generation = work.resolve("ffx-engine-generation");
        Path output = Files.createDirectory(work.resolve("ffx-engine-output"));
        var args = new java.util.ArrayList<>(stockArgs);
        args.set(7, generation);
        args.add(Paths.get(GameExecRoute.PROGRAM));
        update(Stage.ANALYZE, "Preparing Final Fantasy's gameplay executable", -1);
        run(tools, work, log, "generate_guest.sh", args.toArray(new Path[0]));
        Path sources = generation.resolve("library/decrypted/" + target.titleId + "/recomp");
        for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
        prepareLayout(sources, target.titleId);
        update(Stage.COMPILE, "Building Final Fantasy's gameplay engine", -1);
        run(tools, work, log, "compile_guest.py", bin.resolve("libvita_python.so"), compiler,
                bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources, bin.resolve("libmain.so"),
                Paths.get(GameExecRoute.LIBRARY), output, Paths.get(Integer.toString(cpus)),
                Paths.get(Long.toString(memory)), optimization);
        try (var images = Files.newDirectoryStream(sources, "*.img")) {
            for (Path image : images) {
                checkCancelled();
                Files.copy(image, output.resolve(image.getFileName()));
            }
        }
        Files.copy(sources.resolve("launch.txt"), output.resolve("launch.txt"));
        PatchLaunchSpec.readFinalFantasyEngine(output, root);
        Files.write(output.resolve(BuildArchiveIdentity.MARKER),
                (identity + "\n").getBytes(StandardCharsets.US_ASCII));
        GameExecRoute.writeRuntime(output, bin.resolve("libmain.so"));
        GameExecRoute.writeRecipe(output);
        checkCancelled();
        if (Files.exists(previous, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("A previous Final Fantasy engine is still retained; no engine was replaced.");
        // Keep the backup outside disposable work so a failed restore cannot erase it.
        if (Files.exists(installed, java.nio.file.LinkOption.NOFOLLOW_LINKS)) HostedBuild.move(installed, previous);
        try {
            HostedBuild.move(output, installed);
        } catch (IOException publishFailed) {
            if (Files.exists(previous, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                try { HostedBuild.move(previous, installed); }
                catch (IOException restoreFailed) { publishFailed.addSuppressed(restoreFailed); }
            }
            throw publishFailed;
        }
        return false;
    }

    private void buildVariants(HostedBuild target, Path app0, Path eboot, Path firmware, java.util.List<Path> stockArgs,
                               Path tools, Path work, Path log, Path module, Path bin, Path compiler,
                               int cpus, long memory, Path optimization,int layout) throws IOException {
        try {
            for (GamePatches.Patch patch : GamePatches.matching(this, target, app0, firmware)) {
                // A normal stock build must never request remote optional bytes.
                // Missing/corrupt optional payloads do not affect stock output.
                if (!GamePatches.cached(this, patch)) {
                    appendPatchLog(log, "Optional patch not cached: " + patch.id());
                    continue;
                }
                Path variant = Files.createDirectory(work.resolve(patch.id()));
                try {
                    update(Stage.ANALYZE, "Verifying the cached " + patch.fps() + " FPS patch", -1);
                    Path executable = GamePatches.apply(this, patch, eboot, variant.resolve("patched.elf"));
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
                    prepareLayout(sources, target.titleId,layout);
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
        prepareLayout(sources,title,layout);
    }
    private void prepareLayout(Path sources,String title,int layout)throws IOException {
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
        lastWorkerReportAt = now;
        if (copySizeLabel == null || now - lastCopyUpdate >= 1000) {
            lastCopyUpdate = now;
            copySizeLabel = android.text.format.Formatter.formatShortFileSize(this, bytes) + " copied";
            reportCopyProgress();
        }
    }

    private void copiedFileCount(long files) {
        copyFiles = files;
        reportCopyProgress();
    }

    private void reportCopyProgress() {
        String count = copyFiles == 0 ? "" : copyFiles + (copyFiles == 1 ? " file copied" : " files copied");
        String detail = copySizeLabel == null ? count : count.isEmpty() ? copySizeLabel : count + " (" + copySizeLabel + ")";
        update(Stage.GAME, detail, -1);
    }

    private void run(Path tools, Path work, Path log, String script, Path... arguments)
            throws IOException, InterruptedException {
        run(tools, work, log, script, null, arguments);
    }

    private void applyPreparedProgress(PreparedCompilerProgress.Event event, BuildTimings timing) {
        if (event == null) return;
        if (event.compileStarted() && timing != null)
            timing.mark(BuildTimings.Phase.PREPARED_COMPILE_LINK, SystemClock.elapsedRealtime());
        if (event.label() == null) return;
        var stage = switch (event.phase()) {
            case ANALYZE -> Stage.ANALYZE;
            case TRANSLATE -> Stage.TRANSLATE;
            case COMPILE -> Stage.COMPILE;
            case LINK -> Stage.LINK;
        };
        update(stage, event.label(), event.scale());
    }

    private void run(Path tools, Path work, Path log, String script, BuildTimings primaryTiming, Path... arguments)
            throws IOException, InterruptedException {
        runWithPackagePhase(tools, work, log, script, primaryTiming, null, arguments);
    }

    private void runWithPackagePhase(Path tools, Path work, Path log, String script, BuildTimings primaryTiming,
                                     PkgInstallerDiagnostics.Phase packagePhase, Path... arguments)
            throws IOException, InterruptedException {
        boolean prepared = script.equals("compile_guest.py") && arguments.length > 2
                && "--prepared".equals(arguments[2].toString());
        ProcessBuilder command;
        if (prepared) {
            command = PreparedCompilerCommand.create(Paths.get(getApplicationInfo().nativeLibraryDir),
                    tools, work, arguments);
            PreparedCompilerCommand.enableCache(command, getCacheDir().toPath(), activeTitle);
        } else {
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
        command = new ProcessBuilder(words).directory(work.toFile()).redirectErrorStream(true);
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
        }
        if (script.equals("compile_guest.py")) {
            if (!prepared) {
                command.environment().put("VITA_BUILD_PAUSE_FILE", work.resolve("user-paused").toString());
                command.environment().put("VITA_OBJECT_CACHE",
                        getCacheDir().toPath().resolve("guest-objects").toString());
                command.environment().put("VITA_OBJECT_CACHE_LOCK",
                        getCacheDir().toPath().resolve(FreeSpaceFiles.OBJECT_LOCK).toString());
            }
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
        if (prepared) {
            runPreparedCompiler(command, log, primaryTiming);
            return;
        }
        // Validate the explicit installer phase before starting a process.
        var packageDiagnostics = packagePhase == null ? null : new PkgInstallerDiagnostics(packagePhase);
        waitForResume();
        Process process = command.start();
        synchronized (AndroidBuildService.class) {
            activeProcess = process;
            if (cancelled) stopProcess();
        }
        boolean shaderStorageFailure = false;
        // Package diagnostics belong to this process, not its shared scratch log.
        int compiled = 0;
        int sourceCount = 0;
        boolean structuredCompile = false;
        String workers = "";
        boolean finished = false;
        try (var input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                var output = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
            // Do not permit child tools to start until cancellation can reach the process group.
            BuildProcessHandshake.start(input, process.getOutputStream(), group -> {
                synchronized (AndroidBuildService.class) {
                    activeGroup = group;
                    checkCancelled();
                }
            }, this::checkCancelled);
            for (String line; (line = input.readLine()) != null; ) {
                if (packageDiagnostics != null) packageDiagnostics.accept(line);
                if (script.equals(ShaderPreparation.SCRIPT) && BuildWorkspaceFiles.noSpace(line))
                    shaderStorageFailure = true;
                output.write(line);
                output.newLine();
                output.flush();
                if (!line.isBlank()) lastWorkerReportAt = SystemClock.elapsedRealtime();
                if (line.startsWith("VN_FILE_PROGRESS ")) {
                    var count = BuildFileProgress.parse(line);
                    if (count != null) {
                        boolean generator = script.equals("generate_guest.sh");
                        if (generator && count.phase().equals("analyze"))
                            update(Stage.ANALYZE, count.label(), count.scale());
                        else if (generator && count.phase().equals("translate"))
                            update(Stage.TRANSLATE, count.label(), count.scale());
                        else if (script.equals("compile_guest.py") && count.phase().equals("compile")) {
                            structuredCompile = true;
                            update(Stage.COMPILE, count.label() + (workers.isEmpty() ? "" : " · " + workers), count.scale());
                        }
                    }
                    continue;
                }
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
                    pauseControl.compilerCheckpoint(line.equals("VITA_BUILD_PAUSED"));
                    refreshProgressNotification(status(activeTitle));
                    continue;
                }
                if (script.equals("generate_guest.sh") && line.matches("Analyzing PCS[A-I][0-9]{5}")) {
                    update(Stage.ANALYZE, "Reading executable and firmware functions", -1);
                } else if (script.equals("generate_guest.sh") && line.matches("Generating PCS[A-I][0-9]{5} native sources")) {
                    update(Stage.TRANSLATE, "Generating native C and guest memory images", -1);
                } else if (script.equals("precompile_shaders.py") && line.startsWith("Shader scan ")) {
                    update(Stage.LINK, "Translating game shaders · " + line.substring(12), -1);
                } else if (script.equals("compile_guest.py")) {
                    if (line.matches("Compiling [0-9]{1,7} native files")) {
                        sourceCount = Integer.parseInt(line.split(" ")[1]);
                        compiled = 0;
                        if (!structuredCompile && sourceCount > 0)
                            update(Stage.COMPILE, "0/" + sourceCount + " files compiled", 0);
                    } else if (line.startsWith("Optimizing linked ARM64")) {
                        update(Stage.LINK, "Optimizing ARM64 functions across files", -1);
                    } else if (line.startsWith("ThinLTO ")) {
                        update(Stage.COMPILE, "Using standard compilation instead of ThinLTO", -1);
                    } else if (line.startsWith("Compiler workers: ")) {
                        workers = line.substring("Compiler workers: ".length());
                        if (!structuredCompile) update(Stage.COMPILE,
                                (sourceCount == 0 ? "" : compiled + "/" + sourceCount + " files compiled · ") + workers,
                                sourceCount == 0 ? -1 : (int) (1000L * compiled / sourceCount));
                    } else if (!structuredCompile && compiled < sourceCount && line.startsWith("Compiled ")) {
                        compiled++;
                        update(Stage.COMPILE, compiled + "/" + sourceCount + " files compiled"
                                + (workers.isEmpty() ? "" : " · " + workers),
                                (int) (1000L * compiled / sourceCount));
                    } else if (line.equals("Linking native module")) {
                        update(Stage.LINK, "Combining the compiled files into the Android library", -1);
                    }
                }
            }
            checkCancelled();
            int exitCode = process.waitFor();
            checkCancelled();
            if (exitCode != 0 && shaderStorageFailure)
                throw new BuildWorkspaceFiles.Full("Not enough storage to prepare shaders.");
            if (exitCode != 0) throw new ToolExit(exitCode, packageDiagnostics == null ? "" : packageDiagnostics.report());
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

    private void runPreparedCompiler(ProcessBuilder command, Path log, BuildTimings primaryTiming)
            throws IOException, InterruptedException {
        boolean[] storageFailure = {false};
        var progress = new PreparedCompilerProgress();
        var compilerDiagnostics = new PreparedCompilerDiagnostics();
        int exitCode = PreparedCompilerProcess.run(command, log, new PreparedCompilerProcess.Owner() {
            @Override public void awaitReady() throws IOException, InterruptedException {
                waitForResume();
            }

            @Override public void opened(Process process) {
                synchronized (AndroidBuildService.class) {
                    activeProcess = process;
                    if (cancelled) stopProcess();
                }
            }

            @Override public void registerGroup(int group) throws IOException {
                synchronized (AndroidBuildService.class) {
                    activeGroup = group;
                    checkCancelled();
                }
            }

            @Override public void checkCancelled() throws IOException {
                AndroidBuildService.this.checkCancelled();
            }

            @Override public void closed(boolean successful) {
                synchronized (AndroidBuildService.class) {
                    if (!successful) stopProcess();
                    activeGroup = 0;
                    activeProcess = null;
                }
            }
        }, line -> {
            compilerDiagnostics.accept(line);
            if (line.matches("VN_IMPORTS v1 functions=[0-9]{1,5} variables=[0-9]{1,3} unmapped=[0-9]{1,5}")
                    || line.matches("VN_TRANSLATION v1 instructions=[0-9]{1,10} unsupported=[0-9]{1,10} parts=[0-9]{1,2}")
                    || line.matches("VN_UNSUPPORTED v1 count=[0-9]{1,10} mnemonic=[a-z][a-z0-9.]{0,30}")) {
                android.util.Log.i("VitaCompilerImport", line);
                return;
            }
            if (BuildWorkspaceFiles.noSpace(line)) storageFailure[0] = true;
            if (!line.isBlank()) lastWorkerReportAt = SystemClock.elapsedRealtime();
            if (line.startsWith("VN_FILE_PROGRESS ")) {
                applyPreparedProgress(progress.accept(line), primaryTiming);
                return;
            }
            if (line.startsWith("VN_COMPILE_TIMING ") && line.matches(
                    "VN_COMPILE_TIMING v1 mode=(standard|thin)( [a-z_]+=[a-z0-9]+)+")) {
                if (primaryTiming != null) primaryTiming.compilerReport(line);
                android.util.Log.i("VitaBuildTiming", line);
                return;  // A successful compiler timing is not an error or progress message.
            }
            if (line.startsWith("VN_OBJECT_CACHE ")) {
                if (primaryTiming != null) primaryTiming.objectCacheReport(line);
                return;
            }
            if (command.environment().containsKey("VITA_QA_WORKER_CAP")
                    && line.matches("VN_WORKER_TIMING v1 cpu_slots=[0-9]+ cap=[23] effective=[0-9]+"
                        + " peak=[0-9]+ min_free_mib=[0-9]+ known_free=[01] missing=[0-9]+"
                        + " budget_mib=[0-9]+ reserved_mib=[0-9]+ cap_wait_ms=[0-9]+"
                        + " budget_wait_ms=[0-9]+ live_wait_ms=[0-9]+ both_wait_ms=[0-9]+")) {
                android.util.Log.i("VitaBuildTiming", line);
                return;
            }
            if (command.environment().containsKey("VITA_QA_COLD_PROFILE") && (
                    line.matches("VN_COLD_TIMING v1 slots=[0-9]+ peak=[0-9]+ samples=[0-9]+ omitted=[0-9]+"
                        + " min_free_mib=[0-9]+ known_free=[01] missing=[0-9]+ budget_mib=[0-9]+"
                        + " reserved_mib=[0-9]+ occupied_slot_ms=[0-9]+ pending_empty_slot_ms=[0-9]+"
                        + " cap_wait_ms=[0-9]+ budget_wait_ms=[0-9]+ live_wait_ms=[0-9]+ both_wait_ms=[0-9]+"
                        + " drain_wait_ms=[0-9]+ paused_wait_ms=[0-9]+")
                    || line.matches("VN_COLD_OBJECT v1 seq=[0-9]+ source_bucket_kib=[0-9]+"
                        + " reserve_mib=[0-9]+ observed_ms=[0-9]+"))) {
                android.util.Log.i("VitaBuildTiming", line);
                return;
            }
            if (command.environment().containsKey("VITA_QA_PEAK_MEMORY")
                    && (line.matches("VN_RSS_TIMING v1 frames=[0-9]+ complete_frames=[0-9]+"
                            + " probe_ms=[0-9]+ peak_complete_rss_kib=[0-9]+")
                        || line.matches("VN_RSS_OBJECT v1 seq=[0-9]+ ticks=[0-9]+ root_ticks=[0-9]+"
                            + " complete_ticks=[0-9]+ root_hwm_kib=[0-9]+ tree_peak_rss_kib=[0-9]+"
                            + " descendants=[0-9]+"))) {
                if (primaryTiming != null && line.startsWith("VN_RSS_TIMING "))
                    primaryTiming.compilerMemoryReport(line);
                android.util.Log.i("VitaBuildTiming", line);
                return;
            }
            if ((line.equals("VITA_BUILD_PAUSED") || line.equals("VITA_BUILD_RESUMED"))) {
                pauseControl.compilerCheckpoint(line.equals("VITA_BUILD_PAUSED"));
                refreshProgressNotification(status(activeTitle));
                return;
            }
            applyPreparedProgress(progress.accept(line), primaryTiming);
        });
        if (exitCode != 0 && storageFailure[0])
            throw new BuildWorkspaceFiles.Full("Not enough storage for the prepared compiler.");
        if (exitCode != 0) {
            String diagnostic = compilerDiagnostics.report();
            android.util.Log.e("VitaCompilerDiagnostic", diagnostic.replace('\n', ' '));
            throw new ToolExit(exitCode, diagnostic);
        }
    }

    private static final class ToolExit extends IOException {
        final int code;
        final String diagnostic;
        ToolExit(int code) { this(code, ""); }
        ToolExit(int code, String diagnostic) {
            super("Build tool exited with code " + code + ".");
            this.code = code;
            this.diagnostic = diagnostic;
        }
    }

    static boolean supportsPup(android.content.Context context) {
        return PreparedBuildRequest.preparedOnly(context) ? FirmwareStore.supportsPreparedPup(context)
                : hasMarker(context, "firmware-pup.txt");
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
