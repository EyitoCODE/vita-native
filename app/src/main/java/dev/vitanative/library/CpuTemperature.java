package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/** Read-only fallback for CPU zones that are readable to an ordinary app. */
final class CpuTemperature {
    private static final Pattern CPU = Pattern.compile("(?:cpu|cpuss)(?:[-_]\\d+)*|cpu[-_]thermal|mtktscpu");

    private static final Pattern GPU = Pattern.compile("(?:gpu|gpuss|kgsl|mali)(?:[-_]\\d+)*|gpu[-_]thermal|mtktsgpu");

    static float read(Path root) { return readNamed(root, CPU); }
    static float readGpu(Path root) { return readNamed(root, GPU); }
    private static float readNamed(Path root, Pattern sensor) {
        float hottest = Float.NEGATIVE_INFINITY;
        try (var zones = Files.newDirectoryStream(root, "thermal_zone*")) {
            for (Path zone : zones) {
                try {
                    String label = readSmall(zone.resolve("type")).trim().toLowerCase(Locale.ROOT);
                    if (!sensor.matcher(label).matches()) continue;
                    int milliC = Integer.parseInt(readSmall(zone.resolve("temp")).trim());
                    if (milliC >= 1000 && milliC <= 150_000) hottest = Math.max(hottest, milliC / 1000f);
                } catch (IOException | NumberFormatException | SecurityException unreadable) {
                    // Missing, restricted and invalid zones do not provide a CPU reading.
                }
            }
        } catch (IOException | SecurityException | java.nio.file.DirectoryIteratorException unreadable) {
            return Float.NaN;
        }
        return Float.isFinite(hottest) ? hottest : Float.NaN;
    }

    private static String readSmall(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64];
            int count = input.read(buffer);
            return count < 0 ? "" : new String(buffer, 0, count, StandardCharsets.US_ASCII);
        }
    }
}
