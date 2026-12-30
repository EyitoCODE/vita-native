package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;

/** One allowlisted public release feed. An asset digest authenticates bytes against
 * the HTTPS publisher's release metadata, not against an independent signature. */
final class DriverCatalog {
    private static final String REPO = "K11MCH1/AdrenoToolsDrivers";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases?per_page=20";
    private static final long MAX_ZIP = 256L * 1024 * 1024, DAY = 86400000L;
    private static final int MAX_METADATA = 4 * 1024 * 1024;
    private static final java.util.concurrent.ExecutorService CHECKER = Executors.newSingleThreadExecutor();
    private static final Object CACHE_LOCK = new Object(), DOWNLOAD_LOCK = new Object();
    private static boolean checking;
    record Release(String tag, String name, String notes, String published, String asset, long size,
                   String sha, String url) {
        boolean verified() { return sha.matches("[a-f0-9]{64}") && size > 0 && size <= MAX_ZIP; }
        String description() { return tag + " / " + asset; }
    }
    private final Context context;
    private final SharedPreferences prefs;
    DriverCatalog(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("driver_catalog", Context.MODE_PRIVATE);
    }

    static boolean compatibleDevice() {
        return DriverFamilies.device(GraphicsPolicy.qualcomm(), Build.HARDWARE + " " + Build.BOARD + " "
                + (Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "")) == DriverFamilies.Family.ADRENO;
    }
    boolean alerts() { return prefs.getBoolean("alerts", false); }
    void alerts(boolean enabled) {
        prefs.edit().putBoolean("alerts", enabled).remove("last_check").apply();
    }

