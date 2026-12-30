package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** Keeps compiled code and saves private while mounting game assets in the runtime's existing filesystem. */
public final class GameDataStorage {
    private static final LinkOption NO_FOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final String VOLUME_PROVIDER = "com.android.externalstorage.documents";
    static final String ENABLED_ADDONS = "addcont0", DISABLED_ADDONS = "addcont-disabled";
    private static final String[] PLAY_MOUNTS = {"app0", ENABLED_ADDONS};
    private static final String[] MOUNTS = {"app0", ENABLED_ADDONS, DISABLED_ADDONS};

    private GameDataStorage() {}

    static boolean supportsDirectFiles(Uri folder) {
        return folder != null && VOLUME_PROVIDER.equals(folder.getAuthority());
    }

    static Path directRoot(Context context, Uri folder) throws IOException {
        if (!supportsDirectFiles(folder) || !Environment.isExternalStorageManager()) return null;
        String id = DocumentsContract.getDocumentId(folder);
        int separator = id.indexOf(':');
        if (separator < 1) throw new IOException("Choose the Vita Native folder again.");
        String key = id.substring(0, separator);
        for (var volume : context.getSystemService(StorageManager.class).getStorageVolumes()) {
            if (!("primary".equalsIgnoreCase(key) ? volume.isPrimary() : key.equalsIgnoreCase(volume.getUuid()))) continue;
            if (!Environment.MEDIA_MOUNTED.equals(volume.getState()) || volume.getDirectory() == null) break;
            Path volumeRoot = volume.getDirectory().toPath().toRealPath();
            Path selected = volumeRoot.resolve(id.substring(separator + 1)).normalize();
            if (!selected.startsWith(volumeRoot) || selected.equals(volumeRoot)
                    || !Files.isDirectory(selected, NO_FOLLOW) || !selected.toRealPath().equals(selected)) break;
            return selected.resolve("Game data");
        }
        throw new IOException("Reconnect the drive containing your Vita Native folder and try again.");
    }

    private static Path titleDirectory(Path direct, String title) throws IOException {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid Vita title ID.");
        Path path = direct.resolve(title);
        if (!Files.exists(direct, NO_FOLLOW)) Files.createDirectories(direct);
        if (!direct.toRealPath().equals(direct)) throw new IOException("The Vita Native game folder was redirected.");
        Files.createDirectories(path);
        if (!path.toRealPath().equals(path)) throw new IOException("The Vita Native game folder was redirected.");
        return path;
    }

    static boolean unavailable(HostedBuild build) {
        // Disabled add-ons are not required to play the base game.
        for (String mount : PLAY_MOUNTS) {
            Path path = build.fs.resolve(mount);
            if (Files.isSymbolicLink(path) && !Files.isDirectory(path)) return true;
        }
        return false;
    }

    static void requireAvailable(HostedBuild build) throws IOException {
        if (unavailable(build)) throw new IOException("Reconnect the game data drive and check Vita Native's All files access.");
    }

    static boolean onSelectedDrive(HostedBuild build, String mount, Path direct) throws IOException {
        Path installed = build.fs.resolve(mount);
        return direct != null && Files.isSymbolicLink(installed)
                && direct.resolve(build.titleId).equals(Files.readSymbolicLink(installed).getParent());
    }

    /** The title's save lock must be held while importing, relocating, or removing any mounted data. */
    static void relocateLocked(HostedBuild build, Path direct) throws IOException {
        recoverMountsLocked(build);
        requireAvailable(build);
        // Before a storage move inspect both add-on mounts, including disabled
        // files; never silently leave an unavailable retained copy behind.
        readAddonDirectory(build, ENABLED_ADDONS);
        readAddonDirectory(build, DISABLED_ADDONS);
        for (String mount : MOUNTS) {
            Path source = build.fs.resolve(mount);
            if (!Files.isDirectory(source)) continue;
            boolean linked = Files.isSymbolicLink(source);
            if (direct == null && !linked || onSelectedDrive(build, mount, direct)) continue;
            if (direct != null && direct.startsWith(source.toRealPath()))
                throw new IOException("Choose a destination outside the existing game data.");
            Path stage = direct == null ? Files.createTempDirectory(build.fs, ".internal-data-")
                    : Files.createTempDirectory(titleDirectory(direct, build.titleId), ".incoming-");
            try {
                copyVerified(source.toRealPath(), stage);
                install(stage, source, direct != null);
            } finally {
                HostedBuild.remove(stage);
            }
        }
    }

