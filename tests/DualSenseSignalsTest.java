package dev.vitanative.library;

import android.view.InputDevice;
import static dev.vitanative.library.DualSenseSignals.Source;

public final class DualSenseSignalsTest {
    public static void main(String[] args) {
        expect(0x054c, 0x0ce6, InputDevice.SOURCE_TOUCHPAD, Source.CONTACT);
        expect(0x054c, 0x0df2, InputDevice.SOURCE_TOUCHPAD, Source.CONTACT);
        expect(0x054c, 0x0ce6, InputDevice.SOURCE_MOUSE, Source.POINTER_ONLY);
        expect(0x054c, 0x0ce6, InputDevice.SOURCE_MOUSE_RELATIVE, Source.POINTER_ONLY);
        expect(0x054c, 0x0ce6, InputDevice.SOURCE_TOUCHSCREEN, Source.POINTER_ONLY);
        expect(0x054c, 0x0ce6, InputDevice.SOURCE_JOYSTICK, Source.OTHER);
        expect(0x054c, 0x09cc, InputDevice.SOURCE_TOUCHPAD, Source.UNIDENTIFIED_POINTER);
        expect(0, 0, InputDevice.SOURCE_TOUCHPAD, Source.UNIDENTIFIED_POINTER);
        expect(0, 0, InputDevice.SOURCE_TOUCHSCREEN, Source.OTHER);
        expect(0, 0, InputDevice.SOURCE_MOUSE, Source.UNIDENTIFIED_POINTER);
        System.out.println("DualSense Android source classification tests passed.");
    }

    private static void expect(int vendor, int product, int source, Source expected) {
        Source actual = DualSenseSignals.classify(vendor, product, source);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
