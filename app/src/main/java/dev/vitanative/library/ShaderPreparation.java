package dev.vitanative.library;

import android.content.Context;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Optional read-only translation of a reviewed installed title, in an isolated child. */
final class ShaderPreparation {
    static final String SCRIPT = "precompile_shaders.py";
    private ShaderPreparation() {}
    static int buildMode(Context context, String title) {
        var prefs = new UserProfiles(context).settings();
        var values = prefs.getAll();
        Object raw = values.get("game." + title + ".shader_build");
        if (!(raw instanceof Integer n) || n < 1 || n > 3) raw = values.get("shader_build");
        return raw instanceof Integer n && n >= 1 && n <= 3 ? n : 2;
    }
    static boolean available(Context context) {
        if (!PreparedBuildRequest.available(context)) return false;
        try (var in = context.getAssets().open("build/" + SCRIPT)) { return in.read() != -1; }
        catch (IOException absent) { return false; }
    }
    static Path copyScript(Context context, Path work) throws IOException {
        Path tool = work.resolve(SCRIPT);
        try (var input = context.getAssets().open("build/" + SCRIPT)) { Files.copy(input, tool); }
        return tool;
    }
    static String prepare(Context context, String title, String version, String profile, int mode) throws Exception {
        if (!HostedBuild.validTitle(title) || !PreparedPlay.validVersion(version) || (mode != 2 && mode != 3))
            throw new IOException("Invalid shader preparation request.");
        if (!available(context)) throw new IOException("The optional shader translator is unavailable.");
        var build = new HostedBuild(context, title, null, version);
        if (!build.ready() || AndroidBuildService.building(title)) throw new IOException("Finish the game build first.");
        try (var titleLock = new HostedSaves(context.getFilesDir(), title, profile).openShaderPreparationSession();
             var owner = ShaderCache.preparationLock(context, title); var cacheLock = owner.tryLock()) {
            if (cacheLock == null) throw new IOException("Exit this game before preparing shaders.");
            if (!build.ready()) throw new IOException("The selected game build changed.");
            var edition = build.preparedEdition();
            if (edition != null && !version.equals(edition.version())) throw new IOException("The game edition changed.");
            GameDataStorage.requireAvailable(build);
            Path app0 = build.fs.resolve("app0");
            Path sfo = app0.resolve("sce_sys/param.sfo");
            if (!Files.isDirectory(app0) || !Files.isRegularFile(sfo, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("This build has no installed game files to scan.");
            try (var input = Files.newInputStream(sfo, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                byte[] metadata = StreamReads.read(input, 65537);
                if (metadata.length > 65536 || !title.equals(LibraryFiles.readSfoTitleId(metadata))
                        || !version.equals(LibraryFiles.readSfoString(metadata, "APP_VER")))
                    throw new IOException("Installed title or edition does not match the reviewed game.");
            }
            if (context.getFilesDir().getUsableSpace() < 512L * 1024 * 1024)
                throw new IOException("Free at least 512 MB of internal storage for shader preparation.");
            var memory = new android.app.ActivityManager.MemoryInfo();
            context.getSystemService(android.app.ActivityManager.class).getMemoryInfo(memory);
            if (memory.lowMemory) throw new IOException("Close other apps before preparing shaders.");
            Path work = Files.createTempDirectory(context.getFilesDir().toPath(), ".shader-prepare-");
            Process child = null;
            try {
                Path toolkit = Files.createDirectory(work.resolve("toolkit"));
                PreparedBuildRequest.unpack(context, toolkit, () -> {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Preparation interrupted.");
                });
                Path tool = copyScript(context, work);
                Path nativeDir = java.nio.file.Paths.get(context.getApplicationInfo().nativeLibraryDir);
                Path archive = work.resolve("shaders.bin");
                var command = new ProcessBuilder(nativeDir.resolve("libvita_python.so").toString(), "-B", "-u",
                        tool.toString(), nativeDir.resolve("libmain.so").toString(), app0.toString(),
                        archive.toString(), mode == 3 ? "maximum" : "balanced", "--shaders-only");
                command.directory(work.toFile()).redirectErrorStream(true).redirectOutput(new java.io.File("/dev/null"));
                command.environment().put("PYTHONHOME", toolkit.resolve("python").toString());
                command.environment().put("PYTHONPATH", toolkit.resolve("bindings").toString());
                command.environment().put("LD_LIBRARY_PATH", nativeDir + ":" + toolkit.resolve("python/lib"));
                command.environment().put("TMPDIR", work.toString());
                child = command.start();
                if (!child.waitFor(mode == 3 ? 330 : 90, TimeUnit.SECONDS))
                    throw new IOException("Shader preparation timed out. Existing cache kept.");
                if (child.exitValue() != 0) throw new IOException("Shader translation was unavailable. Existing cache kept.");
                int count = ShaderCache.archiveCount(archive);
                if (count == 0) return context.getString(R.string.shader_prepare_none);
                if (!ShaderCache.publishArchiveLocked(context, title, archive))
                    throw new IOException("Could not publish the shader archive. Existing cache kept.");
                return context.getString(R.string.shader_prepare_done, count);
            } finally {
                if (child != null && child.isAlive()) {
                    child.destroyForcibly();
                    try { child.waitFor(10, TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
                // Only delete the uniquely created scratch after its child has stopped.
                if (child == null || !child.isAlive()) {
                    try { BuildWorkspaceFiles.remove(work); }
                    catch (IOException cleanup) { android.util.Log.w("VitaShaders", "Shader scratch cleanup deferred"); }
                }
            }
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            throw new IOException("Exit this game before preparing shaders.");
        }
    }
}
