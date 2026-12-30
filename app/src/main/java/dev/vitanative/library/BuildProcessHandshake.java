package dev.vitanative.library;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** Starts a build process only after receiving a valid isolated process-group acknowledgement. */
final class BuildProcessHandshake {
    private static final String PREFIX = "VITA_GROUP ";
    private static final int MAX_LINE_LENGTH = PREFIX.length() + 10;
    private static final String FAILURE = "Could not start an isolated Android build process.";

    private BuildProcessHandshake() {}

    @FunctionalInterface
    interface GroupRegistration { void register(int group) throws IOException; }

    @FunctionalInterface
    interface CancellationCheck { void verify() throws IOException; }

    static void start(Reader input, OutputStream permit, GroupRegistration registration,
                      CancellationCheck cancellation) throws IOException {
        int group = readGroup(input);
        registration.register(group);
        cancellation.verify();
        try (permit) {
            permit.write("start\n".getBytes(StandardCharsets.US_ASCII));
        }
    }

    static int readGroup(Reader input) throws IOException {
        var line = new StringBuilder(MAX_LINE_LENGTH);
        for (;;) {
            int ch = input.read();
            if (ch == -1) throw new IOException(FAILURE);
            if (ch == '\n') break;
            if (ch == '\r') {
                if (input.read() != '\n') throw new IOException(FAILURE);
                break;
            }
            if (line.length() == MAX_LINE_LENGTH) throw new IOException(FAILURE);
            line.append((char) ch);
        }
        if (!line.toString().startsWith(PREFIX) || line.length() <= PREFIX.length()
                || line.charAt(PREFIX.length()) == '0')
            throw new IOException(FAILURE);
        long group = 0;
        for (int i = PREFIX.length(); i < line.length(); i++) {
            char digit = line.charAt(i);
            if (digit < '0' || digit > '9') throw new IOException(FAILURE);
            group = group * 10 + digit - '0';
            if (group > Integer.MAX_VALUE) throw new IOException(FAILURE);
        }
        if (group <= 1) throw new IOException(FAILURE);
        return (int) group;
    }
}
