package dev.vitanative.library;

import android.content.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/** Display relationships only. Never use a family name as an installation or save key. */
final class RegionalEditions {
    private static volatile Map<String,String> names;

    static synchronized void load(Context context) {
        if (names != null) return;
        Map<String,String> loaded = new HashMap<>();
        try (var input = context.getAssets().open("regional-editions.json")) {
            var catalog = new JSONObject(new String(StreamReads.read(input,65536),StandardCharsets.UTF_8));
            var keys = catalog.keys();
            while (keys.hasNext()) {
                String label = keys.next();
                var ids = catalog.getJSONArray(label);
                for (int i=0; i<ids.length(); i++) {
                    String id = ids.getString(i);
                    if (!HostedBuild.validTitle(id) || loaded.put(id,label) != null)
                        throw new IOException("Invalid edition catalog");
                }
            }
        } catch (IOException | org.json.JSONException problem) {
            loaded.clear();
            android.util.Log.w("VitaLibrary","Regional names unavailable",problem);
        }
        names = java.util.Collections.unmodifiableMap(loaded);
    }

    static String name(String id, String fallback) {
        var map = names;
        return map == null ? fallback : map.getOrDefault(id,fallback);
    }

    static boolean related(Game a, Game b) {
        String family = name(a.titleId(),null);
        return family != null && !a.titleId().equals(b.titleId()) && family.equals(name(b.titleId(),null));
    }
}
