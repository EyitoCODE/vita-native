package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import android.widget.Toast;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Host swapchain policy only, never guest frame-rate timing or generated-output pacing. */
public final class PresentationSettings {
    private static final int AUTO = 0, FIFO = 1, MAILBOX = 2, IMMEDIATE = 3, ADAPTIVE = 4;
    private record Result(int mode, int frames, int supported) {}
    private static volatile Result result;
    private PresentationSettings() {}
    private static boolean marker(Context context, String path, String token) {
        try (var in = context.getAssets().open(path)) {
            return token.equals(new String(StreamReads.read(in, 128), StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    public static boolean adaptiveAvailable(Context context) {
        return marker(context, "nativ/presentation-mode-v1.txt", "VITANATIVE_PRESENTATION_MODE_V1")
                && marker(context, "nativ/present-adaptive-v1.txt", "VITANATIVE_FIFO_RELAXED_V1");
    }
    private static String mode(String value) {
        if (value == null) return "auto";
        return switch (value) {
            case "fifo", "vsync" -> "fifo";
            case "mailbox", "immediate", "adaptive" -> value;
            default -> "auto";
        };
    }
    private static String buffer(String raw) {
        return "1".equals(raw) || "2".equals(raw) || "3".equals(raw) ? raw : "auto";
    }
    /** Existing Build 55 native code reads both of these envs. Its generic
     * settings receiver is absent. Auto respects only an exact title launch
     * recommendation, otherwise SDL's safe Android FIFO and one-frame default. */
    public static void configure(Activity activity) throws android.system.ErrnoException {
        result = null;
        var bundle = activity.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (bundle == null) return;
        JSONObject choices;
        try {
            String encoded = bundle.getString("runtime_settings", "{}");
            choices = encoded.length() <= 32768 ? new JSONObject(encoded) : new JSONObject();
        } catch (org.json.JSONException malformed) { choices = new JSONObject(); }
        String requested = mode(choices.optString("present_mode","auto"));
        String effective = "auto".equals(requested) ? mode(Os.getenv("RECOMP_PRESENT_MODE")) : requested;
        if ("adaptive".equals(effective) && !adaptiveAvailable(activity)) {
            effective = "fifo";
            if ("adaptive".equals(requested))
                Toast.makeText(activity, R.string.present_adaptive_fallback, Toast.LENGTH_LONG).show();
        }
        String frames = buffer(choices.optString("frames_in_flight","auto"));
        if ("auto".equals(frames)) frames = buffer(Os.getenv("RECOMP_FRAMES_IN_FLIGHT"));
        if ("auto".equals(frames)) frames = "1";
        Os.setenv("RECOMP_PRESENT_MODE", effective, true);
        Os.setenv("RECOMP_FRAMES_IN_FLIGHT", frames, true);
        android.util.Log.i("VitaPresent", "Requested " + requested + ", launch " + effective + ", frames " + frames);
    }
    private static String label(Context context, int mode) {
        return switch (mode) {
            case MAILBOX -> context.getString(R.string.present_mailbox);
            case IMMEDIATE -> context.getString(R.string.present_immediate);
            case ADAPTIVE -> context.getString(R.string.present_adaptive);
            case FIFO -> context.getString(R.string.present_fifo);
            default -> context.getString(R.string.present_auto);
        };
    }
    public static void report(Activity activity, int requested, int active, int requestedFrames, int activeFrames, int supported) {
        if (requested < AUTO || requested > ADAPTIVE || active < FIFO || active > ADAPTIVE
                || requestedFrames < 1 || requestedFrames > 3 || activeFrames < 1 || activeFrames > 3
                || supported < 1 || supported > 15 || (supported & (1 << (active - 1))) == 0) return;
        result = new Result(active, activeFrames, supported);
        android.util.Log.i("VitaPresent", "SDL accepted mode=" + active + ", max in flight=" + activeFrames + ", supported mask=" + supported);
        if ((requested != AUTO && requested != active) || requestedFrames != activeFrames) {
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed())
                    Toast.makeText(activity, activity.getString(R.string.present_fallback, label(activity, active), activeFrames),
                            Toast.LENGTH_LONG).show();
            });
        }
    }
    static String summary(Context context) {
        Result current = result;
        if (current == null) return context.getString(R.string.present_status_legacy);
        var names = new java.util.ArrayList<String>();
        for (int i = FIFO; i <= ADAPTIVE; i++)
            if ((current.supported() & (1 << (i - 1))) != 0) names.add(label(context, i));
        return context.getString(R.string.present_status, label(context, current.mode()), current.frames(), String.join(", ", names));
    }
}
