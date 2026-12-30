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
    private String origin, title, profile, selection;
    private boolean attempted;
    private Bundle exec, settingsRebuild;
    private Intent previousLaunch;
    private final Runnable retry = this::checkExit;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        var label = new TextView(this);
        label.setPadding(28, 28, 28, 28);
        label.setText(getIntent().hasExtra(SettingsRebuildRequest.EXTRA)?"Preparing game rebuild review.":"Restarting game.");
        setContentView(label);
        var intent = getIntent();
        int oldPid = intent.getIntExtra("old_pid", -1);
        origin = intent.getStringExtra("origin");
        title = intent.getStringExtra("title_id");
        profile = intent.getStringExtra("profile");
        selection = intent.getStringExtra("selection");
        exec = intent.getBundleExtra(GameExecRoute.EXTRA);
        settingsRebuild=intent.getBundleExtra(SettingsRebuildRequest.EXTRA);
        previousLaunch = intent.getParcelableExtra("previous_launch");
        if (saved != null || oldPid <= 0 || !HostedBuild.validTitle(title)
                || exec != null && (!":game".equals(origin) || !GameExecRoute.TITLE.equals(title)
                || previousLaunch == null)
                || settingsRebuild!=null && (!":game".equals(origin)||exec!=null
                    ||!SettingsRebuildRequest.matchesRoute(settingsRebuild,title,profile))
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
        String processName = getPackageName() + origin;
        int uid = android.os.Process.myUid();
        boolean occupied = processes != null && processes.stream().anyMatch(process ->
                GameRestartGuard.occupiesRuntime(uid, process.uid, process.processName, processName));
        var decision = GameRestartGuard.decide(processes != null, occupied, SystemClock.uptimeMillis(), deadline);
        if (decision == GameRestartGuard.Decision.WAIT) {
            main.postDelayed(retry, 100);
            return;
        }
        boolean stopped = decision == GameRestartGuard.Decision.START;
        if (getIntent().getBooleanExtra("driver_recovery_retry", false)
                && !UserProfiles.activeId(this).equals(profile)) stopped = false;
        attempted = true;
        if(settingsRebuild!=null){
            var build=new HostedBuild(this,title);
            if(stopped&&SettingsRebuildRequest.matches(this,build,settingsRebuild)){
                VitaNativeStorage.syncSaves(this,title,10_000);
                startActivity(build.intent().putExtra(SettingsRebuildRequest.EXTRA,settingsRebuild));
            }else{
                Toast.makeText(this,R.string.settings_rebuild_stale,Toast.LENGTH_LONG).show();
                startActivity(new Intent(this,LibraryActivity.class).setAction("dev.vitanative.library.RETURN_TO_LIBRARY")
                        .putExtra("title_id",title).putExtra(LibraryReturn.EXTRA_TOKEN,getIntent().getStringExtra(LibraryReturn.EXTRA_TOKEN))
                        .putExtra(LibraryReturn.EXTRA_PROFILE,getIntent().getStringExtra(LibraryReturn.EXTRA_PROFILE))
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        } else if (exec != null) {
            try {
                if (!stopped) throw new java.io.IOException("The previous game process did not exit.");
                startActivity(GameExecRoute.afterExit(this, previousLaunch, exec));
            } catch (java.io.IOException | RuntimeException refused) {
                android.util.Log.w("VitaExec", "Could not complete the private engine restart", refused);
                Toast.makeText(this, "Could not switch to the Final Fantasy engine. Open the game from the library.",
                        Toast.LENGTH_LONG).show();
                startActivity(new Intent(this, LibraryActivity.class)
                        .setAction("dev.vitanative.library.RETURN_TO_LIBRARY").putExtra("title_id", title)
                        .putExtra(LibraryReturn.EXTRA_TOKEN, getIntent().getStringExtra(LibraryReturn.EXTRA_TOKEN))
                        .putExtra(LibraryReturn.EXTRA_PROFILE, getIntent().getStringExtra(LibraryReturn.EXTRA_PROFILE))
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        } else if (stopped && ":patchgame".equals(origin)) {
            // The normal patched launcher verifies the same selection again and mints a fresh ticket.
            startActivity(new Intent(this, PatchPlayActivity.class).putExtra("title_id", title)
                    .putExtra("profile", profile).putExtra("selection", selection)
                    .putExtra(LibraryReturn.EXTRA_TOKEN, getIntent().getStringExtra(LibraryReturn.EXTRA_TOKEN))
                    .putExtra(ActivityOrientation.EXTRA_MODE, getIntent().getStringExtra(ActivityOrientation.EXTRA_MODE)));
        } else {
            if (!stopped) Toast.makeText(this, "Settings saved. Reopen the game from the library.",
                    Toast.LENGTH_LONG).show();
            String action = stopped ? "dev.vitanative.library.PLAY" : "dev.vitanative.library.RETURN_TO_LIBRARY";
            startActivity(new Intent(this, LibraryActivity.class).setAction(action).putExtra("title_id", title)
                    .putExtra(LibraryReturn.EXTRA_TOKEN, getIntent().getStringExtra(LibraryReturn.EXTRA_TOKEN))
                    .putExtra(LibraryReturn.EXTRA_PROFILE, getIntent().getStringExtra(LibraryReturn.EXTRA_PROFILE))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            if (stopped) VitaNativeStorage.syncSaves(this, title, 10_000);
        }
        finish();
    }
}
