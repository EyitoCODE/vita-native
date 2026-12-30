package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

/** Stage and prepare add-ons without writing to the linked source. */
final class VitaAddons {
    private static final LinkOption NO_FOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private final HostedBuild build;
    private final Context context;

    VitaAddons(Context context, HostedBuild build) {
        this.context = context;
        this.build = build;
    }

    List<AddonState.Slot> inventory() throws IOException {
        return AddonState.inventory(
                GameDataStorage.readAddonDirectory(build, GameDataStorage.ENABLED_ADDONS),
                GameDataStorage.readAddonDirectory(build, GameDataStorage.DISABLED_ADDONS));
    }

    // Disabled, conflicting and unavailable IDs are still installed references.
    // Never offer to import a second copy just because an add-on is disabled.
    List<String> installed() throws IOException {
        return inventory().stream().map(AddonState.Slot::id).collect(Collectors.toList());
    }

    record Detail(String id, AddonState.State state, String name, String description, String version,
                  long bytes, String compatibility, boolean canEnable, boolean artworkAvailable) {}
    record BulkResult(int changed, List<String> skipped) {}

    List<Detail> details() throws IOException {
        try (var lock = new HostedSaves(context.getFilesDir(), build.titleId).openTrophyImportSession()) {
            GameDataStorage.requireAvailable(build);
            var details = new java.util.ArrayList<Detail>();
            var live = GameUpdateReview.installed(build.root, build.titleId, build.hasData());
            String baseVersion = live.revision() == null || live.revision().version().isEmpty()
                    ? "not reported" : live.revision().version();
            for (AddonState.Slot slot : inventory()) {
                if (!slot.usable()) {
                    String warning = slot.state() == AddonState.State.CONFLICT
                            ? "Enabled and disabled copies both exist. Both were preserved; automatic changes are blocked."
                            : "The add-on path is unavailable or is not a regular directory.";
                    details.add(new Detail(slot.id(), slot.state(), slot.id(), "", "",
                            BuildStorageReview.UNKNOWN, warning, false, false));
                    continue;
                }
                try {
                    Path addon = slot.directory();
                    Metadata metadata = null;
                    byte[] sfo = readSfo(addon);
                    if (sfo != null) metadata = metadata(sfo);
                    String name = text(sfo, "TITLE", 120);
                    if (name.isEmpty()) name = text(sfo, "STITLE", 120);
                    String description = text(sfo, "DESCRIPTION", 600);
                    if (description.isEmpty()) description = text(sfo, "DESC", 600);
                    boolean compatible = metadata != null && build.titleId.equals(metadata.title())
                            && slot.id().equals(metadata.id());
                    String warning = metadata == null ? "Missing or invalid add-on metadata; compatibility unverified."
                            : !compatible ? "Wrong title/region or add-on ID; enabling is blocked."
                            : "Exact title/region match. Add-on revision reported where available; minimum base revision "
                                + "and gameplay compatibility are not verified. Installed base revision: " + baseVersion + ".";
                    long bytes = BuildStorageReview.measureTree(addon, 32768);
                    details.add(new Detail(slot.id(), slot.state(), name.isEmpty() ? slot.id() : name,
                            description, metadata == null ? "" : metadata.version(), bytes,
                            warning, compatible, safeInfoFile(addon, "icon0.png", 1024 * 1024) != null));
                } catch (IOException | RuntimeException unavailable) {
                    details.add(new Detail(slot.id(), slot.state(), slot.id(), "", "",
                            BuildStorageReview.UNKNOWN, "Add-on metadata or files unavailable; enabling is blocked.",
                            false, false));
                }
            }
            return List.copyOf(details);
        }
    }

    // Read small, local metadata/artwork only. No links, downloads or raw document URIs.
    private static Path safeInfoFile(Path addon, String name, long limit) throws IOException {
        Path folder = addon.resolve("sce_sys");
        if (!Files.isDirectory(folder, NO_FOLLOW)) return null;
        Path file = folder.resolve(name);
        if (!Files.isRegularFile(file, NO_FOLLOW) || Files.size(file) > limit) return null;
        return file;
    }

