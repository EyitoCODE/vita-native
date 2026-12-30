package dev.vitanative.library;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Android lock, lifecycle, and device-boot checks for the path-allowlisted cleanup. */
final class FreeSpaceCleanup {
    record Result(long bytes, int cleared, int skipped) {}
    private final Context context;

    FreeSpaceCleanup(Context context) { this.context = context.getApplicationContext(); }

    static FreeSpaceFiles.Boot boot(Context context) {
        int count = -1;
        try {
            count = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException unavailable) {
            // No trustworthy boot number means no compiler workspace can be removed.
        }
        String id = "-";
        try (var input = Files.newInputStream(Paths.get("/proc/sys/kernel/random/boot_id"))) {
            String value = new String(StreamReads.read(input, 64), StandardCharsets.US_ASCII).trim();
            if (value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) id = value;
        } catch (IOException | SecurityException unavailable) {
            // Android may restrict this file. Use monotonic uptime as independent proof if possible.
        }
        return new FreeSpaceFiles.Boot(count, SystemClock.elapsedRealtime(), id);
    }

    static void markWorkspace(Context context, Path path) {
        try {
            FreeSpaceFiles.markWorkspace(path, boot(context));
        } catch (IOException | RuntimeException unavailable) {
            // Build correctness does not depend on an optional cleanup marker.
        }
    }

    private FreeSpaceFiles files() throws IOException {
        return new FreeSpaceFiles(context.getFilesDir().toPath(), context.getCacheDir().toPath(), boot(context));
    }

    FreeSpaceFiles.Catalog catalog(String selectedTitle) throws IOException { return files().catalog(selectedTitle); }

    Result clear(List<FreeSpaceFiles.Item> approved) throws IOException {
        FreeSpaceFiles storage = files();
        long bytes = 0;
        int cleared = 0, skipped = 0;
        for (FreeSpaceFiles.Item item : List.copyOf(approved)) {
            try {
                long freed = clearOne(storage, item);
                if (freed > 0) { bytes += freed; cleared++; }
            } catch (IOException | OverlappingFileLockException | SecurityException unavailable) {
                // A busy/stale/unreadable item cannot grant access to another path.
                skipped++;
            }
        }
        return new Result(bytes, cleared, skipped);
    }

    private long clearOne(FreeSpaceFiles store, FreeSpaceFiles.Item item) throws IOException {
        return switch (item.kind()) {
            case GRAPHICS -> {
                if (AndroidBuildService.building(item.title())) throw new IOException("This game is building.");
                yield ShaderCache.clearBytes(context, item.title());
            }
            case PREPARED_TEMP -> {
                // Prior-boot scratch lives outside games/. A save lock would reserve the new title.
                if (AndroidBuildService.building(item.title()) || AndroidBuildService.queued(item.title()))
                    throw new IOException("This game is busy.");
                yield store.clear(item);
            }
            case STOCK_TEMP, PATCH_TEMP -> {
                if (AndroidBuildService.building(item.title())) throw new IOException("This game is building.");
                try (var titleLock = new HostedSaves(context.getFilesDir(), item.title()).openPatchBuildSession()) {
                    yield store.clear(item);
                }
            }
            case GENERATION -> {
                if (AndroidBuildService.running || !GuestGenerationCache.ACCESS.tryLock())
                    throw new IOException("The generation cache is in use.");
                try { yield store.clear(item); }
                finally { GuestGenerationCache.ACCESS.unlock(); }
            }
            case COMPILER -> {
                if (AndroidBuildService.running) throw new IOException("The compiler cache is in use.");
                Path path = context.getCacheDir().toPath().resolve(FreeSpaceFiles.OBJECT_LOCK);
                try (var channel = FileChannel.open(path, StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                     var lock = channel.tryLock()) {
                    if (lock == null) throw new IOException("The compiler cache is in use.");
                    yield store.clear(item);
                }
            }
        };
    }
}
