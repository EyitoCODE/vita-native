package dev.vitanative.library;

/** A successful preflight is a one-use, process-local capability. Never replaces an active native session. */
final class PatchLaunchTicket<T> {
    private String token;
    private T pending;
    private boolean active;

    synchronized boolean busy() { return pending != null || active; }

    synchronized String offer(T prepared) {
        if (busy() || prepared == null) return null;
        pending = prepared;
        token = java.util.UUID.randomUUID().toString();
        return token;
    }

    synchronized T take(String candidate) {
        if (candidate == null || !candidate.equals(token) || pending == null || active) return null;
        T value = discard(candidate);
        active = true; // no second guest on this SDL process, even after Activity destruction
        return value;
    }

    synchronized T discard(String candidate) {
        if (candidate == null || !candidate.equals(token)) return null;
        T value = pending;
        pending = null;
        token = null;
        return value;
    }
}
