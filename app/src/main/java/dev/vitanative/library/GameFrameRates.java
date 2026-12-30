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
    private static final String CAP_MARKER = "nativ/verified-frame-cap-v1.txt";
    private static final String CAP_TOKEN = "VITANATIVE_VERIFIED_FRAME_CAP_V1";
    private static final String CAP_SAFE = "VITANATIVE_FRAME_CAP_SAFE";
    private static final String CAP_DEVICES = "VITANATIVE_FRAME_CAP_DEVICES";
    private static final String RATES = "RECOMP_FRAME_RATES";
    private static final String FAST = "RECOMP_FRAME_RATES_FAST";
    private static final String DEVICES = "RECOMP_FRAME_RATE_DEVICES";
    private static final String TITLE = "RECOMP_TITLE";
    private static final String VERSION = "RECOMP_GAME_VERSION";

    private GameFrameRates() {}

    static Set<String> supported(Context context, HostedBuild build, Display display) {
        if (build == null || !build.ready() || PreparedPlay.ownsSlot(build.root) || !hasRuntime(context)) return Set.of(OWN);
        try {
            Map<String, String> profile = launchProfile(context, build);
            boolean trial = new UserProfiles(context).settings().getBoolean("game." + build.titleId + ".trial60", false);
            Set<String> rates = allowed(context, profile::get, trial);
            for (GamePatches.Patch patch : GamePatches.installed(context, build)) rates.add(Integer.toString(patch.fps()));
            return onDisplay(rates, display);
        } catch (IOException unavailable) {
            return Set.of(OWN);
        }
    }

    private static Map<String, String> launchProfile(Context context, HostedBuild build) throws IOException {
        try (InputStream input = build.experimental() ? Files.newInputStream(build.modules.resolve("launch.txt"))
                : context.getAssets().open("nativ/launch.txt")) {
            byte[] bytes = StreamReads.read(input, 32769);
            if (bytes.length > 32768) throw new IOException("Launch profile too large.");
            var profile = new HashMap<String, String>();
            for (String line : new String(bytes, StandardCharsets.UTF_8).split("\\R")) {
                int equals = line.indexOf('=');
                if (line.startsWith("env ") && equals > 4) profile.put(line.substring(4, equals), line.substring(equals + 1));
            }
            return profile;
        }
    }

    private static boolean hasCapRuntime(Context context) {
        try (InputStream input = context.getAssets().open(CAP_MARKER)) {
            byte[] bytes = StreamReads.read(input, 65);
            return bytes.length <= 64 && CAP_TOKEN.equals(new String(bytes, StandardCharsets.US_ASCII).trim());
        } catch (IOException | RuntimeException unavailable) { return false; }
    }

    static boolean supportsCap(Context context, HostedBuild build) {
        if (build == null || !build.ready() || PreparedPlay.ownsSlot(build.root) || !hasCapRuntime(context)) return false;
        try {
            var profile = launchProfile(context, build);
            return FrameLimitPolicy.compatibleCap(profile.get(CAP_SAFE), profile.get(CAP_DEVICES), Build.MODEL,
                    profile.get(TITLE), profile.get(VERSION), build.titleId, build.gameVersion);
        } catch (IOException | RuntimeException unavailable) { return false; }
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
        // The archived native frame_rates.h implements only 30/60/120 timing
        // modes. A 90 FPS compiled variant is separate from a native rate.
        rates.retainAll(FrameLimitPolicy.nativeTimingRates(profile.apply(RATES)));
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
        var intent = activity.getIntent();
        String profile = intent.getStringExtra("vita_profile");
        if (profile == null) profile = new UserProfiles(activity).active().id();
        Os.setenv("VITA_TROPHY_FOLDER", TrophyProgress.folder(profile), true);
        var graphics = intent.getBundleExtra("dev.vitanative.graphics.v1");
        if (graphics != null) {
            // Preserve an authored original-timing environment, but prevent a
            // stale native menu preference from silently changing guest timing.
            String packRate = Os.getenv("RECOMP_FRAME_RATE");
            if (packRate == null || packRate.isEmpty()) Os.setenv("RECOMP_FRAME_RATE", OWN, true);
        }
        Os.setenv("VITA_NATIVE_FPS_CONTROL", OWN, true);
        Os.unsetenv("VITANATIVE_FRAME_CAP_FPS");
        Os.unsetenv("VITANATIVE_FRAME_CAP_LIVE_ALLOWED");
        if (intent.getBooleanExtra("prepared_build", false)) {
            // Prepared titles keep their original guest clock and presentation
            // policy. The independent wait precision is consumed by display.c
            // on its first wait, before any subsequent live preference changes.
            Os.unsetenv("RECOMP_VBLANK_SPIN");
            int precision = graphics == null ? 1 : intent.getIntExtra("vita_frame_precision", 1);
            if (precision >= 2 && precision <= 4)
                Os.setenv("RECOMP_VBLANK_SPIN", new String[]{"0", "200", "500"}[precision - 2], true);
            String spin = Os.getenv("RECOMP_VBLANK_SPIN");
            android.util.Log.i("VitaNativeFps", "Prepared frame-wait configuration: "
                    + (spin == null ? "native default (200 us)" : spin + " us"));
            return;
        }
        String value = variant == null ? requested(activity) : Integer.toString(variant.fps());
        boolean trial = graphics != null && graphics.getBoolean("trial60", false);
        boolean nativeAllowed = hasRuntime(activity) && FrameLimitPolicy.nativeTiming(value)
                && allowed(activity, Os::getenv, trial).contains(value);
        Display.Mode displayMode = (nativeAllowed || variant != null)
                ? mode(activity.getDisplay(), Integer.parseInt(value)) : null;
        if (variant != null && displayMode == null)
            throw new IOException("The selected compiled FPS variant is no longer compatible with this display.");
        if (displayMode != null) {
            WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
            attributes.preferredDisplayModeId = displayMode.getModeId();
            activity.getWindow().setAttributes(attributes);
            if (variant == null) {
                // This is what the verified native display.c actually consumes.
                // Compiled variants keep their own authored timing instead.
                Os.setenv("RECOMP_FRAME_RATE", value, true);
                Os.setenv("VITA_NATIVE_FPS_CONTROL", value, true);
            }
        } else if (!OWN.equals(value)) {
            android.widget.Toast.makeText(activity, R.string.frame_timing_unavailable,
                    android.widget.Toast.LENGTH_LONG).show();
        }

        if (graphics != null) {
            int pacing = intent.getIntExtra("vita_frame_pacing", 1);
            if (pacing == 2 || pacing == 3)
                Os.setenv("RECOMP_PRESENT_AT_VBLANK", pacing == 2 ? "1" : "0", true);
            int precision = intent.getIntExtra("vita_frame_precision", 1);
            if (precision >= 2 && precision <= 4)
                Os.setenv("RECOMP_VBLANK_SPIN", new String[]{"0", "200", "500"}[precision - 2], true);
            int cap = intent.getIntExtra("vita_frame_cap_fps", 0);
            String title = intent.getStringExtra("hosted_title");
            if (title == null) title = intent.getStringExtra("experimental_title");
            if (title == null) title = HostedBuild.TITLE;
            boolean compatible = variant == null && displayMode == null && hasCapRuntime(activity)
                    && FrameLimitPolicy.compatibleCap(Os.getenv(CAP_SAFE), Os.getenv(CAP_DEVICES), Build.MODEL,
                    Os.getenv(TITLE), Os.getenv(VERSION), title, intent.getStringExtra("vita_cache_version"));
            if (compatible) Os.setenv("VITANATIVE_FRAME_CAP_LIVE_ALLOWED","1",true);
            if (cap > 0 && FrameLimitPolicy.validCap(cap) && compatible)
                Os.setenv("VITANATIVE_FRAME_CAP_FPS", Integer.toString(cap), true);
            else if (cap != 0) android.widget.Toast.makeText(activity, R.string.frame_cap_unavailable,
                    android.widget.Toast.LENGTH_LONG).show();
        }

        // Downwell US 1.00 already paces at 60 Hz with its guest wait. Preserve
        // explicit authored or user pacing overrides and selected timing variants.
        if (displayMode == null && variant == null && "PCSE00873".equals(Os.getenv(TITLE))
                && "1.00".equals(Os.getenv(VERSION)) && Os.getenv("RECOMP_PRESENT_AT_VBLANK") == null)
            Os.setenv("RECOMP_PRESENT_AT_VBLANK", "0", true);
        android.util.Log.i("VitaNativeFps", displayMode != null
                ? "Requested " + value + " FPS" + (variant == null ? "" : " compiled variant " + variant.prefix())
                : "Using the game's own timing");
    }
}
