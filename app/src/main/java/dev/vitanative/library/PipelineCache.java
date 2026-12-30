package dev.vitanative.library;

import android.content.Context;
import android.system.Os;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Separate binary driver cache from portable SPIR-V and learned pipeline recipes. */
final class PipelineCache {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;
    private static final long MAX_PAYLOAD = 512L << 20;
    private static final String FILE = "vk-(?:[A-Za-z0-9_-]{43}|v2-[a-f0-9]{64})\\.bin(?:\\.tmp)?";
    private static final String RECIPE = "[A-Za-z0-9_-]{43}";
    private PipelineCache() {}

    private static boolean marker(Context context, String path, String value) {
        try (var in = context.getAssets().open(path)) {
            byte[] bytes = StreamReads.read(in, 128);
            return value.equals(new String(bytes, StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    static boolean binaryAvailable(Context c) {
        return marker(c, "nativ/vulkan-pipeline-cache-v1.txt", "VITANATIVE_VK_PIPELINE_CACHE_V1");
    }
    static boolean prelaunchAvailable(Context c) {
        return marker(c, "nativ/pipeline-prelaunch-v1.txt", "VITANATIVE_PIPELINE_PRELAUNCH_V1");
    }

    /** Called after prepareDriver: system fallback and verified custom revisions
     * get distinct stable keys; an untracked legacy custom loader gets no cache. */
    static String driverIdentity(android.app.Activity activity) {
        if (!"1".equals(Os.getenv("NATIV_CUSTOM_VULKAN"))) return "system";
        String revision = activity.getIntent().getStringExtra(DriverLaunchRecovery.REVISION);
        return DriverLaunchRecovery.validRevision(revision) ? "custom:" + revision : null;
    }

    static Path path(Context context, Path folder, String driver) throws Exception {
        if (!binaryAvailable(context) || driver == null || !Files.isDirectory(folder, NO_LINK)
                || !Files.isDirectory(folder.getParent(), NO_LINK)) return null;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                ("vk-cache-v2\n" + android.os.Build.FINGERPRINT + "\n" + driver).getBytes(StandardCharsets.UTF_8));
        var name = new StringBuilder("vk-v2-");
        for (byte b : digest) name.append(String.format(Locale.ROOT, "%02x", b & 255));
        Path file = folder.resolve(name + ".bin"), tmp = file.resolveSibling(file.getFileName() + ".tmp");
        // Never allow the native cache's atomic write to follow a link or directory.
        for (Path p : List.of(file, tmp)) {
            if (Files.exists(p, NO_LINK) && !Files.isRegularFile(p, NO_LINK)) return null;
        }
        return file;
    }

    /** Structural check only. The patched SDL loader must verify the full FNV
     * payload, device/vendor, driverVersion and pipelineCacheUUID before Vulkan. */
    static boolean headerValid(Path path) {
        try {
            if (!Files.isRegularFile(path, NO_LINK) || Files.size(path) < 72
                    || Files.size(path) > MAX_PAYLOAD + 40) return false;
            byte[] raw;
            try (var in = Files.newInputStream(path, NO_LINK)) { raw = StreamReads.read(in, 72); }
            if (raw.length != 72 || !"NATIVPC1".equals(new String(raw, 0, 8, StandardCharsets.US_ASCII))) return false;
            ByteBuffer h = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            long size = h.getLong(24), innerSize = Integer.toUnsignedLong(h.getInt(40));
            return h.getInt(20) == 0 && size >= 32 && size <= MAX_PAYLOAD
                    && size + 40 == Files.size(path) && innerSize >= 32 && innerSize <= size
                    && h.getInt(44) == 1 && h.getInt(48) == h.getInt(8) && h.getInt(52) == h.getInt(12);
        } catch (IOException | SecurityException unavailable) { return false; }
    }

    private static Path root(Context c, String title) throws IOException {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid game ID.");
        return c.getCacheDir().toPath().resolve("vita-shaders").resolve(title);
    }
    private static List<Path> files(Context c, String title) throws IOException {
        Path dir = root(c, title);
        var out = new ArrayList<Path>();
        if (Files.notExists(dir, NO_LINK)) return out;
        if (!Files.isDirectory(dir, NO_LINK)) throw new IOException("Unexpected cache directory.");
        int count = 0;
        try (var list = Files.newDirectoryStream(dir)) {
            for (Path item : list) {
                if (++count > 4096) throw new IOException("Pipeline cache listing exceeds safety limit.");
                String name = item.getFileName().toString();
                if (name.matches(FILE) && Files.isRegularFile(item, NO_LINK)) out.add(item);
                if (name.matches(RECIPE) && Files.isDirectory(item, NO_LINK)) {
                    for (String leaf : List.of("vulkan_pipelines.bin", "vulkan_pipelines.bin.tmp")) {
                        Path old = item.resolve(leaf);
                        if (Files.isRegularFile(old, NO_LINK)) out.add(old);
                    }
                }
            }
        }
        return out;
    }

    static String describe(Context c, String title) throws IOException {
        var files = files(c, title);
        long bytes = 0; int readable = 0;
        for (Path f : files) {
            try {
                bytes += Files.size(f);
                if (!f.getFileName().toString().endsWith(".tmp") && headerValid(f)) readable++;
            } catch (IOException unavailable) { /* current renderer may be replacing it */ }
        }
        return c.getString(binaryAvailable(c) ? R.string.pipeline_cache_supported : R.string.pipeline_cache_missing)
                + "\n\n" + c.getString(R.string.pipeline_cache_summary, files.size(),
                    android.text.format.Formatter.formatFileSize(c, bytes), readable);
    }

    static String clear(Context c, String title) throws IOException {
        try (var owner = ShaderCache.preparationLock(c, title); var lock = owner.tryLock()) {
            if (lock == null) throw new IOException("Exit this game before clearing its pipeline caches.");
            var targets = files(c, title);
            int removed = 0;
            for (Path f : targets)
                if (Files.isRegularFile(f, NO_LINK) && Files.deleteIfExists(f)) removed++;
            return c.getString(R.string.pipeline_cache_cleared, removed);
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            throw new IOException("Exit this game before clearing its pipeline caches.", busy);
        }
    }
}
