package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Constructs a child process for the app's prepared-only compiler assets. Does not start it. */
final class PreparedCompilerCommand {
    private PreparedCompilerCommand() {}

    static void enableCache(ProcessBuilder builder, Path cache, String title) throws IOException {
        if (!PreparedPlay.validTitle(title)) throw new IOException("Unknown compiler cache owner.");
        Path root = cache.resolve(FreeSpaceFiles.PREPARED_OBJECTS).resolve(title);
        Path lock = cache.resolve(FreeSpaceFiles.OBJECT_LOCK);
        if (!GameRemoval.localPath(cache, root) || !GameRemoval.localPath(cache, lock))
            throw new IOException("Unsafe compiler cache path.");
        // The pinned compiler checks object digests and holds a shared POSIX lock.
        // Cleanup takes the same lock exclusively, including after a Java process exit.
        builder.environment().put("VITA_OBJECT_CACHE", root.toString());
        builder.environment().put("VITA_OBJECT_CACHE_LOCK", lock.toString());
    }

    static ProcessBuilder create(Path nativeLibraries, Path toolkit, Path work, Path... args)
            throws IOException {
        if (args.length < 3 || !nativeLibraries.resolve("libvita_python.so").equals(args[0])
                || !work.resolve("compile_guest.py").equals(args[1])
                || !"--prepared".equals(args[2].toString())) {
            throw new IOException("Invalid prepared compiler command.");
        }
        var words = new ArrayList<>(List.of("/system/bin/setsid", "/system/bin/sh", "-c",
                "printf 'VITA_GROUP %s\\n' \"$$\"; IFS= read -r permit && [ \"$permit\" = start ] && exec \"$@\"",
                "vita-build", args[0].toString(), "-B", "-u"));
        for (int i = 1; i < args.length; i++) words.add(args[i].toString());

        var builder = new ProcessBuilder(words).directory(work.toFile()).redirectErrorStream(true);
        var env = builder.environment();
        env.put("PYTHONHOME", toolkit.resolve("python").toString());
        env.put("PYTHONPATH", toolkit.resolve("bindings").toString());
        env.put("PYTHONUNBUFFERED", "1");
        env.put("LD_LIBRARY_PATH", toolkit.resolve("python/lib").toString());
        env.put("ZIG_LIB_DIR", toolkit.resolve("zig-lib").toString());
        env.put("ZIG_GLOBAL_CACHE_DIR", work.resolve("zig-cache").toString());
        env.put("ZIG_LOCAL_CACHE_DIR", work.resolve("zig-local").toString());
        env.put("TMPDIR", work.toString());
        env.put("VITA_BUILD_PAUSE_FILE", work.resolve("user-paused").toString());
        for (String key : List.of("VITA_OBJECT_CACHE", "VITA_OBJECT_CACHE_LOCK",
                "VITA_QA_WORKER_CAP", "VITA_QA_COLD_PROFILE", "VITA_QA_PEAK_MEMORY")) env.remove(key);
        return builder;
    }
}
