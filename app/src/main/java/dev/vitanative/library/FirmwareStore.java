package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

/** A shared firmware ZIP in app-private storage. Preparation publishes only a fully verified archive. */
final class FirmwareStore {
    private static final Object PREPARATION = new Object();
    private static final long PUP_SIZE = 133_834_240L;
    private static final String PUP_SHA256 = "6ef6dc8da6db026f28647713e473486d770087a605c52a8d751bfca7478386cf";
    // Sony links to this HTTP endpoint. The exact size and pinned SHA-256 authenticate the file before extraction.
    private static final String DOWNLOAD = "http://dus01.psv.update.playstation.net/update/psv/image/"
            + "2022_0209/rel_f2c7b12fe85496ec88a0391b514d6e3b/PSVUPDAT.PUP";
    private static final Map<String, String> OFFICIAL_MODULES = Map.of(
            "libc.suprx", "7f40ec924de586ab54289dbfc9a7438dc7c534fa73b84ab60fc0a499d888b7b0",
            "libfios2.suprx", "9959da2a730a43a19623ff7300732f1110324c3b22e28bf5f6e29362274571f4",
            "libgxm_es4.suprx", "4dc46eec9c098ac04acb08f58f9f742a0ff25c63a0ded5c916bdb55b65f4fb39",
            "libgpu_es4.suprx", "15ad61533808d19697767f958e06caabdd6d780f0428a01e259a62fe15786628");
    private final Context context;
    private final Path archive;

    FirmwareStore(Context context) {
        this.context = context.getApplicationContext();
        archive = context.getFilesDir().toPath().resolve("firmware-3.74.zip");
    }

    boolean ready() { return Files.isRegularFile(archive); }

    FirmwareArchive read() throws IOException {
        try (var input = Files.newInputStream(archive)) {
            return FirmwareArchive.readZip(input);
        }
    }

    void select(Uri file) throws Exception {
        synchronized (PREPARATION) {
            try (var input = open(file)) {
                accept(input);
            }
        }
    }

