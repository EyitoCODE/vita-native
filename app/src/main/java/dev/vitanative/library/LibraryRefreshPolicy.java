package dev.vitanative.library;

import java.util.List;
import java.util.Objects;

/** Pure refresh scheduling and change rules; no storage or UI access. */
final class LibraryRefreshPolicy {
    static final long IDLE_MS = 800, POLL_MS = 60_000, DEBOUNCE_MS = 750, RETRY_MS = 1_500;
    private LibraryRefreshPolicy() {}
    static boolean changed(Object previous, Object next, boolean oldFailure, boolean newFailure,
                           List<String> oldQueue, List<String> newQueue, boolean loaded) {
        return oldFailure != newFailure || (!newFailure && (!loaded || !Objects.equals(previous, next)))
                || !oldQueue.equals(newQueue);
    }
    static boolean pull(float dx, float dy, float slop) {
        return dy > slop && dy > Math.abs(dx) * 1.4f;
    }
}
