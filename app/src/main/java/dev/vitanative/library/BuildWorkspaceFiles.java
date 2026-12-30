package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/** Shared storage floor and cleanup for caller-owned build directories. */
final class BuildWorkspaceFiles {
    static final long REQUIRED_SPACE_BYTES = 2L * 1024 * 1024 * 1024;

    private BuildWorkspaceFiles() {}

    static final class Full extends IOException {
        final long required;
        Full(String detail) { this(detail, REQUIRED_SPACE_BYTES); }
        Full(String detail, long required) {
            super(detail);
            this.required = Math.max(REQUIRED_SPACE_BYTES, required);
        }
    }

    static long plusReserve(long bytes, long extra) {
        return bytes > Long.MAX_VALUE - extra ? Long.MAX_VALUE : bytes + extra;
    }

    static boolean noSpace(String message) {
        if (message == null) return false;
        String text = message.toLowerCase(java.util.Locale.ROOT);
        return text.contains("no space left on device") || text.contains("enospc")
                || text.contains("edquot") || text.contains("disk quota exceeded")
                || text.contains("[errno 28]") || text.contains("error.nospaceleft");
    }

    static boolean exhausted(IOException failure) {
        Throwable reason = failure;
        for (int i = 0; i < 8 && reason != null; i++, reason = reason.getCause())
            if (reason instanceof Full || noSpace(reason.getMessage())) return true;
        return false;
    }

    @FunctionalInterface interface Step<T> { T run(Path attempt) throws Exception; }
    @FunctionalInterface interface StorageWait {
        // Normal return means the user approved discarding this failed attempt and retrying.
        void approve(long required) throws IOException, InterruptedException;
    }

    // No scratch exists yet. Keep the job and its recovery plan active while the
    // user frees space. A collision is never treated as a reusable directory.
    static Path openWorkspace(Path work, java.util.function.LongSupplier available, StorageWait wait)
            throws IOException, InterruptedException {
        for (;;) {
            if (available.getAsLong() >= REQUIRED_SPACE_BYTES) {
                try { return Files.createDirectory(work); }
                catch (IOException failure) { if (!exhausted(failure)) throw failure; }
            }
            wait.approve(REQUIRED_SPACE_BYTES);
        }
    }

    /** Only private, unpublished step directories allocated here are eligible for retry. */
    static <T> T retryStage(Path work, String prefix, long minimum, Step<T> stage, StorageWait wait) throws Exception {
        if (!prefix.matches("[a-z]+-")) throw new IOException("Invalid build stage.");
        for (;;) {
            Path attempt = null;
            try {
                attempt = Files.createTempDirectory(work, prefix);
                return stage.run(attempt);
            } catch (IOException failure) {
                if (!exhausted(failure)) throw failure;
                long required = failure instanceof Full full ? full.required : REQUIRED_SPACE_BYTES;
                wait.approve(Math.max(minimum, required));
                if (attempt != null) remove(attempt);
            }
        }
    }

    static void exposeTitle(Path ready, Path games, String title) throws IOException {
        if (!PreparedPlay.validTitle(title)) throw new IOException("Invalid prepared title.");
        Files.createDirectories(games);
        Path destination = games.resolve(title);
        if (!Files.isDirectory(games, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(ready.resolve(title), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("The prepared game destination changed.");
        // Same private filesystem. ATOMIC_MOVE alone can replace an existing empty directory.
        Files.move(ready.resolve(title), destination);
    }

    static void remove(Path tree) throws IOException {
        if (!Files.exists(tree, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(tree, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!file.equals(tree.resolve(FreeSpaceFiles.BOOT_FILE))) Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                if (error != null) throw error;
                if (directory.equals(tree)) Files.deleteIfExists(tree.resolve(FreeSpaceFiles.BOOT_FILE));
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
