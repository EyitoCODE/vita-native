package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.system.Os;
import android.view.SurfaceView;

public final class GraphicsPolicy {
    private GraphicsPolicy() {}

    static boolean qualcomm() {
        return Build.HARDWARE.matches("(?i).*(qcom|qualcomm).*") ||
                (Build.VERSION.SDK_INT >= 31 && "Qualcomm".equalsIgnoreCase(Build.SOC_MANUFACTURER));
    }

    static boolean constrained(Context context) {
        var power = context.getSystemService(PowerManager.class);
        var battery = context.getSystemService(BatteryManager.class);
        int pct = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return power.isPowerSaveMode() || (pct >= 0 && pct <= 20 && !battery.isCharging())
                || (Build.VERSION.SDK_INT >= 29 && power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE);
    }

    static int recommend(Activity activity) {
        var memory = new ActivityManager.MemoryInfo();
        var manager = activity.getSystemService(ActivityManager.class);
        manager.getMemoryInfo(memory);
        if (constrained(activity) || manager.isLowRamDevice() || memory.totalMem < (5L << 30)
                || activity.getWindowManager().getDefaultDisplay().getRefreshRate() < 58) return 1;
        var pm = activity.getPackageManager();
        if (pm.hasSystemFeature("android.hardware.vulkan.version", 0x403000)
                && FrameGeneration.zeroAvailable(activity)) return 3;
        return pm.hasSystemFeature("android.hardware.vulkan.version", 0x402000)
                && FrameGeneration.ready(activity) && FrameGeneration.available(activity) ? 2 : 1;
    }

    public static void surface(SurfaceView view) {
        if (!(view.getContext() instanceof Activity a)) return;
        int w = a.getIntent().getIntExtra("vita_output_w", 0);
        int h = a.getIntent().getIntExtra("vita_output_h", 0);
        if (valid(w,h)) view.getHolder().setFixedSize(w,h);
    }

    static boolean valid(int w, int h) {
        return w >= 320 && w <= 3840 && h >= 240 && h <= 2160 && (w|h)%2 == 0;
    }

    static void configure(Activity a) throws android.system.ErrnoException {
        Intent intent = a.getIntent();
        if (intent.getIntExtra("vita_gyro_calibrate",0) == 2) Os.setenv("VITA_GYRO_CAL","1",true);
        for (String key : new String[]{"rear_axis","rear_speed"}) {
            int choice = intent.getIntExtra("vita_"+key,0);
            if (choice >= 2 && choice <= 4)
                Os.setenv("VITA_"+key.toUpperCase(java.util.Locale.ROOT),Integer.toString(choice),true);
        }
        int w = intent.getIntExtra("vita_ratio_w", 0), h = intent.getIntExtra("vita_ratio_h", 0);
        if (w > 0 && h > 0 && w <= 9999 && h <= 9999)
            Os.setenv("VITA_RATIO", Float.toString((float)w/h), true);
        int input = intent.getIntExtra("vita_fsr_input", 1);
        if (input == 2 || input == 3) Os.setenv("VITA_FSR_INPUT", Integer.toString(input), true);
        int sharp = intent.getIntExtra("vita_fsr_sharp", 1);
        if (sharp >= 2 && sharp <= 5)
            Os.setenv("RECOMP_FSR_SHARPNESS", new String[]{"0","0.25","0.5","0.75"}[sharp-2], true);
    }
}
