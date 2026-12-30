package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;

/** Cache ownership follows the hosted renderer process, including its shutdown writes. */
public final class ShaderCache {
    private static FileLock session;

    private static Path folder(Context context, String title) throws IOException {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid game ID");
        return context.getCacheDir().toPath().resolve("vita-shaders").resolve(title);
    }

    static Path profile(Context context, String title) throws IOException {
        return folder(context, title).resolve("functions.v1");
    }

    static boolean isTrainingProfile(Path profile) throws IOException {
        return Files.isRegularFile(profile) && Files.size(profile) == 524288;
    }

    private static FileChannel channel(Path dir) throws IOException {
        Files.createDirectories(dir.getParent());
        return FileChannel.open(dir.resolveSibling(dir.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    static FileChannel preparationLock(Context context, String title) throws IOException {
        return channel(folder(context, title));
    }

    static int archiveCount(Path file) {
        try {
            if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0;
            long size = Files.size(file);
            if (size <= 24 || size > 128L * 1024 * 1024) return 0;
            try (var in = Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                byte[] header = StreamReads.read(in, 24);
                if (header.length != 24) return 0;
                var fields = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                int magic = fields.getInt(), count = fields.getInt(), index = fields.getInt(), reserved = fields.getInt();
                return magic == 0x31505356 && count > 0 && count <= 32768 && index >= 24
                        && index < size && reserved == 0 ? count : 0;
            }
        } catch (IOException | SecurityException invalid) { return 0; }
    }

    /** Caller already holds the exact title cache lock. The native runtime
     * additionally verifies the full record table, payload and shader inputs. */
    static boolean publishArchiveLocked(Context context, String title, Path staged) throws IOException {
        if (archiveCount(staged) == 0) return false;
        Path destination = archive(context, title);
        Files.createDirectories(destination.getParent());
        Files.move(staged, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    // The independent shader identity is generated from exact packaged translator
    // inputs, never the APK update timestamp or guest compatibility token.
    private static String shaderIdentity(Context context) {
        try (var input = context.getAssets().open("shader-cache-identity.txt")) {
            return ShaderCacheIdentity.parse(StreamReads.read(input, 66));
        } catch (IOException | SecurityException absent) { return null; }
    }

    /** Bind prepared archives to the reviewed revision and installed data stamp.
     * This small stamp is not a substitute for the existing actual launch and
     * prepared-data verification. Unknown legacy data stays unscoped. */
    private static String dataScope(Context context, String title) throws IOException {
        if (!HostedBuild.validTitle(title)) return null;
        Path root = context.getFilesDir().toPath().resolve("games").resolve(title);
        var edition = PreparedPlay.recordedEdition(root, title);
        if (edition == null) return null;
        Path slot = PreparedPlay.slot(root, false);
        Path stamp = slot.resolve("app0.sha256");
        if (!Files.isDirectory(slot, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(stamp, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null;
        byte[] data;
        try (var in = Files.newInputStream(stamp, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            data = StreamReads.read(in, 33);
        }
        if (data.length != 32 || !slot.equals(PreparedPlay.slot(root, false))
                || !edition.equals(PreparedPlay.recordedEdition(root, title))) return null;
        return ShaderCacheIdentity.scope(edition.version(), data);
    }

    private static Path archive(Context context, String title) throws IOException {
        String identity = shaderIdentity(context);
        if (identity != null)
            return folder(context, title).resolve(ShaderCacheIdentity.archiveName(identity, dataScope(context, title)));
        // Missing/invalid asset is intentionally isolated to the old per-install
        // namespace, with no reuse of another translator's archive.
        try {
            long installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return folder(context, title).resolve("spirv-" + installed + ".bin");
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            throw new IOException("Cannot identify shader translator version", missing);
        }
    }

    record Freshness(String identity, boolean stale) {}

    /** Advisory only; never a launch/build gate. A legacy archive's precise
     * revision/translator history is unknown; do not relabel or load it as current. */
    static Freshness freshness(Context context, String title) {
        try {
            String identity = shaderIdentity(context);
            if (identity == null || !ShaderPreparation.available(context)) return new Freshness(null, false);
            String scope = dataScope(context, title);
            if (scope == null) return new Freshness(null, false);
            String offer = ShaderCacheIdentity.offerIdentity(identity, scope);
            Path dir = folder(context, title);
            Path current = dir.resolve(ShaderCacheIdentity.archiveName(identity, scope));
            if (!Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !Files.isDirectory(dir.getParent(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || archiveCount(current) > 0) return new Freshness(offer, false);
            // Only known prior names and bounded header reads; neither inventory
            // nor a corrupt/unavailable candidate can block normal Play.
            int count = 0;
            try (var entries = Files.newDirectoryStream(dir)) {
                for (Path candidate : entries) {
                    if (++count > 512) return new Freshness(offer, false);
                    if (ShaderCacheIdentity.prior(candidate.getFileName().toString(), identity, scope)
                            && archiveCount(candidate) > 0) return new Freshness(offer, true);
                }
            }
            return new Freshness(offer, false);
        } catch (IOException | RuntimeException unavailable) { return new Freshness(null, false); }
    }

    static void publish(Context context, String title, Path staged) {
        publishFile(context, title, staged.resolveSibling("textures.bin"), true);
        publishFile(context, title, staged, false);
    }

    private static void publishFile(Context context, String title, Path staged, boolean textures) {
        if (!Files.isRegularFile(staged)) return;
        try {
            Path destination = textures ? folder(context, title).resolve("textures.v1") : archive(context, title);
            try (var owner = channel(destination.getParent()); var lock = owner.tryLock()) {
                if (lock == null) return;
                if (!textures) {
                    publishArchiveLocked(context, title, staged);
                } else {
                    Files.createDirectories(destination.getParent());
                    Files.move(staged, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException | OverlappingFileLockException unavailable) {
            android.util.Log.w("VitaShaders", "Could not install optional shader archive", unavailable);
        }
    }

    public static synchronized void configure(Activity activity, String title) {
        if (session != null) return;
        try {
            Path dir = folder(activity, title);
            var intent = activity.getIntent();
            GraphicsPolicy.configure(activity);
            String actualDriver = PipelineCache.driverIdentity(activity);
            if (actualDriver == null) throw new IOException("Unverified custom driver identity");
            String shaderVersion = shaderIdentity(activity);
            if (shaderVersion == null)
                shaderVersion = "legacy-install:" + activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).lastUpdateTime;
            String identity = android.os.Build.FINGERPRINT + "\n"
                    + "shader:" + shaderVersion
                    + "\n" + intent.getStringExtra("vita_cache_version")
                    + "\n" + actualDriver + GraphicsAccuracy.cacheSalt();
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(identity.getBytes(StandardCharsets.UTF_8));
            String scope = dataScope(activity, title);
            if (scope != null) digest.update(("\nprepared-data:" + scope).getBytes(StandardCharsets.US_ASCII));
            Path game = activity.getFilesDir().toPath().resolve("games").resolve(title);
            for (String name : new String[]{"fs/app0.id", PreparedPlay.slot(game, false).getFileName() + "/edition",
                    "modules/" + BuildArchiveIdentity.MARKER}) {
                Path stamp = game.resolve(name);
                if (Files.isRegularFile(stamp, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    try (var in = Files.newInputStream(stamp, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        byte[] record = StreamReads.read(in, 257);
                        if (record.length <= 256) digest.update(record);
                    }
                }
            }
            String key = android.util.Base64.encodeToString(digest.digest(),
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            FileChannel owner = channel(dir);
            try {
                session = owner.tryLock();
                if (session == null) throw new IOException("Cache already in use");
                String path = Files.createDirectories(dir.resolve(key)).toString();
                Os.setenv("VITA_PROFILE", profile(activity, title).toString(), true);
                Os.setenv("VITA_TEXTURES", dir.resolve("textures.v1").toString(), true);
                Os.setenv("VITA_SHADER_ARCHIVE", archive(activity, title).toString(), true);
                Os.setenv("RECOMP_SHADER_CACHE", path, true);
                // Driver binary reuse is independent of proactive preparation.
                // Only a verified patched SDL build may consume/publish driver blobs.
                Path vk = PipelineCache.path(activity, dir, actualDriver);
                Os.setenv("RECOMP_VK_PIPELINE_CACHE", vk == null ? "0" : vk.toString(), true);
                int shaderMode = intent.getIntExtra("vita_warmup", 2);
                if (shaderMode < 1 || shaderMode > 4) shaderMode = 2;
                int pipelines = intent.getIntExtra("vita_pipelines", 2);
                if (pipelines < 1 || pipelines > 3) pipelines = 2;
                int intensity = intent.getIntExtra("vita_pipeline_intensity", 2);
                if (intensity < 1 || intensity > 3) intensity = 2;
                int startup = intent.getIntExtra("vita_pipeline_startup", 1);
                boolean split = PipelineCache.prelaunchAvailable(activity);
                boolean proactive = pipelines != 1;
                // Older runtimes couple recipe loading and pipeline replay.
                boolean shaderWarm = shaderMode != 4;
                boolean fileWarmup = split ? proactive || shaderWarm : proactive;
                boolean predict = pipelines == 3;
                Os.setenv("RECOMP_SHADER_RECIPES", split || proactive ? "1" : "0", true);
                Os.setenv("RECOMP_SHADER_LOADER", fileWarmup ? "1" : "0", true);
                Os.setenv("RECOMP_PIPE_PREDICT", predict ? "1" : "0", true);
                Os.setenv("RECOMP_SHADER_PREDICT", predict ? "1" : "0", true);
                Os.setenv("VITANATIVE_PIPELINE_PRECOMPILE", proactive ? "1" : "0", true);
                Os.setenv("VITANATIVE_SHADER_REPLAY", shaderWarm ? "1" : "0", true);
                Os.setenv("VITANATIVE_PIPELINE_PRELAUNCH_MS", split && proactive && startup != 2
                        ? intensity == 1 ? "500" : intensity == 3 ? "3000" : "1500" : "0", true);
                // Do not stop the guest a second time after the bounded prelaunch phase.
                if (proactive || !fileWarmup || !shaderWarm) Os.setenv("RECOMP_SHADER_PREP", "0", true);
                else Os.unsetenv("RECOMP_SHADER_PREP");
                Os.unsetenv("VITA_PIPELINE_SEED");
                Os.unsetenv("RECOMP_PIPE_PREDICT_N");
                Os.unsetenv("RECOMP_SHADER_PREDICT_WORKERS");
                int work = proactive ? intensity : shaderMode;
                if (predict) {
                    Os.setenv("VITA_PIPELINE_SEED", "1", true);
                    Os.setenv("RECOMP_PIPE_PREDICT_N", work == 3 ? "5" : work == 1 ? "1" : "3", true);
                    Os.setenv("RECOMP_SHADER_PREDICT_WORKERS", work == 3 ? "2" : "1", true);
                }
                Os.setenv("RECOMP_SHADER_PREBUILD_MS", work == 1 || work == 4 ? "0.5" : work == 3 ? "4" : "2", true);
                Os.setenv("RECOMP_SHADER_PREBUILD_RESERVE", work == 1 || work == 4 ? "3" : work == 3 ? "1" : "2", true);
            } finally {
                if (session == null) owner.close();
            }
        } catch (Exception failure) {
            android.util.Log.w("VitaShaders", "Could not configure private shader storage", failure);
            // Do not silently write to a shared/default filesystem path on lock failure.
            try {
                for (String name : new String[]{"RECOMP_SHADER_CACHE", "RECOMP_VK_PIPELINE_CACHE",
                        "RECOMP_SHADER_RECIPES", "RECOMP_SHADER_LOADER", "RECOMP_SHADER_PREDICT",
                        "RECOMP_PIPE_PREDICT", "RECOMP_SHADER_PREP", "VITANATIVE_PIPELINE_PRECOMPILE",
                        "VITANATIVE_SHADER_REPLAY", "VITANATIVE_PIPELINE_PRELAUNCH_MS"}) Os.setenv(name, "0", true);
                for (String name : new String[]{"VITA_SHADER_ARCHIVE", "VITA_TEXTURES", "VITA_PROFILE", "VITA_PIPELINE_SEED"})
                    Os.unsetenv(name);
            } catch (android.system.ErrnoException ignored) { /* runtime translation remains available */ }
        }
    }

    static String describe(Context context, String title) throws IOException {
        Path dir = folder(context, title);
        long bytes = 0;
        if (Files.isDirectory(dir)) {
            try (var files = Files.walk(dir)) {
                var paths = files.iterator();
                while (paths.hasNext()) {
                    Path path = paths.next();
                    if (Files.isRegularFile(path)) bytes += Files.size(path);
                }
            }
        }
        int count = archiveCount(archive(context, title));
        return context.getString(R.string.shader_cache_summary,
                android.text.format.Formatter.formatFileSize(context, bytes), count);
    }

    static String clearArchive(Context context, String title) throws IOException {
        try (var file = preparationLock(context, title); var lock = file.tryLock()) {
            if (lock == null) throw new IOException("Exit this game before clearing its cache.");
            Path target = archive(context, title);
            if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Unexpected shader archive.");
                Files.delete(target);
            }
            return context.getString(R.string.shader_cache_archive_cleared);
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Exit this game before clearing its cache.", busy);
        }
    }

    /** Only the regenerable decoded texture archive, not imported packs or shaders. */
    static String clearDecodedTextures(Context context, String title) throws IOException {
        try (var file = preparationLock(context,title); var lock = file.tryLock()) {
            if (lock == null) throw new IOException("Exit this game before clearing its texture cache.");
            Path target=folder(context,title).resolve("textures.v1");
            if (Files.exists(target,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target,java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Unexpected decoded texture cache.");
                Files.delete(target);
            }
            return context.getString(R.string.texture_cache_cleared);
        } catch (OverlappingFileLockException busy) { throw new IOException("Exit this game before clearing its texture cache.",busy); }
    }

    static String clear(Context context, String title) throws IOException {
        clearBytes(context, title);
        return "Shader cache cleared";
    }

    static long clearBytes(Context context, String title) throws IOException {
        Path dir = folder(context, title);
        if (!Files.isDirectory(dir.getParent(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0;
        try (var file = channel(dir); var lock = file.tryLock()) {
            if (lock == null) throw new IOException("Exit this game before clearing its cache.");
            return FreeSpaceFiles.clearGraphics(dir);
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Exit this game before clearing its cache.", busy);
        }
    }
}
