package dev.vitanative.library;

import android.view.InputDevice;
import static dev.vitanative.library.DualSenseSignals.Source;

public final class DualSenseSignalsTest {
    public static void main(String[] args) {
        int[] shortcuts = {1, 2, 3, 3, 0};
        if (!GameplayHotkeys.uniqueSwap(shortcuts, 1, 2) || GameplayHotkeys.uniqueSwap(shortcuts, 1, 1)
                || GameplayHotkeys.uniqueSwap(shortcuts, 3, 1) || GameplayHotkeys.uniqueSwap(shortcuts, 1, 3)
                || GameplayHotkeys.uniqueSwap(shortcuts, 0, 1)) throw new AssertionError("Ambiguous host swap");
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
        int[] before = new int[60];
        before[9] = 1; before[11] = 3; before[12] = 2; before[13] = 4;
        int[] next = before.clone();
        next[9] = 2;
        var conflict = ControllerMapping.overlaps(next).get(0);
        var cleared = ControllerMapping.replace(next, conflict.first());
        if (cleared[9] != 0 || cleared[11] != 0 || cleared[13] != 4 || next[9] != 2)
            throw new AssertionError("A chord is replaced together");
        var swapped = ControllerMapping.swap(before, next, conflict);
        if (swapped == null || swapped[12] != 1 || swapped[14] != 3 || swapped[13] != 4
                || swapped[9] != 2 || swapped[11] != 0 || !ControllerMapping.overlaps(swapped).isEmpty())
            throw new AssertionError("Whole chord swap");
        int[] opposite = before.clone();
        opposite[12] = 3;
        if (!java.util.Arrays.equals(swapped, ControllerMapping.swap(before, opposite,
                ControllerMapping.overlaps(opposite).get(0)))) throw new AssertionError("Swap via chord modifier");
        next[9] = 4;
        if (ControllerMapping.swap(before, next, ControllerMapping.overlaps(next).get(0)) != null)
            throw new AssertionError("An alternate cannot hold a chord");
        before[11] = next[11] = 0;
        swapped = ControllerMapping.swap(before, next, ControllerMapping.overlaps(next).get(0));
        if (swapped == null || swapped[13] != 1 || swapped[12] != 2 || !ControllerMapping.overlaps(swapped).isEmpty())
            throw new AssertionError("Alternate swap");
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
