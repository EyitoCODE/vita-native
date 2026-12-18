package dev.vitanative.library;

/** Monotonic guest flips only. Never use these timestamps as panel presentation samples. */
final class GuestFrameTrace {
    static final int LIMIT = 8192;
    private final long[] trace = new long[LIMIT];
    private int cursor, size;
    private long seen;

    void reset() {
        cursor = size = 0;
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
        if (stamp <= 0 || size > 0 && stamp <= trace[(cursor + LIMIT - 1) % LIMIT]) cursor = size = 0;
        if (stamp <= 0) return;
        trace[cursor] = stamp;
        cursor = (cursor + 1) % LIMIT;
        size = Math.min(size + 1, LIMIT);
    }

    long[] snapshot() {
        long[] result = new long[size];
        int start = (cursor + LIMIT - size) % LIMIT;
        int tail = Math.min(size, LIMIT - start);
        System.arraycopy(trace, start, result, 0, tail);
        System.arraycopy(trace, 0, result, tail, size - tail);
        return result;
    }
}
