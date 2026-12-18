package dev.vitanative.library;

import java.util.ArrayList;
import java.util.List;

/** Read-only visibility and stable stored values for performance controls. */
final class PerformanceOptions {
    private PerformanceOptions() {}

    enum Engine {
        OFF(1, "Off"), LOSSLESS(2, "Lossless Scaling"), ZERO_FG(3, "ZeroFG");
        final int stored;
        final String label;
        Engine(int stored, String label) {
            this.stored = stored;
            this.label = label;
        }
    }

    static boolean dynamicScaleVisible(int renderScale) { return renderScale >= 2; }

    static List<Engine> engineChoices(boolean losslessReady, boolean zeroAvailable) {
        var choices = new ArrayList<Engine>();
        choices.add(Engine.OFF);
        if (losslessReady) choices.add(Engine.LOSSLESS);
        if (zeroAvailable) choices.add(Engine.ZERO_FG);
        return List.copyOf(choices);
    }

    static Engine engine(int value, boolean losslessReady, boolean zeroAvailable) {
        for (Engine engine : engineChoices(losslessReady, zeroAvailable))
            if (value == engine.stored) return engine;
        return Engine.OFF;
    }
}
