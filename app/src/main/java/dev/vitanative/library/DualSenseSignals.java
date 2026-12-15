package dev.vitanative.library;

import android.view.InputDevice;

/** Never infer a Sony controller from a generic device name or from mouse events. */
final class DualSenseSignals {
    enum Source { CONTACT, POINTER_ONLY, UNIDENTIFIED_POINTER, OTHER }

    private DualSenseSignals() {}

    static boolean recognized(int vendor, int product) {
        return vendor == 0x054c && (product == 0x0ce6 || product == 0x0df2);
    }

    static boolean hasSource(int sources, int mask) {
        return (sources & mask) == mask;
    }

    static Source classify(int vendor, int product, int source) {
        boolean pad = hasSource(source, InputDevice.SOURCE_TOUCHPAD);
        boolean mouse = hasSource(source, InputDevice.SOURCE_MOUSE)
                || hasSource(source, InputDevice.SOURCE_MOUSE_RELATIVE);
        if (!recognized(vendor, product)) {
            return pad || mouse ? Source.UNIDENTIFIED_POINTER : Source.OTHER;
        }
        if (pad) return Source.CONTACT;
        return mouse || hasSource(source, InputDevice.SOURCE_TOUCHSCREEN) ? Source.POINTER_ONLY : Source.OTHER;
    }
}
