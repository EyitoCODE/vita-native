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

    // Portable SPIR-V belongs to the translator version. Vulkan pipelines stay driver-specific.
    private static Path archive(Context context, String title) throws IOException {
        try {
            long installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return folder(context, title).resolve("spirv-" + installed + ".bin");
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            throw new IOException("Cannot identify shader translator version", missing);
        }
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
                Files.createDirectories(destination.getParent());
                Files.move(staged, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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
            String identity = android.os.Build.FINGERPRINT + "\n"
                    + activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).getLongVersionCode()
                    + "\n" + intent.getStringExtra("vita_cache_version")
                    + "\n" + intent.getStringExtra("vita_cache_driver");
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(identity.getBytes(StandardCharsets.UTF_8));
            Path stamp = activity.getFilesDir().toPath().resolve("games").resolve(title).resolve("fs/app0.id");
            if (Files.isRegularFile(stamp)) digest.update(Files.readAllBytes(stamp));
            String key = android.util.Base64.encodeToString(digest.digest(),
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            FileChannel owner = channel(dir);
            try {
                session = owner.tryLock();
                if (session == null) throw new IOException("Cache already in use");
                String path = Files.createDirectories(dir.resolve(key)).toString();
                Os.setenv("VITA_PROFILE", profile(activity, title).toString(), true);
                Os.setenv("VITA_TEXTURES", dir.resolve("textures.v1").toString(), true);
                int dynamic = intent.getIntExtra("vita_dynamic_scale", 1);
                if (dynamic == 2 || dynamic == 3)
                    Os.setenv("VITA_DYNAMIC_FPS", dynamic == 2 ? "30" : "60", true);
                if (intent.getIntExtra("vita_cpu_hint", 1) == 2 && GraphicsPolicy.qualcomm())
                    Os.setenv("VITA_BIG_CORES", "1", true);
                Os.setenv("VITA_SHADER_ARCHIVE", archive(activity, title).toString(), true);
                Os.setenv("RECOMP_SHADER_CACHE", path, true);
                // SDL validates the device UUID and driver before loading. Keep
                // driver binaries across app upgrades, isolate translator recipes.
                String driver = android.os.Build.FINGERPRINT + "\n" + intent.getStringExtra("vita_cache_driver");
                String vkKey = android.util.Base64.encodeToString(digest.digest(driver.getBytes(StandardCharsets.UTF_8)),
                        android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
                Path vk = dir.resolve("vk-" + vkKey + ".bin");
                Path legacy = dir.resolve(key).resolve("vulkan_pipelines.bin");
                if (!Files.exists(vk) && Files.isRegularFile(legacy)) {
                    try { Files.move(legacy, vk, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
                    catch (IOException unavailable) { vk = legacy; }
                }
                Os.setenv("RECOMP_VK_PIPELINE_CACHE", intent.getIntExtra("vita_pipelines", 2) != 1 ? vk.toString() : "0", true);
                int mode = intent.getIntExtra("vita_warmup", 2);
                int pipelines = intent.getIntExtra("vita_pipelines", 2);
                boolean predict = pipelines == 3;
                Os.setenv("RECOMP_SHADER_RECIPES", pipelines == 1 ? "0" : "1", true);
                Os.setenv("RECOMP_SHADER_LOADER", pipelines == 1 ? "0" : "1", true);
                Os.setenv("RECOMP_PIPE_PREDICT", predict ? "1" : "0", true);
                Os.setenv("RECOMP_SHADER_PREDICT", predict ? "1" : "0", true);
                if (predict) {
                    Os.setenv("VITA_PIPELINE_SEED", "1", true);
                    Os.setenv("RECOMP_PIPE_PREDICT_N", mode == 3 ? "5" : mode == 1 ? "1" : "3", true);
                    Os.setenv("RECOMP_SHADER_PREDICT_WORKERS", mode == 3 ? "2" : "1", true);
                }
                Os.setenv("RECOMP_SHADER_PREBUILD_MS", mode == 1 ? "0.5" : mode == 3 ? "4" : "2", true);
                Os.setenv("RECOMP_SHADER_PREBUILD_RESERVE", mode == 1 ? "3" : mode == 3 ? "1" : "2", true);
            } finally {
                if (session == null) owner.close();
            }
        } catch (Exception failure) {
            android.util.Log.w("VitaShaders", "Could not configure private shader storage", failure);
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
        return android.text.format.Formatter.formatFileSize(context, bytes)
                + " across all driver and game versions. Clearing removes precompiled shaders, textures, training data, recipes and pipelines. "
                + "Rebuild to recreate precompiled assets. Saves are unaffected.";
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
