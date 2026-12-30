package dev.vitanative.library;

import android.content.Context;
import android.system.Os;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** The legacy anisotropy key remains portable. New sampler/LOD controls require
 * the rebuilt renderer; never forward an unsupported mode to a legacy APK. */
public final class TextureFiltering {
    private static final Set<String> LEGACY = Set.of("1", "2", "4", "8", "16");
    private static final Set<String> MODES = Set.of("1", "nearest", "bilinear", "trilinear", "2", "4", "8", "16");
    private TextureFiltering() {}

    public static boolean available(Context context) {
        try (var in = context.getAssets().open("nativ/texture-filter-v1.txt")) {
            return "VITANATIVE_TEXTURE_FILTER_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    static boolean legacyValue(String value) { return value != null && LEGACY.contains(value); }
    static String normalize(String value, boolean enhanced) {
        return value != null && (enhanced ? MODES : LEGACY).contains(value) ? value : "1";
    }
    static int quarters(String value) {
        try {
            if (value == null || !value.matches("[+-]?[0-9]{1,2}(\\.[0-9]{1,3})?")) return 0;
            int q = new BigDecimal(value).multiply(BigDecimal.valueOf(4)).intValueExact();
            return q >= -8 && q <= 8 ? q : 0;
        } catch (RuntimeException invalid) { return 0; }
    }
    static String lodValue(String value) {
        return BigDecimal.valueOf(quarters(value)).divide(BigDecimal.valueOf(4)).stripTrailingZeros().toPlainString();
    }
    static JSONObject legacyDefinition(JSONObject option) {
        try {
            JSONObject copy = new JSONObject(option.toString());
            JSONArray values = option.getJSONArray("values"), labels = option.getJSONArray("labels");
            JSONArray kept = new JSONArray(), names = new JSONArray();
            for (int i = 0; i < values.length(); i++) if (legacyValue(values.getString(i))) {
                kept.put(values.getString(i)); names.put(labels.getString(i));
            }
            return copy.put("values", kept).put("labels", names);
        } catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
    }
    /** Applied after title environment and before SDL. Only validated controls
     * are forwarded; application settings supersede old native menu overrides. */
    public static void configure(Context context, JSONObject choices) throws android.system.ErrnoException {
        Os.unsetenv("VITANATIVE_TEXTURE_FILTER");
        Os.unsetenv("VITANATIVE_TEXTURE_LOD_QUARTERS");
        if (!available(context)) return;
        String mode = normalize(choices.optString("anisotropy", "1"), true);
        int lod = quarters(choices.optString("texture_lod_bias", "0"));
        Os.setenv("RECOMP_ANISO", "1", true);
        Os.setenv("VITANATIVE_TEXTURE_FILTER", mode, true);
        Os.setenv("VITANATIVE_TEXTURE_LOD_QUARTERS", Integer.toString(lod), true);
    }
}
