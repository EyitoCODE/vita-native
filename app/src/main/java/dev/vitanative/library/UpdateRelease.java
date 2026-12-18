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
    private static final Pattern VERSION = Pattern.compile(
            "(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})(?:-(alpha|beta|rc)\\.(0|[1-9][0-9]{0,8}))?");
    private static final Pattern CHECKSUM = Pattern.compile("sha256:[a-f0-9]{64}");

    static UpdateRelease newest(String json, String installedVersion) throws JSONException {
        Version installed = Version.parse(installedVersion);
        if (installed == null) return null;
        JSONArray releases = new JSONArray(json);
        UpdateRelease newest = null;
        Version newestVersion = installed;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (release == null || release.optBoolean("draft") || release.optBoolean("prerelease")) continue;
            String tag = release.optString("tag_name");
            if (!tag.startsWith("v")) continue;
            String version = tag.substring(1);
            Version candidate = Version.parse(version);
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

    private record Version(int major, int minor, int patch, int stage, int iteration) implements Comparable<Version> {
        static Version parse(String version) {
            if (version == null) return null;
            // The two-part display name belongs to build 20, immediately after 0.12.0.
            if ("0.2".equals(version)) return new Version(0, 12, 1, 3, 0);
            var match = VERSION.matcher(version);
            if (!match.matches()) return null;
            String stage = match.group(4);
            int order = stage == null ? 3 : switch (stage) {
                case "alpha" -> 0;
                case "beta" -> 1;
                default -> 2;
            };
            return new Version(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                    Integer.parseInt(match.group(3)), order, stage == null ? 0 : Integer.parseInt(match.group(5)));
        }

        boolean stable() { return stage == 3; }

        @Override public int compareTo(Version other) {
            int order = Integer.compare(major, other.major);
            if (order == 0) order = Integer.compare(minor, other.minor);
            if (order == 0) order = Integer.compare(patch, other.patch);
            if (order == 0) order = Integer.compare(stage, other.stage);
            if (order == 0) order = Integer.compare(iteration, other.iteration);
            return order;
        }
    }
}