    void download() throws Exception {
        synchronized (PREPARATION) {
            if (!AndroidBuildService.supportsPup(context)) throw new IOException("This build needs a firmware ZIP.");
            var connection = (HttpURLConnection) new URL(DOWNLOAD).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20_000);
            connection.setReadTimeout(30_000);
            try {
                if (connection.getResponseCode() != 200) {
                    throw new IOException("PlayStation’s firmware download failed. Try again or select a downloaded PUP.");
                }
                try (var input = connection.getInputStream()) {
                    unpackPup(input);
                }
            } finally {
                connection.disconnect();
            }
        }
    }

    void importLinked(LibraryFiles files, LibraryFiles.Vita3kSource source) throws Exception {
        synchronized (PREPARATION) {
            if (ready() || source == null) return;
            try {
                var modules = files.vita3kFirmwareModules(source);
                if (OFFICIAL_MODULES.keySet().stream().allMatch(name -> modules.containsKey(name + ".elf"))) {
                    store(FirmwareArchive.fromModules(name -> files.input(modules.get(name))));
                    return;
                }
                if (AndroidBuildService.supportsPup(context) && modules.keySet().containsAll(OFFICIAL_MODULES.keySet())) {
                    unpackModules(files, modules);
                    return;
                }
            } catch (IOException incompatible) {
                if (source.firmware() == null) throw incompatible;
            }
            if (source.firmware() != null) {
                try (var input = open(source.firmware())) {
                    accept(input);
                }
            }
        }
    }

    private void accept(BufferedInputStream input) throws Exception {
        if (FirmwareArchive.isPup(input)) {
            if (!AndroidBuildService.supportsPup(context)) throw new IOException(FirmwareArchive.PUP_MESSAGE);
            unpackPup(input);
        } else {
            store(FirmwareArchive.readZip(input));
        }
    }

    private BufferedInputStream open(Uri file) throws IOException {
        InputStream stream = context.getContentResolver().openInputStream(file);
        if (stream == null) throw new IOException("Android could not open the selected firmware.");
        return new BufferedInputStream(stream);
    }

    private void store(FirmwareArchive firmware) throws IOException {
        Path temp = Files.createTempFile(archive.getParent(), ".firmware-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temp)) {
                firmware.writeZip(output);
            }
            Files.move(temp, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            new VitaNativeStorage(context).syncFirmware(archive);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void unpackModules(LibraryFiles files, Map<String, Uri> modules) throws Exception {
        Path work = Files.createTempDirectory(context.getCacheDir().toPath(), "vita-firmware-");
        try {
            Path inputs = Files.createDirectory(work.resolve("modules-in"));
            for (var spec : OFFICIAL_MODULES.entrySet()) {
                try (var input = files.input(modules.get(spec.getKey()))) {
                    byte[] data = StreamReads.read(input, 2 * 1024 * 1024 + 1);
                    var digest = MessageDigest.getInstance("SHA-256").digest(data);
                    if (!spec.getValue().equals(hex(digest))) {
                        throw new IOException("Linked firmware differs from PS Vita 3.74. Download the official update.");
                    }
                    Files.write(inputs.resolve(spec.getKey()), data);
                }
            }
            prepareArchive(work, inputs);
        } finally {
            HostedBuild.remove(work);
        }
    }

    private void unpackPup(InputStream input) throws Exception {
        if (context.getCacheDir().getUsableSpace() < 550L * 1024 * 1024) {
            throw new IOException("Free at least 550 MB of internal storage to prepare firmware.");
        }
        Path work = Files.createTempDirectory(context.getCacheDir().toPath(), "vita-firmware-");
        try {
            Path pup = work.resolve("PSVUPDAT.PUP");
            copyVerifiedPup(input, pup);
            prepareArchive(work, pup);
        } finally {
            HostedBuild.remove(work);
        }
    }

    private void prepareArchive(Path work, Path input) throws Exception {
        Path output = Files.createDirectory(work.resolve("modules"));
        unpackExtractor(work);
        Path runner = new java.io.File(context.getApplicationInfo().nativeLibraryDir, "libvita_python.so").toPath();
        ProcessBuilder command = new ProcessBuilder("/system/bin/sh", work.resolve("extract_firmware.sh").toString(),
                runner.toString(), work.toString(), input.toString(), output.toString(), work.resolve("unpacked").toString());
        command.directory(work.toFile()).redirectErrorStream(true).redirectOutput(work.resolve("extract.log").toFile());
        command.environment().put("PYTHONHOME", work.resolve("python").toString());
        command.environment().put("PYTHONPATH", work.resolve("bindings").toString());
        command.environment().put("LD_LIBRARY_PATH", work.resolve("python/lib").toString());
        command.environment().put("TMPDIR", work.toString());
        Process process = command.start();
        try {
            if (!process.waitFor(3, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new IOException("Could not prepare the PS Vita firmware. Try a verified firmware ZIP.");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor();
            }
        }
        store(FirmwareArchive.fromExtracted(output));
    }

    void unpackExtractor(Path work) throws IOException {
        try (var zip = new ZipInputStream(context.getAssets().open("builder.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if ("extractor-end.txt".equals(name)) break;
                if (!(name.startsWith("python/lib/") || name.startsWith("bindings/Crypto/")
                        || name.startsWith("nativ/decrypt/vitadecrypt/") || name.equals("extract_firmware.sh")
                        || name.equals("prepare_game.py"))) continue;
                Path file = work.resolve(name).normalize();
                if (!file.startsWith(work)) throw new IOException("Invalid firmware toolkit.");
                if (entry.isDirectory()) continue;
                Files.createDirectories(file.getParent());
                Files.copy(zip, file);
            }
        }
    }

    private static void copyVerifiedPup(InputStream input, Path path) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        long total = 0;
        String error = "Choose the full official PS Vita 3.74 system update (PSVUPDAT.PUP).";
        try (var output = Files.newOutputStream(path)) {
            byte[] buffer = new byte[128 * 1024];
            for (int count; (count = input.read(buffer)) != -1; ) {
                total += count;
                if (total > PUP_SIZE) throw new IOException(error);
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
        }
        if (total != PUP_SIZE || !PUP_SHA256.equals(hex(digest.digest()))) throw new IOException(error);
    }

    private static String hex(byte[] digest) {
        return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, digest));
    }
}
