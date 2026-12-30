package dev.vitanative.library;

import android.content.Context;
import android.os.Bundle;
import android.system.Os;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Launch-time presentation filter, independent from guest texture sampling and render size. */
public final class ImageScaling {
    public static final int NATIVE = 1, NEAREST = 2, BILINEAR = 3, BICUBIC = 4, FSR1 = 5;
    private ImageScaling() {}
    public static int normalize(int value) {
        return value >= NATIVE && value <= FSR1 ? value : NATIVE;
    }
    public static boolean available(Context context) {
        try (var in = context.getAssets().open("nativ/spatial-upscale-v1.txt")) {
            return "VITANATIVE_SPATIAL_UPSCALE_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    public static void configureMode(Context context, Bundle options) throws android.system.ErrnoException {
        int wanted = normalize(options == null ? NATIVE : options.getInt("scale_filter", NATIVE));
        int mode = available(context) ? wanted : NATIVE;
        Os.setenv("VITANATIVE_SCALE_FILTER", Integer.toString(mode), true);
        if (wanted != mode) android.util.Log.i("VitaGraphics", "Spatial filter unavailable; use native output");
    }
    // Existing legacy runtime reads RECOMP_SHARPEN directly. Do not depend on
    // the generic schema receiver, which is absent from the archived libmain.
    public static void configureSharpen(JSONObject choices, int legacy) throws android.system.ErrnoException {
        String fallback = switch (legacy) { case 2 -> "0.35"; case 3 -> "0.75"; default -> "0"; };
        String raw = choices.optString("sharpen", fallback);
        String result = fallback;
        try {
            if (raw.length() <= 32) {
                java.math.BigDecimal n = new java.math.BigDecimal(raw);
                if (Math.abs((long)n.scale()) <= 24 && n.signum() >= 0 && n.compareTo(java.math.BigDecimal.ONE) <= 0)
                    result = n.stripTrailingZeros().toPlainString();
            }
        } catch (NumberFormatException invalid) { /* use bounded legacy fallback */ }
        Os.setenv("RECOMP_SHARPEN", result, true);
    }
}
