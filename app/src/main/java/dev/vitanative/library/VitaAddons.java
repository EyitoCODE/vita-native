package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

/** Stage and prepare add-ons without writing to the linked source. */
final class VitaAddons {
    private static final Pattern NAME = Pattern.compile("[A-Z0-9_]{1,16}");
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private final HostedBuild build;
    private final Context context;
    private final Path installed;

    VitaAddons(Context context, HostedBuild build) {
        this.context = context;
        this.build = build;
        installed = build.fs.resolve("addcont0");
    }

    List<String> installed() throws IOException {
        if (!Files.isDirectory(installed)) return List.of();
        try (var paths = Files.list(installed)) {
            return paths.filter(Files::isDirectory).map(path -> path.getFileName().toString())
                    .filter(name -> NAME.matcher(name).matches()).sorted().collect(Collectors.toList());
        }
    }

    String add(Uri uri) throws IOException {
        return add(uri, LibraryFiles.isTreeSelection(uri));
    }

    String add(Uri uri, boolean directory) throws IOException {
        try (var tools = new AddonTools()) {
            return add(uri, directory, tools);
        }
    }

    String addMissing(List<LibraryFiles.DlcSource> pending) throws IOException {
        var failures = new java.util.ArrayList<String>();
        try (var tools = new AddonTools()) {
            for (var source : pending) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("DLC import interrupted.");
                try { add(source.uri(), source.directory(), tools); }
                catch (IOException | SecurityException failure) {
                    failures.add(source.name() + " · " + failure.getMessage());
                }
            }
        }
        return "Installed " + (pending.size() - failures.size()) + " of " + pending.size()
                + (failures.isEmpty() ? "." : "\n" + String.join("\n", failures));
    }

    // Unpack the Python runtime once per batch. Keep each license scoped to one add-on.
    private final class AddonTools implements java.io.Closeable {
        private Path folder;
        Path directory() throws IOException {
            if (folder == null) {
                Path temp = Files.createTempDirectory(context.getCacheDir().toPath(), "addon-");
                try {
                    new FirmwareStore(context).unpackExtractor(temp);
                    folder = temp;
                } finally {
                    if (folder == null) HostedBuild.remove(temp);
                }
            }
            return folder;
        }
        @Override public void close() throws IOException {
            if (folder != null) HostedBuild.remove(folder);
        }
    }

    private String add(Uri uri, boolean directory, AddonTools tools) throws IOException {
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireBuilt();
            Path destinationFolder = GameDataStorage.addonDirectoryLocked(context, build);
            Path stage = Files.createTempDirectory(destinationFolder, ".dlc-");
            try {
                if (directory) new LibraryFiles(context).copyTree(uri, stage, MAX_BYTES, size -> {});
                else unfold(uri, stage);
                Path metadata = stage.resolve("sce_sys/param.sfo");
                if (!Files.isRegularFile(metadata) || Files.size(metadata) > 128 * 1024) {
                    throw new IOException("Choose DLC containing sce_sys/param.sfo.");
                }
                byte[] sfo = Files.readAllBytes(metadata);
                String name = matchingId(sfo, build.titleId);
                if (name == null) throw new IOException("This add-on does not match " + build.gameName
                        + " (" + build.titleId + ").");
                Path destination = destinationFolder.resolve(name);
                if (Files.exists(destination)) throw new IOException("This add-on is already installed.");
                if (Files.exists(stage.resolve("sce_pfs"))) prepareAddon(stage, sfo, tools);
                Files.deleteIfExists(stage.resolve("sce_sys/package/work.bin"));
                Files.deleteIfExists(stage.resolve("work.bin"));
                Files.deleteIfExists(stage.resolve(LibraryFiles.readSfoString(sfo, "CONTENT_ID") + ".rif"));
                HostedBuild.move(stage, destination);
                new VitaNativeStorage(context).syncAddonsLocked(build);
                return name;
            } finally {
                HostedBuild.remove(stage);
            }
        }
    }

    private void prepareAddon(Path stage, byte[] sfo, AddonTools tools) throws IOException {
        if (!AndroidBuildService.supportsGameLicense(context))
            throw new IOException("Use a license-enabled builder for encrypted DLC.");
        LibraryFiles library = new LibraryFiles(context);
        Uri linked = library.vita3kLicense(sfo, build.titleId);
        Path work = tools.directory();
        Path license = work.resolve("license");
        try {
            if (linked != null) {
                try (var input = library.input(linked)) {
                    byte[] data = StreamReads.read(input, 8193);
                    if (data.length > 8192) throw new IOException("Invalid DLC license size.");
                    Files.write(license, data);
                }
            }
            String runner = context.getApplicationInfo().nativeLibraryDir + "/libvita_python.so";
            ProcessBuilder command = new ProcessBuilder(runner, "-B", "prepare_game.py",
                    stage.toString(), build.titleId, license.toString(), "--addon");
            command.directory(work.toFile()).redirectErrorStream(true).redirectOutput(work.resolve("result").toFile());
            command.environment().put("PYTHONHOME", work.resolve("python").toString());
            command.environment().put("PYTHONPATH", work.resolve("bindings") + ":" + work.resolve("nativ/decrypt"));
            command.environment().put("LD_LIBRARY_PATH", work.resolve("python/lib").toString());
            command.environment().put("TMPDIR", work.toString());
            Process process = command.start();
            try {
                if (!process.waitFor(15, java.util.concurrent.TimeUnit.MINUTES))
                    throw new IOException("DLC preparation timed out. Check available storage.");
                if (process.exitValue() != 0)
                    throw new IOException("Could not open DLC. Check the matching add-on license in the linked license/addcont folder and free space.");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("DLC preparation interrupted.", stopped);
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    try { process.waitFor(); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                }
            }
        } finally {
            Files.deleteIfExists(license);
        }
    }

    static String matchingId(byte[] sfo, String titleId) {
        if (!"ac".equals(LibraryFiles.readSfoString(sfo, "CATEGORY"))) return null;
        var content = Pattern.compile("[A-Z]{2}[0-9]{4}-" + Pattern.quote(titleId) + "_00-([A-Z0-9_]{1,16})")
                .matcher(LibraryFiles.readSfoString(sfo, "CONTENT_ID"));
        return content.matches() ? content.group(1) : null;
    }

    void remove(String name) throws IOException {
        if (!NAME.matcher(name).matches()) throw new IOException("Invalid add-on ID.");
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireBuilt();
            Path removed = Files.createTempDirectory(installed.toRealPath(), ".dlc-remove-");
            try {
                HostedBuild.move(installed.resolve(name), removed.resolve(name));
            } finally {
                HostedBuild.remove(removed);
            }
        }
    }

    private void requireBuilt() throws IOException {
        GameDataStorage.recoverMountsLocked(build);
        GameDataStorage.requireAvailable(build);
        if (!build.ready()) throw new IOException("Build the base game before managing DLC.");
    }

    private void unfold(Uri uri, Path stage) throws IOException {
        var source = context.getContentResolver().openInputStream(uri);
        if (source == null) throw new IOException("Couldn't open the DLC ZIP.");
        try (var zip = new ZipInputStream(source)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int count = 0;
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 16384) throw new IOException("The DLC ZIP contains too many entries.");
                String name = entry.getName();
                boolean directory = entry.isDirectory();
                if (directory) name = name.substring(0, name.length() - 1);
                VitaDump.validatePath(name);
                Path output = stage.resolve(name);
                if (directory) {
                    if (zip.read() != -1) throw new IOException("Invalid directory entry.");
                    Files.createDirectories(output);
                    continue;
                }
                Files.createDirectories(output.getParent());
                try (var sink = Files.newOutputStream(output, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int bytes; (bytes = zip.read(buffer)) != -1; ) {
                        total += bytes;
                        if (total > MAX_BYTES) throw new IOException("The DLC ZIP is too large.");
                        sink.write(buffer, 0, bytes);
                    }
                }
            }
        }
    }
}
