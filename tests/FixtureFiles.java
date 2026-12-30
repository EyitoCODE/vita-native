package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Small synthetic fixture strings, usable on both the host JVM and Android API 30. */
final class FixtureFiles {
    private FixtureFiles() {}

    static Path write(Path path, String value) throws IOException {
        return Files.write(path, value.getBytes(StandardCharsets.UTF_8));
    }

    static boolean same(Path left, Path right) throws IOException {
        return java.util.Arrays.equals(Files.readAllBytes(left), Files.readAllBytes(right));
    }

    static byte[] bytes(java.io.InputStream input) throws IOException {
        var result = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = input.read(buffer)) >= 0; ) {
            if (n == 0) throw new IOException("Empty fixture read");
            result.write(buffer, 0, n);
        }
        return result.toByteArray();
    }

    static String read(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
