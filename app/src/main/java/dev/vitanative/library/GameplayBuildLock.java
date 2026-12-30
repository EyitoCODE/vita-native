package dev.vitanative.library;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** A process-owned signal for hosted gameplay. Process death releases the lock. */
public final class GameplayBuildLock implements AutoCloseable {
    static final String CONTINUE = "background_while_playing";
    private static FileChannel owner;
    private static int users;
    private boolean closed;

    private GameplayBuildLock() {}

    private static FileChannel open(Path files) throws IOException {
        return FileChannel.open(files.resolve(".hosted-play.lock"), StandardOpenOption.READ,
                StandardOpenOption.WRITE, StandardOpenOption.CREATE, LinkOption.NOFOLLOW_LINKS);
    }

    public static synchronized GameplayBuildLock acquire(Path files) {
        if (owner == null) {
            try {
                owner = open(files);
                owner.lock(0, Long.MAX_VALUE, true);
            } catch (IOException | SecurityException | OverlappingFileLockException unavailable) {
                releaseChannel();
                return null;
            }
        }
        users++;
        return new GameplayBuildLock();
    }

    static synchronized boolean active(Path files) throws IOException {
        if (owner != null) return true;
        try (var channel = open(files); var probe = channel.tryLock()) {
            return probe == null;
        }
    }

    private static void releaseChannel() {
        if (owner != null) {
            try { owner.close(); } catch (IOException ignored) {}
            owner = null;
        }
    }

    @Override public void close() {
        synchronized (GameplayBuildLock.class) {
            if (closed) return;
            closed = true;
            if (--users == 0) releaseChannel();
        }
    }
}
