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
        mappingConflicts();
        System.out.println("DualSense Android source and controller mapping tests passed.");
    }

    private static void mappingConflicts() {
        var cross = new ControllerMapping.Binding("cross", "Cross", "south");
        var circle = new ControllerMapping.Binding("circle", "Circle", "east");
        var rear = new ControllerMapping.Binding("rear", "Rear touch cursor", "east");
        var other = new ControllerMapping.Binding("L", "L", "none");
        var bindings = java.util.List.of(cross, circle, rear, other);
        if (!ControllerMapping.duplicates(bindings).get("east").equals(java.util.List.of(circle, rear)))
            throw new AssertionError("Duplicate actions must remain visible in order");
        if (!ControllerMapping.owners(bindings, "circle", "east").equals(java.util.List.of(rear))
                || !ControllerMapping.owners(bindings, "cross", "none").isEmpty())
            throw new AssertionError("Exclude the chosen action and unassigned inputs");
        var changes = ControllerMapping.capture(bindings, "cross", "east");
        if (!changes.equals(java.util.List.of(new ControllerMapping.Move(circle, "south"),
                new ControllerMapping.Move(rear, "none"), new ControllerMapping.Move(cross, "east"))))
            throw new AssertionError("Preview must exactly describe all affected actions");
        if (!ControllerMapping.capture(bindings, "cross", "south").isEmpty())
            throw new AssertionError("Capturing its current button must not modify bindings");
        if (!ControllerMapping.capture(bindings, "cross", "north").equals(
                java.util.List.of(new ControllerMapping.Move(cross, "north"))))
            throw new AssertionError("Assigning an unused button should not touch another action");
    }

    private static void expect(int vendor, int product, int source, Source expected) {
        Source actual = DualSenseSignals.classify(vendor, product, source);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
