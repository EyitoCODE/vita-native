package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import android.view.SurfaceView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Presentation-only zoom/pan and the legacy title-hook aspect bridge. */
public final class ScreenFit {
    private ScreenFit() {}
    public static boolean available(Context context) {
        try (var in = context.getAssets().open("nativ/screen-fit-v1.txt")) {
            return "VITANATIVE_SCREEN_FIT_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    public static boolean validRatio(int w, int h) {
        return w > 0 && h > 0 && w <= 9999 && h <= 9999 && w >= 1.324 * h && w <= 4.41 * h;
    }
    public static int adjustment(String key, int n) {
        if ("screen_zoom".equals(key)) return n >= 50 && n <= 200 ? n : 100;
        return n >= 1 && n <= 201 ? n : 101;
    }
    private static String ratioValue(String preset) {
        return switch (preset) {
            case "16:9" -> Float.toString(16f/9);
            case "16:10" -> "1.6";
            case "4:3" -> Float.toString(4f/3);
            case "3:2" -> "1.5";
            case "21:9" -> Float.toString(21f/9);
            case "32:9" -> Float.toString(32f/9);
            case "window" -> "window";
            default -> "native";
        };
    }
    public static void configure(Activity activity) throws android.system.ErrnoException {
        var intent = activity.getIntent();
        var graphics = intent.getBundleExtra("dev.vitanative.graphics.v1");
        if (graphics == null) return; // stock/isolated launch keeps its own native settings
        JSONObject options;
        try {
            String encoded = graphics.getString("runtime_settings", "{}");
            options = encoded.length() <= 32768 ? new JSONObject(encoded) : new JSONObject();
        } catch (org.json.JSONException malformed) { options = new JSONObject(); }
        String fit = options.optString("aspect", "fit");
        if (!java.util.Set.of("fit", "stretch", "fill").contains(fit)) fit = "fit";
        String preset = options.optString("aspect_ratio", "native");
        if (!java.util.Set.of("native","16:9","16:10","4:3","3:2","21:9","32:9","window").contains(preset))
            preset = "native";
        int w = intent.getIntExtra("vita_ratio_w", 0), h = intent.getIntExtra("vita_ratio_h", 0);
        boolean custom = validRatio(w,h);
        String ratio = custom ? Float.toString((float)w/h) : ratioValue(preset);
        // Existing native projection is itself gated by RECOMP_ASPECT_HOOK.
        // Use its numeric override for 16:9 too, which older code did not recognize by name.
        Os.setenv("RECOMP_ASPECT", custom ? "native" : preset, true);
        if (custom || "16:9".equals(preset)) Os.setenv("VITA_RATIO", ratio, true);
        else Os.unsetenv("VITA_RATIO");
        if (!available(activity)) return;
        Os.setenv("VITANATIVE_SCREEN_FIT", fit, true);
        Os.setenv("VITANATIVE_SCREEN_RATIO", ratio, true);
        Os.setenv("VITANATIVE_SCREEN_ZOOM", Integer.toString(adjustment("screen_zoom", intent.getIntExtra("vita_screen_zoom", 100))), true);
        Os.setenv("VITANATIVE_SCREEN_X", Integer.toString(adjustment("screen_pos_x", intent.getIntExtra("vita_screen_pos_x", 101)) - 101), true);
        Os.setenv("VITANATIVE_SCREEN_Y", Integer.toString(adjustment("screen_pos_y", intent.getIntExtra("vita_screen_pos_y", 101)) - 101), true);
    }
    private static native void nativeViewport(int width, int height);
    /** View layout extent, not the independent SurfaceHolder fixed-size buffer. */
    public static void viewport(SurfaceView view, int width, int height) {
        if (!available(view.getContext())) return;
        try { nativeViewport(width, height); }
        catch (UnsatisfiedLinkError unavailable) { /* old/incorrectly packaged native runtime */ }
    }
}
