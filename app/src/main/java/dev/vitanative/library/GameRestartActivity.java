package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.Toast;

/** Private restart handoff. Never launches a new SDL session while the previous process is alive. */
public final class GameRestartActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private long deadline;
    private int oldPid;
    private String origin, title, profile, selection;
    private boolean attempted;
    private final Runnable retry = this::checkExit;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        var label = new TextView(this);
        label.setPadding(28, 28, 28, 28);
        label.setText("Restarting game…");
        setContentView(label);
        var intent = getIntent();
        oldPid = intent.getIntExtra("old_pid", -1);
        origin = intent.getStringExtra("origin");
        title = intent.getStringExtra("title_id");
        profile = intent.getStringExtra("profile");
        selection = intent.getStringExtra("selection");
        if (saved != null || oldPid <= 0 || !HostedBuild.validTitle(title)
                || !(":game".equals(origin) || ":patchgame".equals(origin))
                || ":patchgame".equals(origin) && (profile == null || !profile.matches("[a-z0-9-]{1,64}")
                || selection == null || !selection.matches("[a-f0-9]{64}"))) {
            finish();
        }
        deadline = SystemClock.uptimeMillis() + 8000L;
    }

    @Override protected void onResume() {
        super.onResume();
        checkExit();
    }

    @Override protected void onPause() {
        main.removeCallbacks(retry);
        super.onPause();
    }

    private void checkExit() {
        if (attempted || isFinishing() || isDestroyed()) return;
        var manager = getSystemService(ActivityManager.class);
        var processes = manager == null ? null : manager.getRunningAppProcesses();
        boolean stopped = processes != null && processes.stream().noneMatch(process -> process.pid == oldPid
                && (getPackageName() + origin).equals(process.processName));
        if (!stopped && SystemClock.uptimeMillis() < deadline) {
            main.postDelayed(retry, 100);
            return;
        }
        attempted = true;
        if (stopped && ":patchgame".equals(origin)) {
            // The normal patched launcher verifies the same selection again and mints a fresh ticket.
            startActivity(new Intent(this, PatchPlayActivity.class).putExtra("title_id", title)
                    .putExtra("profile", profile).putExtra("selection", selection));
        } else {
            if (!stopped) Toast.makeText(this, "Settings saved. Reopen the game from the library.",
                    Toast.LENGTH_LONG).show();
            String action = stopped ? "dev.vitanative.library.PLAY" : "dev.vitanative.library.RETURN_TO_LIBRARY";
            startActivity(new Intent(this, LibraryActivity.class).setAction(action).putExtra("title_id", title)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            if (stopped) VitaNativeStorage.syncSaves(this, title, 10_000);
        }
        finish();
    }
}
