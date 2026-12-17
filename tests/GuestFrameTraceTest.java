package dev.vitanative.library;

import java.util.Arrays;

public final class GuestFrameTraceTest {
    public static void main(String[] args) {
        var trace = new GuestFrameTrace();
        long[] ring = new long[128];
        ring[9] = 100;
        ring[8] = 90;
        trace.sample(10, ring);
        ring[10] = 120;
        ring[11] = 600_000_000; // A real stall is data, not an automatic filter.
        trace.sample(12, ring);
        trace.sample(12, ring);
        assert Arrays.equals(trace.snapshot(), new long[]{100, 120, 600_000_000});
        ring[127] = 700_000_000;
        trace.sample(256, ring);
        assert Arrays.equals(trace.snapshot(), new long[]{700_000_000});
        ring[0] = 710_000_000;
        trace.sample(257, ring);
        assert trace.snapshot().length == 2;
        for (long i = 258; i <= GuestFrameTrace.LIMIT + 280; i++) {
            ring[(int)((i - 1) & 127)] = 710_000_000 + i;
            trace.sample(i, ring);
        }
        long[] bounded = trace.snapshot();
        assert bounded.length == GuestFrameTrace.LIMIT;
        assert bounded[0] == 710_000_000 + 281 && bounded[bounded.length - 1] == 710_000_000 + GuestFrameTrace.LIMIT + 280;
        long[] exported = trace.snapshot();
        trace.reset();
        assert trace.snapshot().length == 0 && exported.length == GuestFrameTrace.LIMIT;
        ring[0] = 10;
        ring[1] = 9;
        trace.sample(1, ring);
        trace.sample(2, ring);
        assert Arrays.equals(trace.snapshot(), new long[]{9});
        System.out.println("Guest frame chronology, stalled frames, gaps and lifecycle tests passed.");
    }
}
