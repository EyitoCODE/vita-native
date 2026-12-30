package dev.vitanative.library;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;

/** Authenticates explicitly requested remote byte edits and keeps verified payloads for offline builds. */
final class GamePatches {
    private static final String REPOSITORY = "https://raw.githubusercontent.com/EyitoCODE/vita-native/";
    private static final int MAX_PAYLOAD = 128 * 1024;
    private static final int MAX_EXECUTABLE = 128 * 1024 * 1024;

    record Patch(String id, String sourceHash, String payloadHash, String commit, int fps) {
        String prefix() { return "patch-" + id + "-"; }
        String revision() { return payloadHash + "\n"; }
    }

    static List<Patch> matching(Context context, HostedBuild build, Path app0, Path firmware) throws IOException {
        if (!build.experimental()) return List.of();
        try (var metadata = Files.newInputStream(app0.resolve("sce_sys/param.sfo"))) {
            byte[] sfo = StreamReads.read(metadata, 64 * 1024 + 1);
            if (sfo.length > 64 * 1024 || !build.titleId.equals(LibraryFiles.readSfoString(sfo, "TITLE_ID"))) {
                return List.of();
            }
            String version = LibraryFiles.readSfoString(sfo, "VERSION");
            String appVersion = LibraryFiles.readSfoString(sfo, "APP_VER");
            var result = new ArrayList<Patch>();
            try (var input = context.getAssets().open("game-patches.json")) {
                var catalog = new JSONArray(new String(StreamReads.read(input, MAX_PAYLOAD), StandardCharsets.UTF_8));
                for (int i = 0; i < catalog.length(); i++) {
                    JSONObject item = catalog.getJSONObject(i);
                    if (!build.titleId.equals(item.getString("title")) || !version.equals(item.getString("version"))
                            || !appVersion.equals(item.getString("app_version")) || !eligible(context, item)) continue;
                    if (!matchesModules(app0.resolve("sce_module"), item.optJSONObject("required_game_modules"))
                            || firmware != null && !matchesModules(firmware, item.optJSONObject("required_firmware_modules"))) {
                        continue;
                    }
                    String id = item.getString("id");
                    String source = item.getString("source_sha256");
                    String payload = item.getString("payload_sha256");
                    String commit = item.getString("commit");
                    int fps = item.getInt("fps");
                    if (!id.matches("[a-z0-9.-]{1,60}") || !source.matches("[a-f0-9]{64}")
                            || !payload.matches("[a-f0-9]{64}") || !commit.matches("[a-f0-9]{40}")
                            || !List.of(60, 90, 120).contains(fps)) throw new IOException("Invalid game patch catalog.");
                    result.add(new Patch(id, source, payload, commit, fps));
                }
            }
            return result;
        } catch (org.json.JSONException malformed) {
            throw new IOException("Invalid game patch catalog.", malformed);
        }
    }

