package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** No firmware assets are required for the rejection checks or stored in the test tree. */
public final class FirmwareArchiveTest {
    public static void main(String[] args) throws IOException {
        require(args.length == 0 || args.length == 2, "Pass both local firmware fixtures, or neither");
        if (args.length == 2) {
            roundTrip(Path.of(args[0]), 4);
            roundTrip(Path.of(args[1]), 7);
            System.out.println("Local four- and seven-module firmware round trips passed.");
        }

        rejected(zip(Map.of("firmware.pup", new byte[0])), "PUP");
        rejected(zip(Map.of("notes.txt", new byte[0])), null);
        rejected(zip(Map.of("libc.suprx.elf", new byte[2 * 1024 * 1024 + 1])),
                "Unsupported firmware module libc.suprx.elf");
        System.out.println("Firmware archive rejection checks passed.");
    }

    private static void roundTrip(Path path, int count) throws IOException {
        var source = Files.readAllBytes(path);
        var expected = files(source);
        require(expected.size() == count, "Wrong local fixture shape");
        var archive = FirmwareArchive.readZip(new ByteArrayInputStream(source));
        var written = new ByteArrayOutputStream();
        archive.writeZip(written);
        byte[] exported = written.toByteArray();
        var reread = FirmwareArchive.readZip(new ByteArrayInputStream(exported));
        var restored = new ByteArrayOutputStream();
        reread.writeZip(restored);
        var actual = files(restored.toByteArray());
        require(actual.keySet().equals(expected.keySet()), "Round trip changed the file list");
        expected.forEach((name, bytes) -> require(Arrays.equals(bytes, actual.get(name)),
                "Round trip changed " + name));

        if (count == 7) {
            var bad = new LinkedHashMap<>(expected);
            var modified = bad.get("libpvf.suprx.elf").clone();
            modified[0] ^= 1;
            bad.put("libpvf.suprx.elf", modified);
            rejected(zip(bad), "Unsupported firmware module libpvf.suprx.elf");
            bad = new LinkedHashMap<>(expected);
            bad.put("notes.txt", new byte[0]);
            rejected(zip(bad), null);
        }
    }

    private static Map<String, byte[]> files(byte[] bytes) throws IOException {
        var result = new LinkedHashMap<String, byte[]>();
        try (var stream = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                require(result.put(entry.getName(), stream.readNBytes(2 * 1024 * 1024 + 1)) == null,
                        "Duplicate fixture name");
            }
        }
        return result;
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                stream.putNextEntry(new ZipEntry(file.getKey()));
                stream.write(file.getValue());
                stream.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void rejected(byte[] bytes, String expected) throws IOException {
        try {
            FirmwareArchive.readZip(new ByteArrayInputStream(bytes));
        } catch (IOException error) {
            require(expected == null || error.getMessage().contains(expected),
                    "Unexpected rejection: " + error.getMessage());
            return;
        }
        throw new AssertionError("Invalid archive was accepted");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
