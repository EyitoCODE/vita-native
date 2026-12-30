package dev.vitanative.library;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;

/** Count foreground, unpaused play in memory. Persist only the aggregate in the library process. */
public final class HostedPlaytime {
    private final Context context;
    private final String titleId;
    private final String profile;
    private long started = -1;

    public HostedPlaytime(Context context, String titleId) {
        if (!titleId.matches("PCS[A-I][0-9]{5}")) throw new IllegalArgumentException("Invalid title ID");
        this.context = context;
        this.titleId = titleId;
        String owner = context instanceof android.app.Activity activity
                ? activity.getIntent().getStringExtra("vita_profile") : null;
        profile = owner == null ? UserProfiles.activeId(context) : owner;
    }

    public synchronized void resume() {
        if (started < 0) started = SystemClock.elapsedRealtime();
    }

    public synchronized void pause() {
        if (started < 0) return;
        long elapsed = SystemClock.elapsedRealtime() - started;
        started = -1;
        if (elapsed <= 0) return;
        try {
            Bundle args = new Bundle();
            args.putString("profile", profile);
            args.putLong("elapsed", elapsed);
            context.getContentResolver().call(QuickSettingsProvider.uri(context), "addPlaytime", titleId, args);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("VitaNativePlaytime", "Could not update playtime total");
        }
    }
}
