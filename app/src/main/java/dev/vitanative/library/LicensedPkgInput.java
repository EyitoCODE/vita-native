package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Locale;
import java.util.zip.ZipInputStream;

/** Local RC opt-in adapter for the existing licensed installer; installs only from local documents. */
final class LicensedPkgInput {
    static final String ASSET = "pkg-installer.zip";
    static final long MAX_PACKAGE_BYTES = 8L << 30;
    private static final long RESERVE = 512L << 20;
    private LicensedPkgInput() {}
    static boolean available(Context context) {
        try (var input = context.getAssets().open(ASSET)) {
            return input.read() != -1 && PreparedBuildRequest.available(context)
                    && FirmwareStore.supportsPreparedPup(context);
        } catch (IOException absent) { return false; }
    }
    static boolean allowed(String name) {
        if (!name.matches("[A-Za-z0-9_.+/-]+") || name.startsWith("/")) return false;
        for (String part : name.split("/"))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return name.matches("prepare_game[.](py|sh)|pycryptodome-license[.]txt"
                + "|(python/lib|bindings/Crypto)/.+"
                + "|nativ/decrypt/vitadecrypt/(?:__init__|sfo|keys|sce_self|rif|pkg|pfs|pfs_streaming)[.]py");
    }
    private static void copy(Context context, Uri uri, Path out, long limit,
                             PreparedBuildRequest.Checkpoint check) throws IOException {
        try (var fd = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (fd == null || fd.getLength() > limit) throw new IOException("Selected document is unavailable or too large.");
            try (var in = fd.createInputStream(); var dest = Files.newOutputStream(out, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                byte[] buffer = new byte[65536];
                long count = 0;
                for (int n; (n = in.read(buffer)) != -1;) {
                    check.check();
                    if (n == 0 || (count += n) > limit || out.toFile().getUsableSpace() < RESERVE)
                        throw new IOException("Selected document exceeds the staging budget.");
                    dest.write(buffer, 0, n);
                }
                if (count == 0) throw new IOException("Selected document is empty.");
                PlainGameInput.requireLength(fd.getLength(), count);
            }
        }
    }
    private static void unpack(Context context, Path root, PreparedBuildRequest.Checkpoint check) throws IOException {
        long remaining = 128L << 20;
        int count = 0;
        var seen = new HashSet<String>();
        try (var zip = new ZipInputStream(context.getAssets().open(ASSET))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                check.check();
                if (++count > 16000 || entry.isDirectory() || !allowed(entry.getName())
                        || !seen.add(entry.getName().toLowerCase(Locale.ROOT)))
                    throw new IOException("Unreviewed PKG installer entry.");
                Path target = root.resolve(entry.getName());
                Files.createDirectories(target.getParent());
                try (var out = Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = zip.read(buffer)) != -1;) {
                        check.check();
                        if (n == 0 || (remaining -= n) < 0) throw new IOException("PKG installer exceeds size limit.");
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
    }
    static PlainGameInput.Staged stage(Context context, PreparedBuildRequest request, Path work, Path bin,
                                       PreparedBuildWorker.Host host) throws Exception {
        host.packageInputPhase(PkgInstallerDiagnostics.Phase.BUDGET);
        if (!available(context)) throw new IOException("This build lacks the licensed PKG installer.");
        long reported = PlainGameInput.reportedSize(context.getContentResolver(), request.main());
        long needed = PlainGameInput.pkgSizes(reported).internalPlan(request.shaderMode(), false);
        if (work.toFile().getUsableSpace() < needed)
            throw new BuildWorkspaceFiles.Full("Free internal storage for PKG extraction and compilation.", needed);
        Path tools = Files.createDirectory(work.resolve("installer"));
        Path archive = work.resolve("input.pkg"), license = work.resolve("input-license");
        Path app0 = Files.createDirectory(work.resolve("game-input"));
        Path log = work.resolve("installer.log");
        PlainGameInput.Staged staged;
        boolean stagedReady = false;
        try {
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.COPY_PACKAGE);
            host.progress(PreparedBuildWorker.Step.INPUT, "Copying selected PKG and license", -1);
            copy(context, request.main(), archive, MAX_PACKAGE_BYTES, host::checkCancelled);
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.COPY_LICENSE);
            copy(context, request.modules().get(0), license, 8192, host::checkCancelled);
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.PACKAGE_HEADER);
            try (var input = Files.newInputStream(archive)) {
                if (!java.util.Arrays.equals(StreamReads.read(input, 4), new byte[]{127, 'P', 'K', 'G'}))
                    throw new IOException("Choose a Vita PKG file.");
            }
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.TOOLKIT);
            unpack(context, tools, host::checkCancelled);
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.BUDGET);
            long budget = Math.min(MAX_PACKAGE_BYTES, work.toFile().getUsableSpace() - RESERVE);
            if (budget <= 0) throw new IOException("Free internal storage for the extracted package.");
            Path python = bin.resolve("libvita_python.so"), title = Paths.get(request.title());
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.EXTRACT);
            host.progress(PreparedBuildWorker.Step.INPUT, "Extracting selected PKG", -1);
            host.runPackageInstaller(PkgInstallerDiagnostics.Phase.EXTRACT, tools, work, log, python, tools, app0, title, archive, Paths.get(Long.toString(budget)));
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.CLEANUP);
            Files.delete(archive);
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.LICENSE_PREPARATION);
            host.progress(PreparedBuildWorker.Step.INPUT, "Checking matching license and preparing game files", -1);
            host.runPackageInstaller(PkgInstallerDiagnostics.Phase.LICENSE_PREPARATION, tools, work, log, python, tools, app0, title, license);
            host.packageInputPhase(PkgInstallerDiagnostics.Phase.OUTPUT);
            Path sidecar = app0.resolve("eboot.bin.elf");
            if (Files.isRegularFile(sidecar, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                PreparedBuildRequest.validateStagedElf(sidecar);
                Files.deleteIfExists(app0.resolve("eboot.bin"));
            }
            host.checkCancelled();
            staged = PlainGameInput.validateCopied(app0, work, request.title(), request.version());
            stagedReady = true;
        } finally {
            if (stagedReady) host.packageInputPhase(PkgInstallerDiagnostics.Phase.CLEANUP);
            Files.deleteIfExists(archive);
            Files.deleteIfExists(license);
            BuildWorkspaceFiles.remove(tools);
        }
        host.packageInputPhase(null);
        return staged;
    }
}
