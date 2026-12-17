package dev.vitanative.library;

import java.util.ArrayDeque;

/** Monotonic guest flips only. Never use these timestamps as panel presentation samples. */
final class GuestFrameTrace {
    static final int LIMIT = 8192;
    private final ArrayDeque<Long> trace = new ArrayDeque<>();
    private long seen;

    void reset() {
        trace.clear();
        seen = 0;
    }

    void sample(long flips, long[] ring) {
        if (flips <= 0 || ring.length != 128) { reset(); return; }
        if (seen > flips || flips - seen > ring.length) reset();
        // Start from the newest known flip, not any pre-session entries in the ring.
        if (seen == 0) {
            append(ring[(int)((flips - 1) & 127)]);
            seen = flips;
            return;
        }
        for (long counter = seen + 1; counter <= flips; counter++) {
            append(ring[(int)((counter - 1) & 127)]);
        }
        seen = flips;
    }

    private void append(long stamp) {
        if (stamp <= 0 || !trace.isEmpty() && stamp <= trace.getLast()) trace.clear();
        if (stamp <= 0) return;
        if (trace.size() == LIMIT) trace.removeFirst();
        trace.addLast(stamp);
    }

    long[] snapshot() {
        long[] result = new long[trace.size()];
        int i = 0;
        for (long stamp : trace) result[i++] = stamp;
        return result;
    }
}
