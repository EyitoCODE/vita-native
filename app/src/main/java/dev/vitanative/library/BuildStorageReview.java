package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.os.StatFs;
import android.os.storage.StorageManager;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/** Advisory free space and measured input components. No writes and no new preflight gate. */
final class BuildStorageReview {
    static final long UNKNOWN = -1;
    enum Work { NEW_COPY, REUSE, UPDATE_COPY }
    enum Destination { INTERNAL, LINKED, UNAVAILABLE }

    record Estimate(Work work, Destination destination, String volume, long volumeFree,
                    boolean hasUpdate, long updateArchiveBytes, long gameCopyBytes, long oldModuleBytes) {}

    /** The updater writes both of these filesets before unpacking the update. Not a full peak-space estimate. */
    static long internalStageSubtotal(Estimate estimate) {
        if (estimate.destination() != Destination.INTERNAL || estimate.work() != Work.UPDATE_COPY) return UNKNOWN;
        long base = estimate.gameCopyBytes(), pkg = estimate.updateArchiveBytes();
        return base < 0 || pkg < 0 || Long.MAX_VALUE - base < pkg ? UNKNOWN : base + pkg;
    }

    static Work work(boolean prepared, boolean update) {
        return !prepared ? Work.NEW_COPY : update ? Work.UPDATE_COPY : Work.REUSE;
    }

    static Estimate inspect(Context context, HostedBuild build, Uri update) {
        boolean prepared = build.hasData();
        Work work = work(prepared, update != null);
        long updateBytes = UNKNOWN;
        if (update != null) {
            try { updateBytes = new LibraryFiles(context).inputLength(update); }
            catch (IOException | RuntimeException unavailable) { /* Leave unknown. */ }
        }
        try {
            if (GameDataStorage.unavailable(build)) throw new IOException("Unavailable game-data drive");
            Path mount = build.fs.resolve("app0");
            Path linked = null;
            if (prepared && Files.isSymbolicLink(mount)) {
                linked = mountedGamePath(mount, build.titleId);
            } else if (work == Work.NEW_COPY) {
                Path direct = GameDataStorage.directRoot(context, new VitaNativeStorage(context).location());
                if (direct != null) linked = direct.getParent(); // The selected folder already exists.
            }
            Path existing = linked != null ? linked : mount;
            long gameBytes = UNKNOWN, oldModuleBytes = UNKNOWN;
            Path journal = build.root.resolve(".update");
            if (work == Work.UPDATE_COPY && Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) {
                gameBytes = measureTree(existing, 32_768);
                oldModuleBytes = measureExistingModules(build.root.resolve("modules"));
                if (!Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) {
                    gameBytes = UNKNOWN;
                    oldModuleBytes = UNKNOWN;
                }
            }
            if (linked == null) return new Estimate(work, Destination.INTERNAL, "", UNKNOWN,
                    update != null, updateBytes, gameBytes, oldModuleBytes);
            long free = UNKNOWN;
            String volume = "";
            try {
                free = new StatFs(linked.toString()).getAvailableBytes();
                var manager = context.getSystemService(StorageManager.class);
                var info = manager == null ? null : manager.getStorageVolume(linked.toFile());
                if (info != null) volume = info.getDescription(context);
            } catch (RuntimeException unavailable) { /* Location is known; capacity/name may be unknown. */ }
            return new Estimate(work, Destination.LINKED, volume, free, update != null, updateBytes, gameBytes, oldModuleBytes);
        } catch (IOException | RuntimeException unavailable) {
            return new Estimate(work, Destination.UNAVAILABLE, "", UNKNOWN, update != null, updateBytes, UNKNOWN, UNKNOWN);
        }
    }

    private static Path mountedGamePath(Path mount, String title) throws IOException {
        Path linked = Files.readSymbolicLink(mount);
        Path parent = linked.getParent();
        if (!linked.isAbsolute() || parent == null || parent.getFileName() == null
                || !title.equals(parent.getFileName().toString())
                || !linked.getFileName().toString().matches("app0(?:-[a-f0-9-]{36})?")
                || !Files.isDirectory(linked, LinkOption.NOFOLLOW_LINKS) || !linked.equals(linked.toRealPath()))
            throw new IOException("Unavailable installed game-data folder");
        return linked;
    }

    static long measureExistingModules(Path modules) {
        if (Files.notExists(modules, LinkOption.NOFOLLOW_LINKS)) return 0;
        return measureTree(modules, 4096);
    }

    /** Logical file sizes only. No links, no partial totals, bounded work. */
    static long measureTree(Path root, int limit) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return UNKNOWN;
        class Measure extends SimpleFileVisitor<Path> {
            int entries;
            long bytes;

            void count(Path path) throws IOException {
                if (++entries > limit || root.relativize(path).getNameCount() > 64)
                    throw new IOException("Game data exceeded preview limits");
            }

            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!root.equals(dir)) count(dir);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                count(file);
                if (!attrs.isRegularFile() || attrs.size() < 0 || Long.MAX_VALUE - bytes < attrs.size())
                    throw new IOException("Game data could not be measured");
                bytes += attrs.size();
                return FileVisitResult.CONTINUE;
            }
        }
        var measured = new Measure();
        try {
            Files.walkFileTree(root, measured);
            return measured.bytes;
        } catch (IOException | RuntimeException unavailable) {
            return UNKNOWN;
        }
    }
}
