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

/** Stages decrypted add-on data before moving it into a hosted game's add-on directory. */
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
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireBuilt();
            Path destinationFolder = GameDataStorage.addonDirectoryLocked(context, build);
            Path stage = Files.createTempDirectory(destinationFolder, ".dlc-");
            try {
                if (directory) new LibraryFiles(context).copyTree(uri, stage, MAX_BYTES, size -> {});
                else unfold(uri, stage);
                Path metadata = stage.resolve("sce_sys/param.sfo");
                if (!Files.isRegularFile(metadata) || Files.size(metadata) > 128 * 1024) {
                    throw new IOException("Choose decrypted DLC containing sce_sys/param.sfo.");
                }
                byte[] sfo = Files.readAllBytes(metadata);
                String name = matchingId(sfo, build.titleId);
                if (name == null) throw new IOException("This add-on does not match " + build.gameName
                        + " (" + build.titleId + ").");
                Path destination = destinationFolder.resolve(name);
                if (Files.exists(destination)) throw new IOException("This add-on is already installed.");
                HostedBuild.move(stage, destination);
                new VitaNativeStorage(context).syncAddonsLocked(build);
                return name;
            } finally {
                HostedBuild.remove(stage);
            }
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