    static File directory(Context c) { return new File(c.getFilesDir(), "verified-driver-zips"); }
    static File archive(Context c, String name) {
        return name != null && name.matches("[a-f0-9]{64}\\.zip") ? new File(directory(c), name) : null;
    }
    static Uri uri(Context c, String sha) {
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".driver-zips")
                .appendPath(sha + ".zip").build();
    }
    private AtomicFile cache() { return new AtomicFile(new File(context.getFilesDir(), "driver-catalog-v1.json")); }

    private static String safeText(String input, int max) {
        String clean = input.replaceAll("[\\p{Cf}\\p{Cntrl}&&[^\\n\\t]]", " ");
        return clean.substring(0, Math.min(clean.length(), max));
    }
    private static boolean https(URI u, String host) {
        return "https".equals(u.getScheme()) && host.equalsIgnoreCase(u.getHost())
                && u.getRawUserInfo() == null && (u.getPort() == -1 || u.getPort() == 443)
                && u.getRawFragment() == null;
    }
    private static boolean assetUrl(String raw, String tag, String name) {
        try {
            URI u = URI.create(raw);
            return https(u, "github.com") && u.getRawQuery() == null
                    && tag.matches("[A-Za-z0-9_.+-]{1,120}") && !tag.equals(".") && !tag.equals("..")
                    && name.matches("[A-Za-z0-9_][A-Za-z0-9_.+() -]{0,179}\\.zip")
                    && u.getPath().equals("/" + REPO + "/releases/download/" + tag + "/" + name);
        } catch (RuntimeException invalid) { return false; }
    }

    private static List<Release> parse(byte[] data) throws Exception {
        JSONArray input = new JSONArray(new String(data, StandardCharsets.UTF_8));
        List<Release> result = new ArrayList<>();
        for (int i = 0; i < Math.min(input.length(), 20); i++) {
            JSONObject r = input.optJSONObject(i);
            if (r == null || r.optBoolean("draft") || r.optBoolean("prerelease")) continue;
            String tag = r.optString("tag_name"), name = safeText(r.optString("name", tag), 160);
            String published = r.optString("published_at");
            try { java.time.OffsetDateTime.parse(published); } catch (RuntimeException e) { continue; }
            JSONArray assets = r.optJSONArray("assets");
            if (assets == null) continue;
            for (int j = 0; j < Math.min(assets.length(), 40) && result.size() < 60; j++) {
                var a = assets.optJSONObject(j);
                if (a == null || !"uploaded".equals(a.optString("state"))) continue;
                String filename = a.optString("name"), url = a.optString("browser_download_url");
                if (!assetUrl(url, tag, filename) || !(tag + " " + name + " " + filename)
                        .toLowerCase(Locale.ROOT).contains("turnip")) continue;
                String digest = a.optString("digest");
                String sha = digest.matches("sha256:[a-fA-F0-9]{64}")
                        ? digest.substring(7).toLowerCase(Locale.ROOT) : "";
                result.add(new Release(tag, name, safeText(r.optString("body"), 12000), published,
                        filename, a.optLong("size", -1), sha, url));
            }
        }
        result.sort(Comparator.comparing((Release r) -> java.time.OffsetDateTime.parse(r.published()).toInstant()).reversed()
                .thenComparing(Release::asset));
        return List.copyOf(result);
    }

    List<Release> cached() {
        synchronized (CACHE_LOCK) {
            try (InputStream in = cache().openRead()) {
                byte[] bytes = StreamReads.read(in, MAX_METADATA + 1);
                return bytes.length > MAX_METADATA ? List.of() : parse(bytes);
            } catch (Exception invalid) { return List.of(); }
        }
    }

    List<Release> refresh() throws Exception {
        synchronized (CACHE_LOCK) { return refreshLocked(); }
    }

    private List<Release> refreshLocked() throws Exception {
        OnlineRequests.require(context);
        HttpURLConnection connection = request(URI.create(API), false);
        try {
            byte[] raw;
            try (InputStream in = connection.getInputStream()) {
                raw = StreamReads.read(in, MAX_METADATA + 1);
            }
            if (raw.length > MAX_METADATA) throw new IOException("Driver release listing is too large.");
            List<Release> result = parse(raw);
            AtomicFile target = cache();
            var out = target.startWrite();
            try { out.write(raw); target.finishWrite(out); }
            catch (IOException | RuntimeException e) { target.failWrite(out); throw e; }
            return result;
        } finally { connection.disconnect(); }
    }

    // API endpoint stays on api.github.com. A reviewed asset may redirect only
    // to GitHub's exact asset CDN hosts; no credentials, general redirects or HTTP.
    private static HttpURLConnection request(URI uri, boolean asset) throws IOException {
        for (int hops = 0; hops <= 4; hops++) {
            boolean allowed = asset ? (hops == 0 ? https(uri, "github.com")
                    : https(uri, "release-assets.githubusercontent.com") || https(uri, "objects.githubusercontent.com"))
                    : hops == 0 && https(uri, "api.github.com");
            if (!allowed) throw new IOException("Unapproved driver download host.");
            HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "VitaNative-DriverCatalog");
            c.setRequestProperty("Accept", asset ? "application/octet-stream" : "application/vnd.github+json");
            c.setRequestProperty("Accept-Encoding", "identity");
            boolean keep = false;
            try {
                int status = c.getResponseCode();
                if (status == 200) { keep = true; return c; }
                if (asset && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)) {
                    String location = c.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing release redirect.");
                    uri = uri.resolve(location);
                } else throw new IOException("Driver source returned HTTP " + status + ".");
            } catch (RuntimeException e) { throw new IOException("Invalid driver source response."); }
            finally { if (!keep) c.disconnect(); }
        }
        throw new IOException("Too many release redirects.");
    }

    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) b.append(String.format(Locale.ROOT, "%02x", value & 255));
        return b.toString();
    }
    private static String revision(String sha) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) bytes[i] = (byte) Integer.parseInt(sha.substring(i*2, i*2+2), 16);
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
    }
    boolean installed(Release r) {
        if (!r.verified()) return false;
        var d = new GpuDrivers(context).lookup(uri(context, r.sha()).toString());
        File f = archive(context, r.sha() + ".zip");
        return d != null && revision(r.sha()).equals(d.revision()) && f.isFile() && f.length() == r.size();
    }

    /** Called only after explicit confirmation of a specific release/digest. */
    GpuDrivers.Driver install(Release r) throws Exception {
        synchronized (DOWNLOAD_LOCK) { return installLocked(r); }
    }

    private GpuDrivers.Driver installLocked(Release r) throws Exception {
        if (!r.verified() || !assetUrl(r.url(), r.tag(), r.asset()) || !compatibleDevice())
            throw new IOException("Driver release is not eligible for verified download.");
        OnlineRequests.require(context);
        File dir = directory(context);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Driver storage unavailable.");
        File target = archive(context, r.sha() + ".zip");
        File stage = Files.createTempFile(dir.toPath(), ".download-", ".part").toFile();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            var c = request(URI.create(r.url()), true);
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(stage)) {
                byte[] buffer = new byte[65536]; long total = 0;
                long deadline = android.os.SystemClock.elapsedRealtime() + 10 * 60_000L;
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (android.os.SystemClock.elapsedRealtime() > deadline)
                        throw new IOException("Driver download timed out.");
                    if (n == 0 || (total += n) > r.size()) throw new IOException("Unexpected driver download size.");
                    digest.update(buffer, 0, n); out.write(buffer, 0, n);
                }
                if (total != r.size() || !r.sha().equals(hex(digest.digest())))
                    throw new IOException("Driver SHA-256 or size did not match the release metadata.");
                out.getFD().sync();
            } finally { c.disconnect(); }
            GpuDrivers drivers = new GpuDrivers(context);
            GpuDrivers.Driver inspected = drivers.inspect(new FileInputStream(stage), uri(context, r.sha()).toString());
            if (!revision(r.sha()).equals(inspected.revision()) || inspected.family() != DriverFamilies.Family.ADRENO
                    || drivers.mismatch(inspected)) throw new IOException("Driver ZIP or GPU family did not match.");
            // Existing digest files contain exactly the same expected bytes. Reuse
            // only after validation; repair an invalid same-digest file atomically.
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (!drivers.addVerified(inspected)) throw new IOException("Could not register verified driver.");
            return inspected;
        } finally { if (stage.isFile()) stage.delete(); }
    }

    /** Opt-in foreground-only feed checks, at most daily. Never install or select. */
    void foregroundCheck(java.util.function.Consumer<Release> notify) {
        synchronized (DriverCatalog.class) {
            long now = System.currentTimeMillis(), last = prefs.getLong("last_check", 0);
            if (checking || !alerts() || !compatibleDevice()
                    || OnlineRequests.disconnected(context) || (now >= last && now - last < DAY)) return;
            checking = true;
            prefs.edit().putLong("last_check", now).apply();
        }
        CHECKER.execute(() -> {
            try {
                List<Release> releases = refresh();
                Release newest = releases.stream().filter(Release::verified).findFirst().orElse(null);
                if (newest != null && alerts() && !installed(newest)
                        && !newest.sha().equals(prefs.getString("last_notice", ""))) notify.accept(newest);
            } catch (Exception unavailable) { /* Optional checks never interrupt offline use. */ }
            finally { synchronized (DriverCatalog.class) { checking = false; } }
        });
    }
    void noticed(Release r) { prefs.edit().putString("last_notice", r.sha()).apply(); }
}