    static void recoverMountsLocked(HostedBuild build) throws IOException {
        for (String mount : MOUNTS) repair(build.fs.resolve(mount));
    }

    /** Stage large inputs directly beside their destination. The compiler's tools and outputs have their own private staging. */
    public static Path stageApp(Context context, String title, Path privateWork) throws IOException {
        Path direct = new VitaNativeStorage(context).gameRoot(title);
        if (direct == null) Files.createDirectories(privateWork);
        return direct == null ? Files.createTempDirectory(privateWork, "app0-")
                : Files.createTempDirectory(titleDirectory(direct, title), ".incoming-");
    }

    public static void installApp(Context context, String title, Path stage) throws IOException {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid Vita title ID.");
        HostedBuild build = new HostedBuild(context, title);
        if (!Files.isRegularFile(stage.resolve("eboot.bin"), NO_FOLLOW)) {
            throw new IOException("The game files are missing eboot.bin.");
        }
        install(stage, build.fs.resolve("app0"), !stage.startsWith(context.getFilesDir().toPath()));
    }

    record AddonDirectories(Path enabled, Path disabled) {}

    /** Resolve only the known app-managed mount. Never follow arbitrary nested links. */
    static Path readAddonDirectory(HostedBuild build, String name) throws IOException {
        if (!ENABLED_ADDONS.equals(name) && !DISABLED_ADDONS.equals(name))
            throw new IOException("Invalid add-on mount.");
        if (Files.isSymbolicLink(build.fs)) throw new IOException("Invalid runtime filesystem.");
        Path mount = build.fs.resolve(name);
        if (Files.notExists(mount, NO_FOLLOW)) return mount;
        if (!Files.isSymbolicLink(mount)) {
            if (!Files.isDirectory(mount, NO_FOLLOW)) throw new IOException("Invalid add-on directory.");
            return mount.toRealPath();
        }
        Path target = Files.readSymbolicLink(mount);
        Path parent = target.getParent();
        if (!target.isAbsolute() || parent == null || parent.getFileName() == null
                || !build.titleId.equals(parent.getFileName().toString())
                || !target.getFileName().toString().matches(name + "(-[a-f0-9-]{36})?")
                || !Files.isDirectory(target, NO_FOLLOW) || !target.toRealPath().equals(target))
            throw new IOException("Reconnect the selected add-on storage or check its mount.");
        return target;
    }

    static AddonDirectories addonDirectoriesLocked(Context context, HostedBuild build) throws IOException {
        Path direct = new VitaNativeStorage(context).gameRoot(build.titleId);
        relocateLocked(build, direct);
        Path enabled = ensureAddonMount(build, ENABLED_ADDONS, direct);
        Path disabled = ensureAddonMount(build, DISABLED_ADDONS, direct);
        if (enabled.equals(disabled)) throw new IOException("The add-on directories overlap.");
        return new AddonDirectories(enabled, disabled);
    }

    /** Toggle only the installed add-on folders, never relocate the base game. */
    static AddonDirectories addonStateDirectoriesLocked(HostedBuild build) throws IOException {
        recoverMountsLocked(build);
        requireAvailable(build);
        Path enabled = readAddonDirectory(build, ENABLED_ADDONS);
        Path disabled = readAddonDirectory(build, DISABLED_ADDONS);
        boolean hasEnabled = Files.isDirectory(enabled, NO_FOLLOW), hasDisabled = Files.isDirectory(disabled, NO_FOLLOW);
        if (!hasEnabled && !hasDisabled) throw new IOException("No installed DLC.");
        if (!hasEnabled) enabled = createSiblingAddonMount(build, ENABLED_ADDONS, disabled, DISABLED_ADDONS);
        if (!hasDisabled) disabled = createSiblingAddonMount(build, DISABLED_ADDONS, enabled, ENABLED_ADDONS);
        if (enabled.equals(disabled) || !enabled.getParent().equals(disabled.getParent()))
            throw new IOException("Move the active and retained DLC to the same game-storage location before changing their state.");
        return new AddonDirectories(enabled, disabled);
    }

    private static Path createSiblingAddonMount(HostedBuild build, String name, Path existing, String existingName)
            throws IOException {
        Path mount = build.fs.resolve(name);
        if (!Files.notExists(mount, NO_FOLLOW)) throw new IOException("The add-on mount changed. Review it again.");
        if (Files.isSymbolicLink(build.fs.resolve(existingName))) {
            // Create the empty counterpart on the already-mounted volume, not a
            // newly selected drive. install() never overwrites an existing folder.
            Path stage = Files.createTempDirectory(existing.getParent(), ".incoming-");
            try { install(stage, mount, true); }
            finally { HostedBuild.remove(stage); }
        } else Files.createDirectory(mount);
        return readAddonDirectory(build, name);
    }