    private static boolean matchesModules(Path folder, JSONObject hashes) throws IOException, org.json.JSONException {
        if (hashes == null) return true;
        for (var names = hashes.keys(); names.hasNext();) {
            String name = names.next();
            if (!name.matches("[A-Za-z0-9_]+\\.suprx\\.elf")) throw new IOException("Invalid game patch module name.");
            Path file = folder.resolve(name);
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_EXECUTABLE
                    || !fileHash(file).equals(hashes.getString(name))) return false;
        }
        return true;
    }

    private static boolean eligible(Context context, JSONObject item) throws org.json.JSONException {
        JSONArray devices = item.getJSONArray("verified_devices");
        for (int i = 0; i < devices.length(); i++) {
            if (Build.MODEL.equals(devices.getString(i))) return true;
        }
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
        try (var marker = context.getAssets().open("test-game-patches.txt")) {
            return marker.read() == '1';
        } catch (IOException unavailable) {
            return false;
        }
    }

    static Path apply(Context context, Patch patch, Path original, Path destination) throws Exception {
        if (Files.size(original) > MAX_EXECUTABLE) throw new IOException("Game executable exceeds the patch limit.");
        if (!fileHash(original).equals(patch.sourceHash())) throw new IOException("Game patch executable hash does not match.");
        byte[] data = cachedPayload(context, patch);
        if (data == null) throw new IOException("Optional patch payload not cached.");
        JSONObject payload = checkedPayload(patch, data);
        JSONArray edits = payload.getJSONArray("edits");
        int end = 0;
        if (edits.length() == 0) throw new IOException("Game patch contains no edits.");
        long length = Files.size(original);
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[131072];
        try (var input = new java.io.BufferedInputStream(Files.newInputStream(original));
             var output = new java.security.DigestOutputStream(Files.newOutputStream(destination,
                     java.nio.file.StandardOpenOption.CREATE_NEW), digest)) {
            for (int i = 0; i < edits.length(); i++) {
                JSONArray edit = edits.getJSONArray(i);
                int offset = edit.getInt(0);
                byte[] before = hex(edit.getString(1));
                byte[] after = hex(edit.getString(2));
                if (before.length != after.length || offset < end || offset > length - before.length)
                    throw new IOException("Game patch edit outside the executable.");
                copy(input, output, buffer, offset - end);
                if (!Arrays.equals(StreamReads.read(input, before.length), before))
                    throw new IOException("Game patch edit does not match the original bytes.");
                output.write(after);
                end = offset + after.length;
            }
            copy(input, output, buffer, length - end);
        }
        if (!MessageDigest.isEqual(digest.digest(), hex(payload.getString("output_sha256"))))
            throw new IOException("Game patch output hash does not match.");
        return destination;
    }

    private static void copy(java.io.InputStream in, java.io.OutputStream out, byte[] buffer, long size) throws IOException {
        while (size > 0) {
            int n = in.read(buffer, 0, (int)Math.min(size, buffer.length));
            if (n <= 0) throw new IOException("Incomplete executable.");
            out.write(buffer, 0, n);
            size -= n;
        }
    }

    private static String fileHash(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[131072];
            long total = 0;
            for (int n; (n = input.read(buffer)) != -1;) {
                if ((total += n) > MAX_EXECUTABLE) throw new IOException("Module exceeds size limit.");
                digest.update(buffer, 0, n);
            }
            return encoded(digest.digest());
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static java.io.File payloadFile(Context context, Patch patch) throws IOException {
        if (!patch.payloadHash().matches("[a-f0-9]{64}")) throw new IOException("Invalid patch digest.");
        return new java.io.File(new java.io.File(context.getFilesDir(), "remote-fps-patches"),
                patch.payloadHash() + ".json");
    }

    private static JSONObject checkedPayload(Patch patch, byte[] data) throws Exception {
        if (data.length > MAX_PAYLOAD || !hash(data).equals(patch.payloadHash()))
            throw new IOException("Game patch payload hash does not match.");
        JSONObject payload = new JSONObject(new String(data, StandardCharsets.UTF_8));
        if (payload.getInt("format") != 1 || !patch.id().equals(payload.getString("id"))
                || !patch.sourceHash().equals(payload.getString("source_sha256")))
            throw new IOException("Invalid game patch payload.");
        return payload;
    }

    private static synchronized byte[] cachedPayload(Context context, Patch patch) {
        try {
            var file = new android.util.AtomicFile(payloadFile(context, patch));
            try (var input = file.openRead()) {
                byte[] data = StreamReads.read(input, MAX_PAYLOAD + 1);
                checkedPayload(patch, data);
                return data;
            }
        } catch (Exception unavailable) { return null; }
    }

    static boolean cached(Context context, Patch patch) {
        return cachedPayload(context, patch) != null;
    }

    /** Called only after the user has reviewed the matching local stock data. */
    static synchronized int cacheReviewed(Context context, HostedBuild build,
                                          List<Patch> reviewed) throws Exception {
        if (reviewed.isEmpty() || !reviewed.equals(matching(context, build, build.fs.resolve("app0"), null)))
            throw new IOException("Local patch compatibility changed. Review again.");
        int count = 0;
        for (Patch patch : reviewed) {
            if (cached(context, patch)) { count++; continue; }
            OnlineRequests.require(context);
            byte[] data;
            try { data = download(patch); }
            catch (IOException failed) { OnlineRequests.require(context); throw failed; }
            checkedPayload(patch, data);
            java.io.File destination = payloadFile(context, patch);
            Files.createDirectories(destination.getParentFile().toPath());
            var atomic = new android.util.AtomicFile(destination);
            var output = atomic.startWrite();
            try {
                output.write(data);
                atomic.finishWrite(output);
            } catch (IOException | RuntimeException failed) {
                atomic.failWrite(output);
                throw failed;
            }
            if (!cached(context, patch)) throw new IOException("Could not verify the saved patch payload.");
            count++;
        }
        return count;
    }

    private static byte[] download(Patch patch) throws Exception {
        var connection = (HttpsURLConnection) URI.create(REPOSITORY + patch.commit() + "/patches/"
                + patch.id() + ".json").toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(12_000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Game patch download failed.");
            try (var input = connection.getInputStream()) {
                byte[] payload = StreamReads.read(input, MAX_PAYLOAD + 1);
                if (payload.length > MAX_PAYLOAD || !hash(payload).equals(patch.payloadHash())) {
                    throw new IOException("Game patch download hash does not match.");
                }
                return payload;
            }
        } finally {
            connection.disconnect();
        }
    }

    static Patch installed(Context context, HostedBuild build, int fps) {
        for (Patch patch : installed(context, build)) {
            if (patch.fps() == fps) return patch;
        }
        return null;
    }

    static List<Patch> installed(Context context, HostedBuild build) {
        try {
            var result = new ArrayList<Patch>();
            for (Patch patch : matching(context, build, build.fs.resolve("app0"), null)) {
                String prefix = patch.prefix();
                Path revision = build.modules.resolve(prefix + "revision.txt");
                if (Files.isRegularFile(build.modules.resolve(prefix + build.moduleName))
                        && Files.isRegularFile(build.modules.resolve(prefix + "launch.txt"))
                        && Files.isRegularFile(build.modules.resolve(prefix + "game.img"))
                        && Files.isRegularFile(revision) && Files.size(revision) == 65
                        && new String(Files.readAllBytes(revision), StandardCharsets.US_ASCII)
                                .equals(patch.revision())) result.add(patch);
            }
            return result;
        } catch (IOException unavailable) {
            return List.of();
        }
    }

    private static byte[] hex(String value) throws IOException {
        if (!value.matches("(?:[a-f0-9]{2}){1,64}")) throw new IOException("Invalid game patch edit bytes.");
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(value.substring(2 * i, 2 * i + 2), 16);
        return bytes;
    }

    private static String hash(byte[] bytes) {
        try {
            return encoded(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static String encoded(byte[] bytes) {
        var output = new StringBuilder(64);
        for (byte b : bytes) output.append(Character.forDigit((b >>> 4) & 15, 16))
                .append(Character.forDigit(b & 15, 16));
        return output.toString();
    }
}
