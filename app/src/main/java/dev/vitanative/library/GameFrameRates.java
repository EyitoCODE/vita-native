package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.view.Display;
import android.view.WindowManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Intersects the title's timing support with display modes that can present the rate evenly. */
public final class GameFrameRates {
    static final String OWN = "0";
    private static final Set<String> RATE_CHOICES = Set.of("30", "60", "90", "120");
    private static final String RUNTIME_MARKER = "nativ/fps-control.txt";
    private static final String RATES = "RECOMP_FRAME_RATES";
    private static final String FAST = "RECOMP_FRAME_RATES_FAST";
    private static final String DEVICES = "RECOMP_FRAME_RATE_DEVICES";
    private static final String TITLE = "RECOMP_TITLE";
    private static final String VERSION = "RECOMP_GAME_VERSION";

    private GameFrameRates() {}

    static Set<String> supported(Context context, HostedBuild build, Display display) {
        if (build == null || !build.ready() || !hasRuntime(context)) return Set.of(OWN);
        try (InputStream input = build.experimental() ? Files.newInputStream(build.modules.resolve("launch.txt"))
                : context.getAssets().open("nativ/launch.txt")) {
            String launch = new String(StreamReads.read(input, 32 * 1024), StandardCharsets.UTF_8);
            Map<String, String> profile = new HashMap<>();
            for (String line : launch.split("\\R")) {
                int equals = line.indexOf('=');
                if (line.startsWith("env ") && equals > 4) profile.put(line.substring(4, equals), line.substring(equals + 1));
            }
            boolean trial = new UserProfiles(context).settings().getBoolean("game." + build.titleId + ".trial60", false);
            Set<String> rates = allowed(context, profile::get, trial);
            for (GamePatches.Patch patch : GamePatches.installed(context, build)) rates.add(Integer.toString(patch.fps()));
            return onDisplay(rates, display);
        } catch (IOException unavailable) {
            return Set.of(OWN);
        }
    }

    static boolean offersTrial(Context context, HostedBuild build) {
        if (!build.experimental() || !build.ready() || !hasRuntime(context)) return false;
        try (var in = Files.newInputStream(build.modules.resolve("launch.txt"))) {
            String launch = new String(StreamReads.read(in, 32768), StandardCharsets.UTF_8);
            return java.util.Arrays.asList(launch.split("\\R")).contains("env VITA_NATIVE_TRIAL_60=1");
        } catch (IOException unavailable) { return false; }
    }

    private static Set<String> allowed(Context context, java.util.function.Function<String, String> profile, boolean trial) {
        Set<String> rates = new HashSet<>();
        if (trial && "1".equals(profile.apply("VITA_NATIVE_TRIAL_60")))
            rates.add("60");
        String devices = profile.apply(DEVICES);
        if (devices != null) {
            for (String model : devices.split("\\|")) {
                if (Build.MODEL.equalsIgnoreCase(model.trim())) rates.addAll(parse(profile.apply(RATES)));
            }
        }
        // This table also covers existing builds whose launch profiles predate the selector.
        try (InputStream input = context.getAssets().open("verified-frame-rates.properties")) {
            Properties verified = new Properties();
            verified.load(input);
            String key = profile.apply(TITLE) + "/" + profile.apply(VERSION) + "/" + Build.MODEL;
            rates.addAll(parse(verified.getProperty(key)));
        } catch (IOException unavailable) {
            // An app build without the table can still use rates verified by a title profile.
        }
        rates.removeAll(parse(profile.apply(FAST)));
        return rates;
    }

    private static boolean hasRuntime(Context context) {
        try (InputStream ignored = context.getAssets().open(RUNTIME_MARKER)) {
            return true;
        } catch (IOException unavailable) {
            return false;
        }
    }

    private static Set<String> parse(String values) {
        Set<String> rates = new HashSet<>();
        if (values == null) return rates;
        for (String value : values.split("[,\\s]+")) {
            if (RATE_CHOICES.contains(value)) rates.add(value);
        }
        return rates;
    }

