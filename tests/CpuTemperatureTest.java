package dev.vitanative.library;

import java.nio.file.Files;
import java.nio.file.Path;

public final class CpuTemperatureTest {
    private static void zone(Path root, int n, String label, String value) throws Exception {
        Path zone = Files.createDirectory(root.resolve("thermal_zone" + n));
        FixtureFiles.write(zone.resolve("type"), label);
        FixtureFiles.write(zone.resolve("temp"), value);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("vita-cpu-fixture");
        try {
            zone(dir, 0, "battery", "95000");
            zone(dir, 1, "aoss-0", "99000");
            zone(dir, 2, "cpu-1-4", "35400");
            zone(dir, 3, "cpuss-0", "42200");
            zone(dir, 4, "cpu-0-2", "broken");
            zone(dir, 5, "cpu-0-3", "0");
            if (Math.abs(CpuTemperature.read(dir) - 42.2f) > 0.01f) throw new AssertionError("Wrong CPU zone");
            Files.delete(dir.resolve("thermal_zone2/temp"));
            Files.delete(dir.resolve("thermal_zone3/temp"));
            if (!Float.isNaN(CpuTemperature.read(dir))) throw new AssertionError("Unavailable data was relabeled");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }
}
