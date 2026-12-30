package dev.vitanative.library;

import android.content.Context;

/** Internal package asset is absent from normal/release packages. */
public final class GpuAttributionCapability {
    private GpuAttributionCapability() {}
    public static boolean startupLoggerOff(android.os.Bundle graphics) {
        if(graphics==null)return false;
        try {
            String raw=graphics.getString("runtime_settings","{}");
            return raw.length()<=32768 && "0".equals(new org.json.JSONObject(raw).optString("perf_log","0"));
        } catch(Exception malformed){return false;}
    }
    public static boolean available(Context c,String profile) {
        if(!UserProfiles.activeId(c).equals(profile))return false;
        try(var in=c.getAssets().open(GpuAttributionTrial.CAPABILITY)) {
            return GpuAttributionTrial.capability(in,profile);
        } catch(Exception unavailable){return false;}
    }
}
