package dev.vitanative.library;

import java.util.ArrayList;
import java.util.List;

public final class HudFrameSamplesTest {
    private final HudFrameSamples stats = new HudFrameSamples();
    private final long[] ring = new long[HudFrameSamples.RING_SIZE];
    private final List<Long> durations = new ArrayList<>();
    private long flips, now = 1_000_000L;

    private void flip(long ns) {
        now += ns;
        ring[(int) (flips++ % ring.length)] = now;
    }

    private void poll() { stats.sample(flips, ring, durations::add); }
    private void advance(long ms) { flip(ms * 1_000_000L); }

    private void thresholdsAndSuspension() {
        advance(1);
        poll();
        assert stats.recentRate(ring, now) == 0;
        for (long ms : new long[]{49, 50, 500, 501, 1000}) {
            advance(ms);
            poll();
        }
        assert durations.equals(List.of(49_000_000L, 50_000_000L, 500_000_000L, 501_000_000L, 1_000_000_000L));
        assert stats.hitches() == 4 && stats.longStalls() == 2;
        assert stats.recentRate(ring, now) == 1.0; // completed one-second frame is included
        assert stats.recentRate(ring, now + 501_000_000L) == 0; // no second endpoint yet
        stats.discontinuity();
        advance(8000); // pause/background time is never counted as an active stall
        poll();
        assert stats.recentRate(ring, now) == 0;
        advance(20);
        poll();
        assert stats.recentRate(ring, now) == 50;
        assert stats.hitches() == 4 && stats.longStalls() == 2 && stats.overwritten() == 0;
    }

    private void overrunAndCounterReset() {
        advance(1);
        poll();
        for (int i = 0; i < 127; i++) advance(10);
        poll();
        assert durations.size() == 127 && stats.overwritten() == 0;
        for (int i = 0; i < 128; i++) advance(10);
        poll();
        assert durations.size() == 254 && stats.overwritten() == 1;
        for (int i = 0; i < 260; i++) advance(10);
        poll();
        poll(); // identical JNI snapshot cannot double count
        assert durations.size() == 381 && stats.overwritten() == 134;
        assert stats.hitches() == 0 && stats.longStalls() == 0;
        flips = 0;
        advance(900);
        poll();
        assert durations.size() == 381 && stats.recentRate(ring, now) == 0;
        advance(10);
        poll();
        assert stats.recentRate(ring, now) == 100 && durations.size() == 382;
        flip(-10_000_000L); // non-increasing clock sample breaks continuity
        poll();
        assert stats.recentRate(ring, now) == 0 && durations.size() == 382;
    }

    public static void main(String[] args) {
        new HudFrameSamplesTest().thresholdsAndSuspension();
        new HudFrameSamplesTest().overrunAndCounterReset();
        System.out.println("HUD guest-frame duration, suspension and ring-overrun checks passed.");
    }
}
