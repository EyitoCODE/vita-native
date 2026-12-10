package dev.vitanative.library;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class BuildArchiveTest {
    private static final String GAME = "PCSE00240/fixture-executable";

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("vita-native-build-test");
        try {
            Path modules = Files.createDirectory(temp.resolve("modules"));
            Path stage = Files.createDirectory(temp.resolve("stage"));
            Files.writeString(modules.resolve("game.img"), "test image");
            Files.writeString(modules.resolve("libguest.so"), "test native module");
            var output = new ByteArrayOutputStream();
            HostedBuildArchive.write(output, modules, GAME, mac(12));
            byte[] zip = output.toByteArray();
            HostedBuildArchive.read(new ByteArrayInputStream(zip), stage, GAME, mac(12));
            if (Files.mismatch(modules.resolve("libguest.so"), stage.resolve("libguest.so")) != -1) {
                throw new AssertionError("Restored module differs");
            }
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(zip), null, GAME, mac(44)), "another");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(zip), null, "PCSE00244", mac(12)), "different");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(rewrite(zip, "game.img", false)),
                    null, GAME, mac(12)), "changed");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(rewrite(zip, "../game.img", true)),
                    null, GAME, mac(12)), "intact");
            byte[] pup = "SCEUF\0\0".getBytes(StandardCharsets.US_ASCII);
            try (var input = new BufferedInputStream(new ByteArrayInputStream(pup))) {
                if (!FirmwareArchive.isPup(input) || input.read() != 'S') throw new AssertionError("PUP detection");
            }
            rejected(() -> FirmwareArchive.readZip(singleEntry("PSVUPDAT.PUP", pup)), "leaves it encrypted");
            rejected(() -> FirmwareArchive.readZip(singleEntry("vs0/libc.suprx.elf", new byte[0])), "directly");
            for (String valid : args) {
                try (var input = Files.newInputStream(Path.of(valid))) {
                    FirmwareArchive.readZip(input);
                }
            }
            System.out.println("Build archive and firmware picker checks passed");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static Mac mac(int fill) throws Exception {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) fill);
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac;
    }

    private static ByteArrayInputStream singleEntry(String name, byte[] value) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(value);
        }
        return new ByteArrayInputStream(output.toByteArray());
    }

    private static byte[] rewrite(byte[] bytes, String replacementName, boolean keepData) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var source = new ZipInputStream(new ByteArrayInputStream(bytes));
             var target = new ZipOutputStream(output)) {
            for (var entry = source.getNextEntry(); entry != null; entry = source.getNextEntry()) {
                boolean testEntry = entry.getName().equals("game.img");
                target.putNextEntry(new ZipEntry(testEntry ? replacementName : entry.getName()));
                if (testEntry && !keepData) target.write(42);
                else source.transferTo(target);
                target.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private static void rejected(CheckedOperation operation, String detail) throws Exception {
        try {
            operation.run();
        } catch (IOException expected) {
            if (expected.getMessage().contains(detail)) return;
            throw expected;
        }
        throw new AssertionError("Unexpected acceptance");
    }

    private interface CheckedOperation {
        void run() throws Exception;
    }
}