    private static Set<String> onDisplay(Set<String> rates, Display display) {
        Set<String> supported = new HashSet<>();
        supported.add(OWN);
        for (String rate : rates) {
            if (mode(display, Integer.parseInt(rate)) != null) supported.add(rate);
        }
        return supported;
    }

    private static Display.Mode mode(Display display, int rate) {
        if (display == null) return null;
        Display.Mode current = display.getMode();
        Display.Mode best = null;
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() != current.getPhysicalWidth()
                    || mode.getPhysicalHeight() != current.getPhysicalHeight()) continue;
            float refresh = mode.getRefreshRate();
            int multiple = Math.round(refresh / rate);
            if (multiple < 1 || Math.abs(refresh - multiple * rate) > 0.5f) continue;
            if (mode.getModeId() == current.getModeId()) return mode;
            if (best == null || refresh < best.getRefreshRate()) best = mode;
        }
        return best;
    }

    public record Variant(String prefix, int fps) {}

    private static String requested(Activity activity) throws org.json.JSONException {
        var bundle = activity.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        return bundle == null ? OWN : new org.json.JSONObject(
                bundle.getString("runtime_settings", "{}")).optString("frame_rate", OWN);
    }

    /** Chooses the compiled timing variant before the native host reads its images. */
    public static Variant variant(Activity activity, String title) throws org.json.JSONException {
        if (!hasRuntime(activity)) return null;
        String value = requested(activity);
        if (!RATE_CHOICES.contains(value)) return null;
        int rate = Integer.parseInt(value);
        if (mode(activity.getDisplay(), rate) == null) return null;
        GamePatches.Patch patch = GamePatches.installed(activity, new HostedBuild(activity, title), rate);
        return patch == null ? null : new Variant(patch.prefix(), rate);
    }

    /** Called in the hosted game process after its launch profile and settings have been read. */
    public static void apply(Activity activity, Variant variant) throws Exception {
        String profile = activity.getIntent().getStringExtra("vita_profile");
        if (profile == null) profile = new UserProfiles(activity).active().id();
        Os.setenv("VITA_TROPHY_FOLDER", TrophyProgress.folder(profile), true);
        var graphics = activity.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (graphics != null && graphics.getBoolean("exact_half", false))
            Os.setenv("RECOMP_GPU_F16", "exact", true);
        if (!hasRuntime(activity)) return;
        Os.setenv("VITA_NATIVE_FPS_CONTROL", OWN, true);
        String value = variant == null ? requested(activity) : Integer.toString(variant.fps());
        boolean trial = graphics != null && graphics.getBoolean("trial60", false);
        Display.Mode mode = allowed(activity, Os::getenv, trial).contains(value)
                || variant != null ? mode(activity.getDisplay(), Integer.parseInt(value)) : null;
        if (mode != null) {
            WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
            attributes.preferredDisplayModeId = mode.getModeId();
            activity.getWindow().setAttributes(attributes);
        }
        boolean limited = mode != null || variant != null;
        if (limited) Os.setenv("VITA_NATIVE_FPS_CONTROL", value, true);
        // Downwell US 1.00 already paces at 60 Hz with its guest wait. The
        // runtime's extra flip wait consumes a second edge and halves it.
        // Preserve explicit runtime overrides and any selected timing variant.
        if (!limited && "PCSE00873".equals(Os.getenv(TITLE))
                && "1.00".equals(Os.getenv("RECOMP_GAME_VERSION"))
                && Os.getenv("RECOMP_PRESENT_AT_VBLANK") == null) {
            Os.setenv("RECOMP_PRESENT_AT_VBLANK", "0", true);
        }
        android.util.Log.i("VitaNativeFps", limited ? "Requested " + value + " FPS"
                + (variant == null ? "" : " with " + variant.prefix()) : "Using the game's own timing");
    }
}
