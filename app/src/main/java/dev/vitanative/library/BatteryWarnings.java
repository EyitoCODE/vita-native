package dev.vitanative.library;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

/** Foreground battery notices only. No render/interpolation/CPU policy,
 * power setting, FPS limit or native call is associated with charge level. */
public final class BatteryWarnings {
    private static final int UNKNOWN = -1, NOT_CHARGING = 0, CHARGING = 1, FULL = 2, ABSENT = 3;
    private static final long POLL_MS = 15000, CRITICAL_REPEAT_MS = 120000;
    private record Reading(int percent, int charging, int plugged) {}
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean running, registered;
    private int warnedLevel;
    private long lastWarning = -CRITICAL_REPEAT_MS;
    private Toast toast;
    private final Runnable poll = this::poll;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (running && !activity.isFinishing() && !activity.isDestroyed()
                    && Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction()))
                evaluate(read(activity, intent));
        }
    };

    public BatteryWarnings(Activity activity) { this.activity = activity; }

    /** Validated sticky battery level, also used by the existing HUD.
     * A missing/invalid sensor must not turn into a false zero-percent alarm. */
    static int percent(Intent battery) {
        if (battery == null || !battery.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return UNKNOWN;
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (scale <= 0 || level < 0 || level > scale) return UNKNOWN;
        return (int)((100L * level + scale / 2L) / scale);
    }

    private static Reading read(Context c, Intent event) {
        Intent battery = event;
        if (battery == null) try {
            battery = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (RuntimeException unavailable) {}
        if (battery != null && !battery.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true))
            return new Reading(UNKNOWN, ABSENT, UNKNOWN);
        int pct = percent(battery), charging = UNKNOWN, plugged = UNKNOWN;
        if (battery != null) {
            int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            charging = switch (status) {
                case BatteryManager.BATTERY_STATUS_CHARGING -> CHARGING;
                case BatteryManager.BATTERY_STATUS_FULL -> FULL;
                case BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> NOT_CHARGING;
                default -> UNKNOWN;
            };
            int source = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            if (source >= 0) plugged = source > 0 ? 1 : 0;
        }
        if (pct == UNKNOWN || charging == UNKNOWN) try {
            BatteryManager manager = c.getSystemService(BatteryManager.class);
            if (manager != null) {
                if (pct == UNKNOWN) {
                    int value = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (value >= 0 && value <= 100) pct = value;
                }
                if (charging == UNKNOWN && manager.isCharging()) charging = CHARGING;
            }
        } catch (RuntimeException unavailable) { /* Unsupported sensors stay unknown. */ }
        return new Reading(pct, charging, plugged);
    }

    public void resume() {
        if (running || activity.isFinishing() || activity.isDestroyed()) return;
        running = true;
        Intent sticky = null;
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            sticky = Build.VERSION.SDK_INT >= 33
                    ? activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    : activity.registerReceiver(receiver, filter);
            registered = true;
        } catch (RuntimeException unavailable) { /* Independent sticky poll fallback. */ }
        evaluate(read(activity, sticky));
        main.postDelayed(poll, POLL_MS);
    }
    public void pause() {
        running = false;
        main.removeCallbacks(poll);
        if (registered) {
            try { activity.unregisterReceiver(receiver); }
            catch (RuntimeException unavailable) { /* Receiver also checks running. */ }
            finally { registered = false; }
        }
        if (toast != null) { toast.cancel(); toast = null; }
    }
    private void poll() {
        if (!running || activity.isFinishing() || activity.isDestroyed()) return;
        evaluate(read(activity, null));
        if (running) main.postDelayed(poll, POLL_MS);
    }

    private void evaluate(Reading r) {
        if (r.charging() == ABSENT || r.charging() == CHARGING || r.charging() == FULL) {
            warnedLevel = 0;
            if (toast != null) { toast.cancel(); toast = null; }
            return;
        }
        if (r.percent() == UNKNOWN) return;
        if (r.percent() >= 25) warnedLevel = 0;  // hysteresis above the first threshold
        int severity = r.percent() <= 5 ? 3 : r.percent() <= 10 ? 2 : r.percent() <= 20 ? 1 : 0;
        if (severity == 0) return;
        long now = SystemClock.elapsedRealtime();
        if (severity <= warnedLevel && (severity < 3 || now - lastWarning < CRITICAL_REPEAT_MS)) return;
        warnedLevel = Math.max(warnedLevel, severity);
        lastWarning = now;
        int id = severity == 3 ? R.string.battery_warning_critical
                : severity == 2 ? R.string.battery_warning_very_low : R.string.battery_warning_low;
        if (toast != null) toast.cancel();
        toast = Toast.makeText(activity, activity.getString(id, r.percent()), Toast.LENGTH_LONG);
        toast.show();
    }

    static String summary(Context c) {
        Reading r = read(c, null);
        String pct = r.percent() == UNKNOWN ? c.getString(R.string.battery_unknown)
                : c.getString(R.string.battery_percent, r.percent());
        String charge = c.getString(switch (r.charging()) {
            case CHARGING -> R.string.battery_charging;
            case FULL -> R.string.battery_full;
            case ABSENT -> R.string.battery_absent;
            case NOT_CHARGING -> r.plugged() == 1 ? R.string.battery_plugged_not_charging : R.string.battery_not_charging;
            default -> r.plugged() == 1 ? R.string.battery_plugged_unknown : R.string.battery_unknown;
        });
        String saver = c.getString(R.string.battery_unknown);
        try {
            PowerManager power = c.getSystemService(PowerManager.class);
            if (power != null) saver = c.getString(power.isPowerSaveMode()
                    ? R.string.battery_saver_on : R.string.battery_saver_off);
        } catch (RuntimeException unavailable) {}
        return c.getString(R.string.battery_summary, pct, charge, saver);
    }
}
