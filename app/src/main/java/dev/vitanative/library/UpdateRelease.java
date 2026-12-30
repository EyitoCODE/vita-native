package dev.vitanative.library;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.regex.Pattern;

/** Reads the public release feed without trusting its asset names, sizes, or URLs. */
record UpdateRelease(String version, String notes, URI download, String sha256, long size) {
    private static final String DOWNLOAD_ROOT = "https://github.com/EyitoCODE/vita-native/releases/download/";
    static final long MAX_APK_BYTES = 1024L * 1024 * 1024;
    private static final Pattern CHECKSUM = Pattern.compile("sha256:[a-f0-9]{64}");

    static UpdateRelease newest(String json, String installedVersion) throws JSONException {
        UpdateVersion installed = UpdateVersion.parse(installedVersion);
        if (installed == null) return null;
        JSONArray releases = new JSONArray(json);
        UpdateRelease newest = null;
        UpdateVersion newestVersion = installed;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release == null || release.optBoolean("draft") || release.optBoolean("prerelease")) continue;
            String tag = release.optString("tag_name");
            if (!tag.startsWith("v")) continue;
            String version = tag.substring(1);
            UpdateVersion candidate = UpdateVersion.parse(version);
            if (candidate == null || !candidate.stable() || candidate.compareTo(newestVersion) <= 0) continue;
            UpdateRelease match = findAsset(release, tag, version);
            if (match == null) continue;
            newest = match;
            newestVersion = candidate;
        }
        return newest;
    }

    private static UpdateRelease findAsset(JSONObject release, String tag, String version) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        String filename = "vita-native-" + version + ".apk";
        String expectedUrl = DOWNLOAD_ROOT + tag + "/" + filename;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !filename.equals(asset.optString("name"))
                    || !"uploaded".equals(asset.optString("state"))
                    || !expectedUrl.equals(asset.optString("browser_download_url"))) continue;
            String digest = asset.optString("digest");
            long size = asset.optLong("size", -1);
            if (size <= 0 || size > MAX_APK_BYTES || !CHECKSUM.matcher(digest).matches()) continue;
            String notes = release.optString("body").trim();
            if (notes.length() > 16_000) notes = notes.substring(0, 16_000) + "…";
            return new UpdateRelease(version, notes, URI.create(expectedUrl), digest.substring(7), size);
        }
        return null;
    }

    /** Restore only a fully bounded, previously validated release from private cache.
     * URL is derived from the same exact repository naming rule, not from preferences. */
    static UpdateRelease cached(String version,String notes,String digest,long size,String installed) {
        if (!UpdateVersion.shouldNotify(installed,null,version)||notes==null||notes.length()>16_001
                || digest==null||!CHECKSUM.matcher("sha256:"+digest).matches()||size<=0||size>MAX_APK_BYTES) return null;
        return new UpdateRelease(version,notes,URI.create(DOWNLOAD_ROOT+"v"+version+"/vita-native-"+version+".apk"),digest,size);
    }
}