    private static byte[] readSfo(Path addon) throws IOException {
        Path file = safeInfoFile(addon, "param.sfo", 128 * 1024);
        if (file == null) return null;
        try (var input = Files.newInputStream(file, NO_FOLLOW)) {
            byte[] bytes = StreamReads.read(input, 128 * 1024 + 1);
            return bytes.length <= 128 * 1024 ? bytes : null;
        }
    }

    private static String text(byte[] sfo, String field, int limit) {
        if (sfo == null) return "";
        String value = LibraryFiles.readSfoString(sfo, field)
                .replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        return value.codePointCount(0, value.length()) <= limit ? value
                : value.substring(0, value.offsetByCodePoints(0, limit)) + "…";
    }

    android.graphics.Bitmap artwork(String id, AddonState.State reviewed) throws IOException {
        try (var lock = new HostedSaves(context.getFilesDir(), build.titleId).openTrophyImportSession()) {
            AddonState.Slot slot = inventory().stream().filter(item -> id.equals(item.id())).findFirst().orElse(null);
            if (slot == null || !slot.usable() || slot.state() != reviewed)
                throw new IOException("The add-on changed. Review it again.");
            Path icon = safeInfoFile(slot.directory(), "icon0.png", 1024 * 1024);
            if (icon == null) return null;
            byte[] bytes;
            try (var in = Files.newInputStream(icon, NO_FOLLOW)) { bytes = StreamReads.read(in, 1024 * 1024 + 1); }
            if (bytes.length > 1024 * 1024) return null;
            var opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0 || opts.outWidth > 2048 || opts.outHeight > 2048) return null;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 256) opts.inSampleSize *= 2;
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        }
    }

    private void requireIdle() throws IOException {
        if (AndroidBuildService.building(build.titleId) || AndroidBuildService.queued(build.titleId))
            throw new IOException("Wait for the current build or queued update to finish.");
    }

    private void verifyEnable(AddonState.Slot slot) throws IOException {
        Metadata found = metadata(readSfo(slot.directory()));
        if (found == null || !build.titleId.equals(found.title()) || !slot.id().equals(found.id()))
            throw new IOException("Missing or mismatched add-on metadata. Content remains disabled.");
        requireDataOnly(slot.directory());
    }

    boolean setEnabled(String id, AddonState.State reviewed, boolean enable) throws IOException {
        requireIdle();
        try (var lock = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireIdle();
            requireBuilt();
            var roots = GameDataStorage.addonStateDirectoriesLocked(build);
            AddonState.Slot slot = AddonState.find(roots.enabled(), roots.disabled(), id);
            if (!slot.usable() || slot.state() != reviewed)
                throw new IOException("The add-on changed or has conflicting copies. Review it again.");
            if ((slot.state() == AddonState.State.ENABLED) == enable) return false;
            if (enable) verifyEnable(slot);
            return AddonState.setEnabled(roots.enabled(), roots.disabled(), slot, enable);
        }
    }

    BulkResult setAllEnabled(List<Detail> reviewed, boolean enable) throws IOException {
        requireIdle();
        int changed = 0;
        var skipped = new java.util.ArrayList<String>();
        try (var lock = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireIdle();
            requireBuilt();
            var roots = GameDataStorage.addonStateDirectoriesLocked(build);
            for (Detail detail : reviewed) {
                if (detail.state() != (enable ? AddonState.State.DISABLED : AddonState.State.ENABLED)) continue;
                try {
                    AddonState.Slot slot = AddonState.find(roots.enabled(), roots.disabled(), detail.id());
                    if (!slot.usable() || slot.state() != detail.state())
                        throw new IOException("The add-on changed; review it again.");
                    if (enable) verifyEnable(slot);
                    if (AddonState.setEnabled(roots.enabled(), roots.disabled(), slot, enable)) changed++;
                } catch (IOException | RuntimeException unavailable) {
                    skipped.add(detail.id());
                }
            }
        }
        return new BulkResult(changed, List.copyOf(skipped));
    }

    String add(Uri uri) throws IOException {
        return add(uri, LibraryFiles.isTreeSelection(uri));
    }

    String add(Uri uri, boolean directory) throws IOException {
        try (var tools = new AddonTools()) {
            return add(uri, directory, tools, null);
        }
    }

    String addReviewed(Uri uri, boolean directory, Metadata approved) throws IOException {
        if (approved == null || !build.titleId.equals(approved.title()))
            throw new IOException("Review the add-on for this exact game edition.");
        try (var tools = new AddonTools()) {
            return add(uri, directory, tools, approved);
        }
    }

    String addMissing(List<LibraryFiles.DlcSource> pending) throws IOException {
        var failures = new java.util.ArrayList<String>();
        try (var tools = new AddonTools()) {
            for (var source : pending) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("DLC import interrupted.");
                try { add(source.uri(), source.directory(), tools, null); }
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

    private String add(Uri uri, boolean directory, AddonTools tools, Metadata approved) throws IOException {
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireBuilt();
            var roots = GameDataStorage.addonDirectoriesLocked(context, build);
            Path destinationFolder = roots.enabled();
            Path stage = Files.createTempDirectory(destinationFolder, ".dlc-");
            try {
                if (directory) new LibraryFiles(context).copyReviewedAddonTree(uri, stage, MAX_BYTES, 16384);
                else unfold(uri, stage);
                Path metadata = stage.resolve("sce_sys/param.sfo");
                if (!Files.isRegularFile(metadata) || Files.size(metadata) > 128 * 1024) {
                    throw new IOException("Choose DLC containing sce_sys/param.sfo.");
                }
                byte[] sfo = Files.readAllBytes(metadata);
                Metadata found = metadata(sfo);
                if (found == null || !build.titleId.equals(found.title()))
                    throw new IOException("This add-on does not match " + build.gameName + " (" + build.titleId + ").");
                if (approved != null && !approved.equals(found))
                    throw new IOException("The add-on changed after review. Review it again.");
                String name = found.id();
                Path destination = destinationFolder.resolve(name);
                if (Files.exists(destination, NO_FOLLOW) || Files.exists(roots.disabled().resolve(name), NO_FOLLOW))
                    throw new IOException("This add-on is already installed (possibly disabled).");
                if (Files.exists(stage.resolve("sce_pfs"))) prepareAddon(stage, sfo, tools);
                // Data add-ons don't replace app0 or compiled modules. Do not promise
                // a rebuild route for add-ons that contain separate executable code.
                requireDataOnly(stage);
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

    record Metadata(String title, String id, String contentId, String version) {}

    static Metadata metadata(byte[] sfo) {
        if (sfo == null || !"ac".equals(LibraryFiles.readSfoString(sfo, "CATEGORY"))) return null;
        String id = LibraryFiles.readSfoString(sfo, "CONTENT_ID");
        var content = Pattern.compile("[A-Z]{2}[0-9]{4}-(PCS[A-I][0-9]{5})_00-([A-Z0-9_]{1,16})").matcher(id);
        if (!content.matches()) return null;
        String title = LibraryFiles.readSfoTitleId(sfo);
        if (!title.isEmpty() && !title.equals(content.group(1))) return null;
        String version = LibraryFiles.readSfoString(sfo, "APP_VER");
        if (GameUpdateReview.number(version) < 0) version = "";
        return new Metadata(content.group(1), content.group(2), id, version);
    }

    static String matchingId(byte[] sfo, String titleId) {
        Metadata found = metadata(sfo);
        return found != null && found.title().equals(titleId) ? found.id() : null;
    }

    static void requireDataOnly(Path stage) throws IOException {
        try (var walk = Files.walk(stage)) {
            var iterator = walk.iterator();
            int entries = 0;
            while (iterator.hasNext()) {
                Path path = iterator.next();
                if (++entries > 32768) throw new IOException("Too many add-on files to review.");
                if (Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Unsupported link in add-on data.");
                String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (name.equals("eboot.bin") || name.endsWith(".elf") || name.endsWith(".self")
                        || name.endsWith(".suprx") || name.endsWith(".skprx"))
                    throw new IOException("This DLC contains executable code. A compatible add-on rebuild is not supported.");
                byte[] header;
                try (var input = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    header = StreamReads.read(input, 4);
                }
                if (java.util.Arrays.equals(header, new byte[]{127, 'E', 'L', 'F'})
                        || java.util.Arrays.equals(header, new byte[]{'S', 'C', 'E', 0}))
                    throw new IOException("This DLC contains executable code. A compatible add-on rebuild is not supported.");
            }
        }
    }

    String remove(String name, AddonState.State reviewed) throws IOException {
        requireIdle();
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            requireIdle();
            requireBuilt();
            Path enabled = GameDataStorage.readAddonDirectory(build, GameDataStorage.ENABLED_ADDONS);
            Path disabled = GameDataStorage.readAddonDirectory(build, GameDataStorage.DISABLED_ADDONS);
            AddonState.Slot slot = AddonState.find(enabled, disabled, name);
            if (!slot.usable() || slot.state() != reviewed)
                throw new IOException("The add-on changed or has conflicting copies. Review it again.");
            Path removed = Files.createTempDirectory(slot.directory().getParent(), ".dlc-remove-");
            boolean retired = false;
            try {
                HostedBuild.move(slot.directory(), removed.resolve(name));
                retired = true;
            } finally {
                if (!retired) HostedBuild.remove(removed);
            }
            try {
                HostedBuild.remove(removed);
                return "DLC removed.";
            } catch (IOException cleanupPending) {
                return "DLC removed from its installed state; cleanup of retained temporary files is pending.";
            }
        }
    }

    private void requireBuilt() throws IOException {
        GameDataStorage.recoverMountsLocked(build);
        GameDataStorage.requireAvailable(build);
        if (!build.ready()) throw new IOException("Build the base game before managing DLC.");
    }

    private void unfold(Uri uri, Path stage) throws IOException {
        new LibraryFiles(context).readBuildZip(uri, zip -> {
            stageZip(zip, stage);
            return null;
        }, () -> {
            if (Thread.currentThread().isInterrupted()) throw new IOException("DLC import interrupted.");
        });
    }

    // Read from a single bounded central directory. Verify every selected entry's
    // actual byte count and CRC before allowing the staged add-on to publish.
    static void stageZip(ZipFile zip, Path stage) throws IOException {
        if (zip.size() > 16384) throw new IOException("The DLC ZIP contains too many entries.");
        var seen = new java.util.HashSet<String>();
        var spelling = new java.util.HashMap<String, String>();
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("DLC import interrupted.");
            var entry = entries.nextElement();
            String name = entry.getName();
            boolean directory = entry.isDirectory();
            if (directory) name = name.substring(0, name.length() - 1);
            if (!BuildSourceInfo.validZipPrefix(name + "/") || name.isEmpty() || !seen.add(name))
                throw new IOException("Invalid or duplicate add-on path.");
            String parent = "";
            for (String part : name.split("/")) {
                parent += (parent.isEmpty() ? "" : "/") + part;
                String prior = spelling.putIfAbsent(parent.toLowerCase(java.util.Locale.ROOT), parent);
                if (prior != null && !prior.equals(parent)) throw new IOException("Add-on paths differ only by case.");
                if (spelling.size() > 32768) throw new IOException("Too many add-on directory paths.");
            }
            VitaDump.validatePath(name);
            Path output = stage.resolve(name).normalize();
            if (!output.startsWith(stage) || output.equals(stage)) throw new IOException("Invalid add-on path.");
            if (directory) {
                if (entry.getSize() != 0) throw new IOException("Invalid directory entry.");
                Files.createDirectories(output);
                continue;
            }
            if (entry.getSize() < 0 || entry.getSize() > MAX_BYTES - total || entry.getCrc() < 0)
                throw new IOException("DLC ZIP exceeds the size limit or lacks integrity metadata.");
            Files.createDirectories(output.getParent());
            long written = 0;
            var crc = new java.util.zip.CRC32();
            try (var input = new java.util.zip.CheckedInputStream(zip.getInputStream(entry), crc);
                 var sink = Files.newOutputStream(output, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("DLC import interrupted.");
                    if (count > MAX_BYTES - total) throw new IOException("The DLC ZIP is too large.");
                    total += count;
                    written += count;
                    sink.write(buffer, 0, count);
                }
            }
            if (written != entry.getSize() || crc.getValue() != entry.getCrc())
                throw new IOException("A file in the DLC ZIP is damaged.");
        }
    }
}
