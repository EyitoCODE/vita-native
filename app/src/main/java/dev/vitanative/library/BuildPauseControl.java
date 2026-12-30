package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/** Pause state and compiler marker for the current job. Publication may hold this monitor. */
final class BuildPauseControl {
    @FunctionalInterface
    interface CheckCancelled { void check() throws IOException; }

    private Path marker;
    private volatile boolean requested;
    private boolean manual;
    private volatile boolean playing;
    private volatile boolean atCheckpoint;
    record StorageReview(long required, boolean beforeWorkspace) {}
    private volatile StorageReview storage;

    boolean storagePaused() { return storage != null; }
    StorageReview review() { return storage; }

    // A distinct review per pause prevents replay even on the same job and stage.
    void storageFull(long required) { storageFull(required, false); }

    synchronized void storageFull(long required, boolean beforeWorkspace) {
        marker = null;
        storage = new StorageReview(Math.max(required, BuildWorkspaceFiles.REQUIRED_SPACE_BYTES), beforeWorkspace);
        requested = true;
        notifyAll();
    }

    synchronized boolean resumeStorage(StorageReview reviewed, boolean allowed, long available) {
        if (reviewed == null || storage != reviewed || !allowed || available < reviewed.required()) return false;
        storage = null;
        requested = manual || playing;
        if (!requested) atCheckpoint = false;
        notifyAll();
        return true;
    }

    boolean requested() { return requested; }
    boolean atCheckpoint() { return atCheckpoint; }

    synchronized boolean toggle(BooleanSupplier allowed) throws IOException {
        if (storagePaused() || !allowed.getAsBoolean()) return false;
        update(!manual, playing);
        return true;
    }

    synchronized void gameplay(boolean active) throws IOException {
        if (playing != active) update(manual, active);
    }

    boolean gameplayPaused() { return playing; }

    private void update(boolean user, boolean game) throws IOException {
        boolean next = user || game || storagePaused();
        if (marker != null) {
            if (next) Files.write(marker, new byte[0]);
            else Files.deleteIfExists(marker);
        }
        manual = user;
        playing = game;
        requested = next;
        if (!next) atCheckpoint = false;
        notifyAll();
    }

    synchronized void awaitResume(BooleanSupplier cancelled, Runnable onPaused,
                                  CheckCancelled checkCancelled)
            throws IOException, InterruptedException {
        while (requested && !cancelled.getAsBoolean()) {
            atCheckpoint = true;
            onPaused.run();
            wait();
        }
        atCheckpoint = false;
        checkCancelled.check();
    }

    synchronized void attachMarker(Path path) throws IOException {
        marker = path;
        if (requested) Files.write(marker, new byte[0]);
    }

    synchronized void clearMarker() { marker = null; }

    synchronized void reset() {
        storage = null;
        manual = playing = requested = false;
        atCheckpoint = false;
        marker = null;
    }

    synchronized void wakeWaiters() { notifyAll(); }

    synchronized void compilerCheckpoint(boolean paused) { atCheckpoint = requested && paused; }
}
