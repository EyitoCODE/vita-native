package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

/** Read-only foreground heat warnings. Never changes a graphics setting,
 * render size, interpolation, scheduling, FPS, clocks or Android's own
 * thermal policy. The OS status is not a CPU/GPU temperature measurement. */
public final class ThermalWarnings {
    private static final int UNKNOWN = -1, NO_BATTERY = Integer.MIN_VALUE;
    // App caution thresholds for the reported battery sensor, not calibrated
    // SoC readings or a device-specific thermal safety limit.
    private static final int BATTERY_WARM = 450, BATTERY_HOT = 500, BATTERY_CLEAR = 420;
    private static final long POLL_MS = 10000, REPEAT_MS = 120000;
    private record Reading(int status, int batteryDeci) {}
    private final Activity activity;
    private final PowerManager power;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean running, listening;
    private int warnedLevel, clearSamples;
    private long lastWarning = -REPEAT_MS;
    private Toast toast;
    private final PowerManager.OnThermalStatusChangedListener listener = this::thermalChanged;
    private final Runnable poll = this::poll;

    public ThermalWarnings(Activity activity) {
        this.activity = activity;
        power = activity.getSystemService(PowerManager.class);
    }

    static int batteryDeci(Intent battery) {
        if (battery == null) return NO_BATTERY;
        int value = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, NO_BATTERY);
        return value >= -200 && value <= 1000 ? value : NO_BATTERY;
    }
    private static int validStatus(int value) {
        return value >= PowerManager.THERMAL_STATUS_NONE && value <= PowerManager.THERMAL_STATUS_SHUTDOWN
                ? value : UNKNOWN;
    }
    private static Reading read(Context context, int reportedStatus) {
        int status = validStatus(reportedStatus);
        int battery = NO_BATTERY;
        if (status == UNKNOWN) try {
            PowerManager manager = context.getSystemService(PowerManager.class);
            if (manager != null) status = validStatus(manager.getCurrentThermalStatus());
        } catch (RuntimeException unavailable) { /* OEM service unavailable: no fake status. */ }
        try {
            battery = batteryDeci(context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        } catch (RuntimeException unavailable) { /* Battery sensor may be inaccessible. */ }
        return new Reading(status, battery);
    }
    private static int statusLevel(int status) {
        if (status >= PowerManager.THERMAL_STATUS_CRITICAL) return 3;
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) return 2;
        if (status >= PowerManager.THERMAL_STATUS_MODERATE) return 1;
        return 0;
    }
    private static int batteryLevel(int deci) {
        return deci >= BATTERY_HOT ? 2 : deci >= BATTERY_WARM ? 1 : 0;
    }

    public void resume() {
        if (running || activity.isFinishing() || activity.isDestroyed()) return;
        running = true;
        if (power != null && !listening) try {
            power.addThermalStatusListener(activity.getMainExecutor(), listener);
            listening = true;
        } catch (RuntimeException unavailable) { /* Polling works independently. */ }
        poll();
    }
    public void pause() {
        running = false;
        main.removeCallbacks(poll);
        if (listening) {
            try { power.removeThermalStatusListener(listener); }
            catch (RuntimeException unavailable) { /* Callback checks running. */ }
            finally { listening = false; }
        }
        if (toast != null) { toast.cancel(); toast = null; }
    }
    private void poll() {
        if (!running || activity.isFinishing() || activity.isDestroyed()) return;
        evaluate(read(activity, UNKNOWN), true);
        if (running) main.postDelayed(poll, POLL_MS);
    }
    private void thermalChanged(int status) {
        if (!running || activity.isFinishing() || activity.isDestroyed()) return;
        evaluate(read(activity, status), false);
    }
    private void evaluate(Reading reading, boolean periodic) {
        int os = statusLevel(reading.status()), battery = batteryLevel(reading.batteryDeci());
        int severity = Math.max(os, battery);
        if (severity == 0) {
            boolean hasReading = reading.status() != UNKNOWN || reading.batteryDeci() != NO_BATTERY;
            boolean cooler = reading.batteryDeci() == NO_BATTERY || reading.batteryDeci() < BATTERY_CLEAR;
            // Only spaced periodic samples re-arm a heat episode. Missing
            // sources never count as an affirmative cool reading on their own.
            if (!hasReading || !cooler) clearSamples = 0;
            else if (periodic && ++clearSamples >= 3) warnedLevel = 0;
            return;
        }
        clearSamples = 0;
        long now = SystemClock.elapsedRealtime();
        if (severity <= warnedLevel && (severity < 2 || now - lastWarning < REPEAT_MS)) return;
        warnedLevel = Math.max(warnedLevel, severity);
        lastWarning = now;
        String message;
        if (os >= battery && os > 0) {
            int id = os == 3 ? R.string.thermal_warning_critical
                    : os == 2 ? R.string.thermal_warning_severe : R.string.thermal_warning_moderate;
            message = activity.getString(id);
        } else {
            message = activity.getString(battery == 2 ? R.string.thermal_warning_battery_hot
                    : R.string.thermal_warning_battery_warm, reading.batteryDeci() / 10.0);
        }
        if (toast != null) toast.cancel();
        toast = Toast.makeText(activity, message, Toast.LENGTH_LONG);
        toast.show();
    }

    private static String label(Context context, int status) {
        return context.getString(switch (status) {
            case PowerManager.THERMAL_STATUS_NONE -> R.string.thermal_none;
            case PowerManager.THERMAL_STATUS_LIGHT -> R.string.thermal_light;
            case PowerManager.THERMAL_STATUS_MODERATE -> R.string.thermal_moderate;
            case PowerManager.THERMAL_STATUS_SEVERE -> R.string.thermal_severe;
            case PowerManager.THERMAL_STATUS_CRITICAL -> R.string.thermal_critical;
            case PowerManager.THERMAL_STATUS_EMERGENCY -> R.string.thermal_emergency;
            case PowerManager.THERMAL_STATUS_SHUTDOWN -> R.string.thermal_shutdown;
            default -> R.string.thermal_unknown;
        });
    }
    static String statusLabel(Context context) {
        try {
            PowerManager manager = context.getSystemService(PowerManager.class);
            return label(context, manager == null ? UNKNOWN : validStatus(manager.getCurrentThermalStatus()));
        } catch (RuntimeException unavailable) { return "-"; }
    }
    static String summary(Context context) {
        Reading r = read(context, UNKNOWN);
        String temp = r.batteryDeci() == NO_BATTERY ? context.getString(R.string.thermal_unknown)
                : context.getString(R.string.thermal_battery_value, r.batteryDeci() / 10.0);
        return context.getString(R.string.thermal_summary, label(context, r.status()), temp);
    }
}