    private static Path ensureAddonMount(HostedBuild build, String name, Path direct) throws IOException {
        Path mount = build.fs.resolve(name);
        if (Files.notExists(mount, NO_FOLLOW) && direct != null) {
            Path stage = Files.createTempDirectory(titleDirectory(direct, build.titleId), ".incoming-");
            try {
                install(stage, mount, true);
            } finally {
                HostedBuild.remove(stage);
            }
        }
        if (Files.notExists(mount, NO_FOLLOW)) Files.createDirectories(mount);
        return readAddonDirectory(build, name);
    }

    private static Path previous(Path mount) {
        return mount.resolveSibling("." + mount.getFileName() + "-before-storage");
    }

    private static void repair(Path mount) throws IOException {
        Path previous = previous(mount);
        if (Files.exists(previous, NO_FOLLOW) && !Files.exists(mount, NO_FOLLOW)) HostedBuild.move(previous, mount);
    }

    private static void install(Path stage, Path mount, boolean external) throws IOException {
        Files.createDirectories(mount.getParent());
        repair(mount);
        Path old = previous(mount);
        Path prepared = stage;
        Path externalData = null;
        boolean mounted = false;
        try {
            if (external) {
                String name = mount.getFileName().toString();
                Path data = stage.resolveSibling(name);
                if (Files.exists(data, NO_FOLLOW)) data = stage.resolveSibling(name + "-" + UUID.randomUUID());
                HostedBuild.move(stage, data);
                externalData = data;
                prepared = mount.resolveSibling(".mount-" + UUID.randomUUID());
                Files.createSymbolicLink(prepared, data);
            }
            if (Files.exists(old, NO_FOLLOW)) HostedBuild.remove(old);
            if (Files.exists(mount, NO_FOLLOW)) HostedBuild.move(mount, old);
            try {
                Files.move(prepared, mount, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException failure) {
                repair(mount);
                throw failure;
            }
            mounted = true;
            HostedBuild.remove(old); // For an old SD mount this removes just the link.
        } finally {
            if (externalData != null) {
                Files.deleteIfExists(prepared);
                if (!mounted) HostedBuild.remove(externalData);
            }
        }
    }

    private static void copyVerified(Path source, Path stage) throws IOException {
        long available = stage.toFile().getUsableSpace();
        if (available > 0) {
            long remaining = available - (16L << 20);
            try (var paths = Files.walk(source)) {
                var files = paths.iterator();
                while (files.hasNext()) {
                    Path file = files.next();
                    if (Files.isDirectory(file,NO_FOLLOW)) continue;
                    if (!Files.isRegularFile(file,NO_FOLLOW)) throw new IOException("Unsupported game data link.");
                    remaining -= Files.size(file);
                    if (remaining < 0) throw new IOException("Not enough destination space for " +
                            source.getFileName() + ". Free space and retry the move.");
                }
            }
        }
        byte[] expected = new byte[64 * 1024];
        byte[] actual = new byte[expected.length];
        try (var paths = Files.walk(source)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                Path entry = entries.next();
                Path copy = stage.resolve(source.relativize(entry).toString());
                if (Files.isDirectory(entry, NO_FOLLOW)) {
                    Files.createDirectories(copy);
                } else if (Files.isRegularFile(entry, NO_FOLLOW)) {
                    Files.copy(entry, copy);
                    verify(entry, copy, expected, actual);
                } else {
                    throw new IOException("Game data contains a link or unsupported file.");
                }
            }
        }
    }

    private static void verify(Path original, Path copied, byte[] expected, byte[] actual) throws IOException {
        try (var input = Files.newInputStream(original); var output = Files.newInputStream(copied)) {
            int bytes;
            do {
                bytes = StreamReads.read(input, expected, 0, expected.length);
                if (StreamReads.read(output, actual, 0, actual.length) != bytes
                        || !(bytes == expected.length ? java.util.Arrays.equals(expected, actual)
                            : java.nio.ByteBuffer.wrap(expected, 0, bytes).equals(java.nio.ByteBuffer.wrap(actual, 0, bytes)))) {
                    throw new IOException("A game data file failed verification.");
                }
            } while (bytes != 0);
        }
    }
}
