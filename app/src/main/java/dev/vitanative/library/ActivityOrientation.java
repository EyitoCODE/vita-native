package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.view.InputDevice;
import java.util.Map;

/** Android-only orientation requests; no changes to Android global rotation settings. */
public final class ActivityOrientation {
    public static final String EXTRA_MODE = "dev.vitanative.library.gameplay_orientation";
    private ActivityOrientation() {}

    static boolean handheld() {
        boolean integrated = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual() && !device.isExternal()
                    && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                        || device.supportsSource(InputDevice.SOURCE_JOYSTICK))) {
                integrated = true;
                break;
            }
        }
        return OrientationPolicy.handheld(Build.MANUFACTURER, Build.BRAND, Build.MODEL, integrated);
    }

    public static OrientationPolicy.Mode gameplay(Context context, Intent launch, String title) {
        OrientationPolicy.Mode selected = launch == null ? null
                : OrientationPolicy.parse(launch.getStringExtra(EXTRA_MODE));
        // The private launch chain captures the validated profile setting before changing processes.
        if (selected != null) return selected;
        var profiles = new UserProfiles(context);
        String id = launch == null ? null : launch.getStringExtra("vita_profile");
        if (id == null && launch != null) id = launch.getStringExtra("profile");
        UserProfiles.Profile profile = profiles.active();
        if (id != null && !id.equals(profile.id())) {
            profile = null;
            for (var candidate : profiles.all()) if (id.equals(candidate.id())) { profile = candidate; break; }
        }
        Map<String, ?> choices = profile == null ? Map.of() : profiles.settings(profile).getAll();
        return OrientationPolicy.gameplay(choices, title);
    }

    public static void apply(Activity activity, OrientationPolicy.Mode mode) {
        int requested = switch (mode) {
            case LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            case PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            case AUTOMATIC -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER;
            case REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        };
        if (activity.getRequestedOrientation() == requested) return;
        try { activity.setRequestedOrientation(requested); }
        catch (RuntimeException ignored) {
            // Android may disallow a requested orientation in multi-window or on an external display.
            android.util.Log.w("VitaNative", "Android declined the requested activity orientation.");
        }
    }
}
