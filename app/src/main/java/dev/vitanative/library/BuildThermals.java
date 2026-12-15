package dev.vitanative.library;

import android.content.Context;
import android.os.PowerManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.Executor;

/** Mirrors Android's thermal status into a private file for one compiler process. */
final class BuildThermals implements AutoCloseable {
    static final String ENV = "VITA_BUILD_THERMAL_STATUS";
    private final PowerManager power;
    private final Path path;
    private final PowerManager.OnThermalStatusChangedListener listener = ignored -> sample();
    private boolean closed;
    private int last = -1;

    private BuildThermals(PowerManager power, Path path) {
        this.power = power;
        this.path = path;
    }

    static BuildThermals open(Context context, Path work) {
        PowerManager manager = context.getSystemService(PowerManager.class);
        if (manager == null) return null;
        BuildThermals state = new BuildThermals(manager, work.resolve("thermal-status"));
        try {
            Executor executor = context.getMainExecutor();
            state.sample();
            if (state.last < 0) return null;
            manager.addThermalStatusListener(executor, state.listener);
            state.sample(); // Reconcile a change between the first sample and registration.
            return state;
        } catch (RuntimeException unavailable) {
            state.close();
            return null;
        }
    }

    String file() { return path.toString(); }

    private synchronized void sample() {
        if (closed) return;
        Path temporary = path.resolveSibling("thermal-status.tmp");
        try {
            int status = power.getCurrentThermalStatus();
            if (status == last || status < 0 || status > 6) return;
            Files.write(temporary, Integer.toString(status).getBytes(StandardCharsets.US_ASCII));
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            last = status;
        } catch (IOException | RuntimeException ignored) {
            // Keep the last valid reading; do not replace it with an optimistic value.
        }
    }

    @Override public synchronized void close() {
        closed = true;
        try {
            power.removeThermalStatusListener(listener);
        } catch (RuntimeException ignored) {
            // The monitor must not interfere with build cleanup.
        }
    }
}
