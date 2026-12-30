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
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppInterfaceLanguage.wrap(base));
    }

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
        // This private pre-launch screen reports only actual preparation state:
        // indeterminate work, no invented percentage and no change to ticket/worker lifetime.
        var palette = LibraryTheme.DEFAULT;
        int densityPad = Math.round(24 * getResources().getDisplayMetrics().density);
        var scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(palette.color(BrandColors.BACKGROUND, true));
        var content = new android.widget.LinearLayout(this);
        content.setOrientation(android.widget.LinearLayout.VERTICAL);
        content.setGravity(android.view.Gravity.CENTER);
        content.setPadding(densityPad, densityPad, densityPad, densityPad);
        var progress = new android.widget.ProgressBar(this);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(
                palette.color(BrandColors.HIGHLIGHT, true)));
        progress.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int edge = Math.round(48 * getResources().getDisplayMetrics().density);
        content.addView(progress, new android.widget.LinearLayout.LayoutParams(edge, edge));
        var message = new TextView(this);
        message.setTextSize(18);
        message.setTextColor(palette.color(BrandColors.TEXT, true));
        message.setGravity(android.view.Gravity.CENTER);
        message.setPadding(0, densityPad, 0, 0);
        message.setText(R.string.patch_play_preparing);
        message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(message, new android.widget.LinearLayout.LayoutParams(-1,-2));
        scroll.addView(content,new android.widget.ScrollView.LayoutParams(-1,-2));
        setContentView(scroll);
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
            var launch = new Intent().setClassName(this, GAME).putExtra(TICKET, oneUse)
                    .putExtra(LibraryReturn.EXTRA_TOKEN, getIntent().getStringExtra(LibraryReturn.EXTRA_TOKEN))
                    .putExtra(ActivityOrientation.EXTRA_MODE, ActivityOrientation.gameplay(this, getIntent(), prepared.title()).name());
            var graphics = new Bundle();
            graphics.putInt("fps_overlay", setting(prepared.overlay(), "fps_overlay", 1));
            graphics.putString("runtime_settings", "1".equals(prepared.overlay().getString("perf_log","0"))
                    ? "{\"perf_log\":\"1\"}" : "{}");
            launch.putExtra("dev.vitanative.graphics.v1", graphics);
            for (String key : new String[]{"hud_position", "hud_size", "hud_opacity", "hud_color"})
                launch.putExtra("vita_" + key, setting(prepared.overlay(), key,
                        key.equals("hud_position") || key.equals("hud_color") ? 1 : 2));
            int mask=setting(prepared.overlay(),"hud_mask",HudMetrics.MAX_STORED);
            launch.putExtra("vita_hud_mask",HudMetrics.validStored(mask)?mask:HudMetrics.MAX_STORED);
            for(String key:new String[]{QuickMenuActivation.MASK,QuickMenuActivation.CHORD,QuickMenuActivation.KEY})
                launch.putExtra("vita_"+key,setting(prepared.overlay(),key,0));
            for(String key:QuickMenuAppearance.keys())
                launch.putExtra("vita_"+key,QuickMenuAppearance.normalize(key,setting(prepared.overlay(),key,0)));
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
