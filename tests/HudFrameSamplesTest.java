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

    private static void overlayPresentation() {
        var off = HudPresentation.Mode.OFF;
        var fps = HudPresentation.Mode.FPS_ONLY;
        var basic = HudPresentation.Mode.BASIC;
        var full = HudPresentation.Mode.FULL;
        assert HudPresentation.fromSetting(0) == off;
        assert HudPresentation.fromSetting(1) == off;
        assert HudPresentation.fromSetting(2) == basic;
        assert HudPresentation.fromSetting(3) == full;
        assert HudPresentation.fromSetting(4) == fps;
        assert HudPresentation.fromSetting(99) == off;
        assert HudPresentation.next(off, true) == fps;
        assert HudPresentation.next(fps, true) == basic;
        assert HudPresentation.next(basic, true) == full;
        assert HudPresentation.next(full, true) == off;
        assert HudPresentation.next(full, false) == fps;
        assert HudPresentation.fps(59.8, 0, 59.8).equals("60");
        assert HudPresentation.fps(29.9, 0, 60).equals("30"); // bypassed
        assert HudPresentation.fps(29.9, -1, 60).equals("30"); // counters reset
        assert HudPresentation.fps(29.9, 30, 0).equals("30"); // nothing posted
        assert HudPresentation.fps(29.9, Double.NaN, 60).equals("30");
        assert HudPresentation.fps(29.9, 30, 59.9).equals("30 \u2192 60");
        assert HudPresentation.fps(Double.NaN, 0, 0).equals("-");
        assert HudPresentation.rateText(29.9).equals("30");
        assert HudPresentation.rateText(0).equals("0");
        assert HudPresentation.rateText(Double.NaN).equals("-");
        assert HudPresentation.counterRate(100, 130, 1000) == 30; // generated successful posts
        assert HudPresentation.counterRate(200, 260, 1000) == 60; // total posts, measured independently
        assert HudPresentation.counterRate(200, 200, 1000) == 0; // bypassed
        assert Double.isNaN(HudPresentation.counterRate(200, 5, 1000)); // context reset
        assert Double.isNaN(HudPresentation.counterRate(-1, 5, 1000)); // first sample
        assert Double.isNaN(HudPresentation.counterRate(10, 12, 0)); // missing interval

        assert HudPresentation.offset(Float.NaN, 1000, 160, false, 10) == 10;
        assert HudPresentation.offset(Float.NaN, 1000, 160, true, 10) == 830;
        assert HudPresentation.offset(0.5f, 1000, 160, true, 10) == 500;
        assert HudPresentation.offset(0.5f, 1000, 350, true, 10) == 500;
        assert HudPresentation.offset(0.75f, 1000, 350, true, 10) == 650;
        assert HudPresentation.offset(0.75f, 800, 350, true, 10) == 450;
        assert HudPresentation.offset(1f, 150, 350, true, 10) == 0;
        assert HudPresentation.clamp(-12, 900, 150) == 0;
        assert HudPresentation.clamp(990, 900, 150) == 750;
    }

    public static void main(String[] args) {
        new HudFrameSamplesTest().thresholdsAndSuspension();
        new HudFrameSamplesTest().overrunAndCounterReset();
        overlayPresentation();
        System.out.println("HUD guest-frame duration, suspension, ring overrun and overlay presentation checks passed.");
    }
}
