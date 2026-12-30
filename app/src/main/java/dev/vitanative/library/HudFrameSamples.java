package dev.vitanative.library;

import java.util.function.LongConsumer;

/** Reads complete guest intervals only, without bridging a known observation gap. */
final class HudFrameSamples {
    static final int RING_SIZE = 128;
    static final long HITCH_NS = 50_000_000L;
    static final long LONG_STALL_NS = 500_000_000L;
    private static final long RATE_WINDOW_NS = 1_000_000_000L;
    private long seen, segmentStart, segment;
    interface TimedInterval { void accept(long endNs,long durationNs,long segment); }
    private long overwritten, hitches, longStalls;

    void discontinuity() {
        seen = segmentStart = 0;
        segment++;
    }

    void sample(long flips, long[] ring, LongConsumer interval) {
        sampleTimed(flips,ring,(end,ns,part)->interval.accept(ns));
    }

    void sampleTimed(long flips,long[] ring,TimedInterval interval) {
        if (flips <= 0 || ring.length != RING_SIZE) {
            discontinuity();
            return;
        }
        if (seen == 0 || flips < seen) {
            // The newest available flip sets a baseline for this observation segment.
            segmentStart = seen = flips;
            segment++;
            return;
        }
        long first = Math.max(seen + 1, flips - (RING_SIZE - 2));
        if (first > seen + 1) {
            overwritten += first - (seen + 1);
            segmentStart = first - 1;
            segment++;
        }
        for (long i = first; i <= flips; i++) {
            long a = stamp(ring, i - 1), b = stamp(ring, i);
            if (a <= 0 || b <= a) {
                segmentStart = i;
                segment++;
                continue;
            }
            long ns = b - a;
            if (ns >= HITCH_NS) hitches++;
            if (ns > LONG_STALL_NS) longStalls++;
            interval.accept(b,ns,segment);
        }
        seen = flips;
    }

    double recentRate(long[] ring, long nowNs) {
        if (seen <= segmentStart) return 0;
        long newest = stamp(ring, seen);
        // A currently ongoing stall has no completed interval yet.
        if (newest <= 0 || nowNs - newest > LONG_STALL_NS) return 0;
        long duration = 0;
        int n = 0;
        for (long i = seen; i > Math.max(segmentStart, seen - (RING_SIZE - 1)); i--) {
            long a = stamp(ring, i - 1), b = stamp(ring, i);
            if (a <= 0 || b <= a || newest - b >= RATE_WINDOW_NS) break;
            duration += b - a;
            n++;
        }
        return duration == 0 ? 0 : n * 1e9 / duration;
    }

    long hitches() { return hitches; }
    long longStalls() { return longStalls; }
    long overwritten() { return overwritten; }

    private static long stamp(long[] ring, long flip) {
        return ring[(int) ((flip - 1) & (RING_SIZE - 1))];
    }
}
