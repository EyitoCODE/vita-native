package dev.vitanative.library;

import java.util.Arrays;
import java.util.Objects;

/** Validates the recompiled guest's packed module_start arguments on both
 * sides of the private Android process boundary. It is not launch authority. */
final class GameExecArguments {
    static final int MAX_ARGUMENTS = 64;
    static final int MAX_TEXT_BYTES = 1024;
    static final int MAX_PACKED_BYTES = MAX_ARGUMENTS + MAX_TEXT_BYTES;
    private final int count;
    private final byte[] packed;

    private GameExecArguments(int count, byte[] packed) {
        this.count = count;
        this.packed = packed;
    }

    static GameExecArguments fromNative(int count, byte[] input) {
        Objects.requireNonNull(input);
        if (count < 0 || count > MAX_ARGUMENTS || input.length > MAX_PACKED_BYTES
                || input.length < count || input.length - count > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("Guest launch arguments exceed their bounds");
        }
        byte[] bytes = input.clone();
        int ends = 0;
        for (byte value : bytes) if (value == 0) ends++;
        if (ends != count || (bytes.length != 0 && bytes[bytes.length - 1] != 0)) {
            throw new IllegalArgumentException("Guest launch arguments are not terminated");
        }
        return new GameExecArguments(count, bytes);
    }

    // Use the same byte contract as the receiving Android runtime. Do not use
    // HexFormat: this app also supports Android 13's older Java runtime.
    String startupHex() {
        final String digits = "0123456789abcdef";
        char[] hex = new char[packed.length * 2];
        for (int i = 0; i < packed.length; i++) {
            int value = packed[i] & 255;
            hex[2 * i] = digits.charAt(value >>> 4);
            hex[2 * i + 1] = digits.charAt(value & 15);
        }
        return new String(hex);
    }

    int count() { return count; }
    byte[] packed() { return Arrays.copyOf(packed, packed.length); }
}
