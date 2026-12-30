package dev.vitanative.library;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Ordered waiting jobs. Scheduling, recovery, and active-job ownership stay with the service. */
final class PendingBuildQueue<T> {
    private final LinkedHashMap<String, T> waiting = new LinkedHashMap<>();

    // Each handle is specific to one enqueue operation. Never expose the job or source URI to the dialog.
    private final java.util.Map<String, Object> handles = new java.util.HashMap<>();
    synchronized Object handle(String id) { return handles.get(id); }

    synchronized T removeReviewed(String id, Object reviewed) {
        return reviewed != null && handle(id) == reviewed ? remove(id) : null;
    }

    synchronized boolean moveReviewed(String id, Object reviewed, boolean next) {
        return reviewed != null && handle(id) == reviewed && move(id, next);
    }

    synchronized void put(String id, T job) {
        waiting.put(Objects.requireNonNull(id), Objects.requireNonNull(job));
        handles.put(id, new Object());
    }

    synchronized T get(String id) { return waiting.get(id); }
    synchronized T remove(String id) { handles.remove(id); return waiting.remove(id); }
    synchronized boolean contains(String id) { return waiting.containsKey(id); }
    synchronized int size() { return waiting.size(); }
    synchronized boolean isEmpty() { return waiting.isEmpty(); }
    synchronized void clear() { handles.clear(); waiting.clear(); }

    synchronized List<T> snapshot() { return List.copyOf(waiting.values()); }

    synchronized T peek() {
        var first = waiting.values().iterator();
        return first.hasNext() ? first.next() : null;
    }

    synchronized boolean removeFirst(T expected) {
        var first = waiting.entrySet().iterator();
        if (!first.hasNext()) return false;
        var row = first.next();
        if (row.getValue() != expected) return false;
        handles.remove(row.getKey());
        first.remove();
        return true;
    }

    synchronized boolean move(String id, boolean next) {
        T job = waiting.remove(id);
        if (job == null) return false;
        if (next) {
            var rest = new LinkedHashMap<>(waiting);
            waiting.clear();
            waiting.put(id, job);
            waiting.putAll(rest);
        } else {
            waiting.put(id, job);
        }
        return true;
    }
}
