package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.AtomicFile;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.json.JSONObject;

/** Local, exact-scope safety latch for custom-driver startup failures.
 * A launcher crash, normal exit, background kill or later gameplay crash is
 * not proof that a particular custom driver caused initialization failure. */
public final class DriverLaunchRecovery {
    public static final String SCOPE = "vita_driver_attempt_scope", TOKEN = "vita_driver_attempt_token";
    public static final String REVISION = "vita_verified_driver_revision";
    private static final long STARTUP_WINDOW_MS = 120000;
    private static final String DIR = "driver-launch-recovery";
    public record Attempt(String scope, String token) {}
    private DriverLaunchRecovery() {}

    public static boolean loaderAvailable(Context context) {
        return new File(context.getApplicationInfo().nativeLibraryDir, "libnativ_vulkan.so").isFile();
    }

    static boolean validRevision(String revision) {
        return revision != null && revision.matches("[A-Za-z0-9+/]{43}=");
    }

    private static boolean id(String value) { return value != null && value.matches("[a-f0-9]{32}"); }

    static String scope(Context context, String profile, String title, String edition, String revision) {
        if (profile == null || !("default".equals(profile) || profile.matches("[a-f0-9-]{36}"))
                || !HostedBuild.validTitle(title) || edition == null || !edition.matches("[0-9]{1,4}\\.[0-9]{1,2}")
                || !validRevision(revision)) return null;
        try {
            long version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
            String identity = profile + "\n" + title + "\n" + edition + "\n" + revision + "\n"
                    + version + "\n" + Build.FINGERPRINT;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int n = 0; n < 16; n++) hex.append(String.format(java.util.Locale.ROOT, "%02x", digest[n] & 255));
            return hex.toString();
        } catch (Exception invalid) { return null; }
    }

    private static String scope(Activity activity, String title, String revision) {
        var intent = activity.getIntent();
        return scope(activity, intent.getStringExtra("vita_profile"), title,
                intent.getStringExtra("vita_cache_version"), revision);
    }

    private static AtomicFile file(Context context, String kind, String scope) throws IOException {
        if (!id(scope) || !("attempt".equals(kind) || "failed".equals(kind))) throw new IOException("Invalid driver marker.");
        File folder = new File(context.getFilesDir(), DIR);
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("Driver marker folder unavailable.");
        return new AtomicFile(new File(folder, kind + "-" + scope + ".json"));
    }

    private static synchronized JSONObject read(Context context, String kind, String scope) {
        if (!id(scope)) return null;
        try (var in = file(context, kind, scope).openRead()) {
            byte[] bytes = StreamReads.read(in, 1025);
            if (bytes.length > 1024) return null;
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception unavailable) { return null; }
    }

    private static synchronized boolean write(Context context, String kind, String scope, JSONObject record) {
        try {
            AtomicFile destination = file(context, kind, scope);
            var out = destination.startWrite();
            try {
                out.write(record.toString().getBytes(StandardCharsets.UTF_8));
                destination.finishWrite(out);
                return true;
            } catch (IOException | RuntimeException failed) { destination.failWrite(out); return false; }
        } catch (IOException | RuntimeException unavailable) { return false; }
    }

    static String blocked(Context context, String scope) {
        JSONObject failure = read(context, "failed", scope);
        if (failure == null || !failure.optBoolean("blocked", false)) return null;
        return switch (failure.optString("phase")) {
            case "import" -> "import";
            case "activate" -> "activate";
            case "early-exit" -> "early-exit";
            default -> "unavailable";
        };
    }

    public static boolean blocked(Activity activity, String title, String revision) {
        return blocked(activity, scope(activity, title, revision)) != null;
    }

    /** Only an explicit subsequent review may clear this exact scope's latch. */
    static synchronized boolean clear(Context context, String scope) {
        if (!id(scope)) return false;
        JSONObject a = read(context, "attempt", scope);
        try {
            if (a != null && !write(context, "attempt", scope, a.put("state", "settled"))) return false;
            return write(context, "failed", scope, new JSONObject().put("blocked", false));
        } catch (org.json.JSONException invalid) { return false; }
    }

    public static Attempt begin(Activity activity, String title, String revision) {
        String scope = scope(activity, title, revision);
        if (scope == null || blocked(activity, scope) != null) return null;
        String token = UUID.randomUUID().toString().replace("-", "");
        try {
            var record = new JSONObject().put("token", token).put("pid", Process.myPid())
                    .put("started", System.currentTimeMillis()).put("state", "starting");
            if (!write(activity, "attempt", scope, record)) return null;
            activity.getIntent().putExtra(SCOPE, scope).putExtra(TOKEN, token);
            DeviceReport.recordGameStage(activity, title, false);
            return new Attempt(scope, token);
        } catch (org.json.JSONException unavailable) { return null; }
    }

    private static synchronized boolean fail(Context context, String scope, String token, String phase) {
        if (!id(scope)) return false;
        try {
            if (!write(context, "failed", scope, new JSONObject().put("blocked", true)
                    .put("token", token).put("phase", phase))) return false;
            var attempt = read(context, "attempt", scope);
            if (attempt != null && token.equals(attempt.optString("token")))
                write(context, "attempt", scope, attempt.put("state", "settled"));
            return true;
        } catch (org.json.JSONException unavailable) { return false; }
    }

    public static boolean importFailed(Context context, String profile, String title, String edition, String revision) {
        String scope = scope(context, profile, title, edition, revision);
        return fail(context, scope, UUID.randomUUID().toString().replace("-", ""), "import");
    }

    public static boolean failed(Activity activity, String title, String revision, String phase) {
        if (!"import".equals(phase) && !"activate".equals(phase)) return false;
        String scope = scope(activity, title, revision);
        String token = activity.getIntent().getStringExtra(TOKEN);
        return fail(activity, scope, id(token) ? token : UUID.randomUUID().toString().replace("-", ""), phase);
    }

    /** Native window/device creation stopped before guest entry. Use the exact
     * live attempt rather than deriving a potentially changed launch identity. */
    public static synchronized boolean nativeStartupFailed(Activity activity, Attempt attempt) {
        if (attempt == null || !id(attempt.scope()) || !id(attempt.token())) return false;
        var state = read(activity, "attempt", attempt.scope());
        if (state == null || !attempt.token().equals(state.optString("token"))
                || !"starting".equals(state.optString("state"))
                || state.optInt("pid", -1) != Process.myPid()) return false;
        return fail(activity, attempt.scope(), attempt.token(), "activate");
    }

    /** Mark startup as successful only after an actual guest frame is observed.
     * Never classify crashes after this point as custom-driver launch failures. */
    public static void observeFirstFrame(Activity activity, Attempt attempt) {
        if (attempt == null) return;
        Handler main = new Handler(Looper.getMainLooper());
        long until = android.os.SystemClock.uptimeMillis() + STARTUP_WINDOW_MS;
        long[] samples = new long[HudFrameSamples.RING_SIZE];
        main.post(new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed() || android.os.SystemClock.uptimeMillis() > until) return;
                var state = read(activity, "attempt", attempt.scope());
                if (state == null || !attempt.token().equals(state.optString("token"))
                        || !"starting".equals(state.optString("state"))) return;
                try {
                    if (GameHud.snapshot(samples) > 0) {
                        if (write(activity, "attempt", attempt.scope(), state.put("state", "ready"))) {
                            activity.getIntent().removeExtra(SCOPE);
                            activity.getIntent().removeExtra(TOKEN);
                            return;
                        }
                    }
                } catch (LinkageError | RuntimeException | org.json.JSONException unavailable) { /* No proof of a frame yet. */ }
                main.postDelayed(this, 400);
            }
        });
    }

    /** Reconcile Android's own exit history; bounded and exact by process, PID, attempt and time. */
    static synchronized void collect(Context context) {
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return;
            for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 32)) {
                if (!(context.getPackageName() + ":game").equals(exit.getProcessName())) continue;
                int reason = exit.getReason();
                if (reason != ApplicationExitInfo.REASON_CRASH && reason != ApplicationExitInfo.REASON_CRASH_NATIVE
                        && reason != ApplicationExitInfo.REASON_INITIALIZATION_FAILURE && reason != ApplicationExitInfo.REASON_ANR) continue;
                byte[] bytes = exit.getProcessStateSummary();
                if (bytes == null || bytes.length > 128) continue;
                String[] parts = new String(bytes, StandardCharsets.US_ASCII).split("\\|");
                if ((parts.length != 7 && (parts.length != 8 || !parts[7].matches("(?:[0-9a-z]{2}|--){8}")))
                        || !HostedBuild.validTitle(parts[0])
                        || !("loading".equals(parts[4]) || "loaded".equals(parts[4]))
                        || !id(parts[5]) || !id(parts[6])) continue;
                var attempt = read(context, "attempt", parts[5]);
                if (attempt == null || !parts[6].equals(attempt.optString("token"))
                        || !"starting".equals(attempt.optString("state")) || attempt.optInt("pid", -1) != exit.getPid()) continue;
                long started = attempt.optLong("started", 0), elapsed = exit.getTimestamp() - started;
                if (started > 0 && elapsed >= 0 && elapsed <= STARTUP_WINDOW_MS)
                    fail(context, parts[5], parts[6], "early-exit");
            }
        } catch (RuntimeException unavailable) { /* Do not guess a failure without Android evidence. */ }
    }
}
