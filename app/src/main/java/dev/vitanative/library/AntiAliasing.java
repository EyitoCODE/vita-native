package dev.vitanative.library;

import android.content.Context;
import android.os.Bundle;
import android.system.Os;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Preserve legacy saved indices: 1 no extra post AA, 2 FXAA. Index 3 is
 * original guest sampling, no launcher-added FXAA. SMAA and forced host MSAA
 * require actual renderer implementations, not a different environment number. */
public final class AntiAliasing {
    public static final int OFF = 1, FXAA = 2, ORIGINAL = 3;
    private AntiAliasing() {}
    public static int normalize(int value) {
        return value == OFF || value == FXAA ? value : ORIGINAL;
    }
    public static int legacy(int value) { return normalize(value) == FXAA ? FXAA : OFF; }
    public static boolean guardedRuntime(Context context) {
        try (var in = context.getAssets().open("nativ/aa-post-v1.txt")) {
            return "VITANATIVE_AA_POST_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    private static boolean on(String value) {
        return value != null && !value.isEmpty() && value.charAt(0) != '0';
    }
    /** Run after the title's launch descriptor and before SDL. The old post.c
     * bypasses its actual FSR guard when RECOMP_POST_AA is forced to 1. On an
     * FSR-capable legacy title leave FXAA to its menu/default guard instead. */
    public static void configure(Context context, Bundle options) throws android.system.ErrnoException {
        int mode = normalize(options == null ? ORIGINAL : options.getInt("post_aa", ORIGINAL));
        Os.setenv("VITANATIVE_POST_AA_MODE", Integer.toString(mode), true);
        boolean fsrPossible = on(Os.getenv("RECOMP_FSR_SUPPORTED")) || on(Os.getenv("RECOMP_FSR"));
        if (mode == FXAA && !guardedRuntime(context) && fsrPossible) {
            Os.unsetenv("RECOMP_POST_AA");
            android.util.Log.i("VitaGraphics", "Legacy FXAA follows native settings and the FSR safety guard");
        } else Os.setenv("RECOMP_POST_AA", mode == FXAA ? "1" : "0", true);
    }
}
