package dev.vitanative.library;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;

/** Explicit, private pre-SDL dispatcher. The game receives a one-use in-memory ticket, never a filesystem path. */
public final class PatchPlayActivity extends Activity {
    public static final String TICKET = "vita_patch_ticket";
    private static final String GAME = "org.projectnativ.app.PatchedNativActivity";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final PatchLaunchTicket<Prepared> TICKETS = new PatchLaunchTicket<>();
    private Thread worker;
    private volatile boolean stopped;

    public record Prepared(PatchLaunchRoute route, PatchLaunchSpec config, String title, String profile, String selection, Bundle overlay) implements AutoCloseable {
        public java.util.List<String> arguments() { return config.arguments(); }
        public java.util.Map<String, String> environment() { return config.environment(); }
        @Override public void close() throws IOException { route.close(); }
    }

    public static Prepared take(String candidate) {
        return TICKETS.take(candidate);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        var message = new TextView(this);
        message.setPadding(28, 28, 28, 28);
        message.setText(R.string.patch_play_preparing);
        setContentView(message);
        String title = getIntent().getStringExtra("title_id");
        String profile = getIntent().getStringExtra("profile");
        String selection = getIntent().getStringExtra("selection");
        if (saved != null || TICKETS.busy() || title == null || !PatchPlans.TITLE.matcher(title).matches()
                || profile == null || !profile.matches("[a-z0-9-]{1,64}") || selection == null
                || !selection.matches("[a-f0-9]{64}")) {
            refuse(getString(R.string.patch_play_close_current));
            return;
        }
        worker = new Thread(() -> prepare(title, profile, selection), "vita-patched-preflight");
        worker.start();
    }

    private void checkpoint() throws InterruptedException {
        if (stopped || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private void prepare(String title, String profile, String selection) {
        PatchLaunchRoute route = null;
        try {
            var target = new HostedBuild(this, title);
            route = PatchLaunchRoute.open(getFilesDir().toPath(), profile, title, selection,
                    null, target.moduleName,
                    () -> PatchBuildIdentity.read(this, target, profile, selection, this::checkpoint).fingerprint(),
                    this::checkpoint);
            var config = route.prepare(this::checkpoint);
            PatchBuildIdentity.selected(this, profile, title, selection);
            checkpoint();
            Bundle overlay = QuickSettingsProvider.patchedOverlay(this, title, profile);
            checkpoint();
            var prepared = new Prepared(route, config, title, profile, selection, overlay);
            // The worker owns the route until the main looper accepts the handoff.
            if (MAIN.post(() -> dispatch(prepared))) route = null;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            MAIN.post(() -> {
                if (!stopped && !isFinishing()) refuse(getString(R.string.patch_play_interrupted));
            });
        } catch (IOException | RuntimeException invalid) {
            MAIN.post(() -> {
                if (!stopped && !isFinishing()) refuse(invalid instanceof IOException ? invalid.getMessage() : getString(R.string.patch_play_failed));
            });
        } finally {
            close(route);
        }
    }

    private void dispatch(Prepared prepared) {
        if (stopped || isFinishing()) {
            close(prepared);
            return;
        }
        String oneUse = TICKETS.offer(prepared);
        if (oneUse == null) { close(prepared); refuse(getString(R.string.patch_play_busy)); return; }
        if (!MAIN.postDelayed(() -> close(TICKETS.discard(oneUse)), 15000)) {
            close(TICKETS.discard(oneUse));
            refuse(getString(R.string.patch_play_start_failed));
            return;
        }
        try {
            var launch = new Intent().setClassName(this, GAME).putExtra(TICKET, oneUse);
            var graphics = new Bundle();
            graphics.putInt("fps_overlay", setting(prepared.overlay(), "fps_overlay", 1));
            launch.putExtra("dev.vitanative.graphics.v1", graphics);
            for (String key : new String[]{"hud_position", "hud_size", "hud_opacity"})
                launch.putExtra("vita_" + key, setting(prepared.overlay(), key, key.equals("hud_position") ? 1 : 2));
            startActivity(launch);
            finish();
        } catch (RuntimeException unavailable) {
            close(TICKETS.discard(oneUse));
            refuse(getString(R.string.patch_play_start_failed));
        }
    }

    private static int setting(Bundle values, String key, int fallback) {
        return Integer.parseInt(values.getString(key, Integer.toString(fallback)));
    }

    private void refuse(String text) {
        Toast.makeText(this, text == null ? getString(R.string.patch_play_build_exact) : text, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onStop() {
        cancelVerification();
        super.onStop();
        // A stopped verifier cannot resume. Return to the library so an explicit
        // Play patched retry creates a fresh activity and verifies a fresh ticket.
        if (!isFinishing()) finish();
    }

    @Override protected void onDestroy() {
        cancelVerification();
        super.onDestroy();
    }

    private void cancelVerification() {
        stopped = true;
        Thread pending = worker;
        worker = null;
        if (pending != null) pending.interrupt();
        // Any queued Prepared still goes through dispatch, which closes it when
        // stopped. Do not revoke a ticket offered by a successful game dispatch.
    }

    private static void close(AutoCloseable value) {
        if (value != null) try { value.close(); } catch (Exception ignored) {}
    }
}
