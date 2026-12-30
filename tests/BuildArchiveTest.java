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
            FixtureFiles.write(modules.resolve("game.img"), "test image");
            FixtureFiles.write(modules.resolve("libguest.so"), "test native module");
            var output = new ByteArrayOutputStream();
            HostedBuildArchive.write(output, modules, GAME, mac(12));
            byte[] zip = output.toByteArray();
            HostedBuildArchive.read(new ByteArrayInputStream(zip), stage, GAME, mac(12));
            if (!FixtureFiles.same(modules.resolve("libguest.so"), stage.resolve("libguest.so"))) {
                throw new AssertionError("Restored module differs");
            }
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(zip), null, GAME, mac(44)), "another");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(zip), null, "PCSE00244", mac(12)), "different");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(rewrite(zip, "game.img", false)),
                    null, GAME, mac(12)), "changed");
            rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(rewrite(zip, "../game.img", true)),
                    null, GAME, mac(12)), "intact");
            checkCompatibility(temp, modules);
            byte[] pup = "SCEUF\0\0".getBytes(StandardCharsets.US_ASCII);
            try (var input = new BufferedInputStream(new ByteArrayInputStream(pup))) {
                if (!FirmwareArchive.isPup(input) || input.read() != 'S') throw new AssertionError("PUP detection");
            }
            rejected(() -> FirmwareArchive.readZip(singleEntry("PSVUPDAT.PUP", pup)), "leaves it encrypted");
            rejected(() -> FirmwareArchive.readZip(singleEntry("vs0/libc.suprx.elf", new byte[0])), "directly");
            for (String valid : args) {
                try (var input = Files.newInputStream(java.nio.file.Paths.get(valid))) {
                    FirmwareArchive.readZip(input);
                }
            }
            System.out.println("Build archive and firmware picker checks passed");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }

    private static void checkCompatibility(Path temp, Path modules) throws Exception {
        String title = "PCSE00240";
        Path game = Files.createDirectory(temp.resolve("game"));
        Path sfo = Files.createDirectory(game.resolve("sce_sys")).resolve("param.sfo");
        Path raw = game.resolve("eboot.bin");
        Path sidecar = game.resolve("eboot.bin.elf");
        Path runtime = temp.resolve("runtime.so");
        Files.write(raw, elf(1));
        Files.write(sidecar, elf(2));
        Files.write(sfo, sfo(1));
        FixtureFiles.write(runtime, "runtime A");
        if (!VitaExecutable.requireElf(null, game).equals(sidecar)) throw new AssertionError("Sidecar not selected");
        String legacy = BuildArchiveIdentity.legacy(game, title);
        var original = java.security.MessageDigest.getInstance("SHA-256");
        original.update(elf(1));
        original.update(sfo(1));
        String expectedLegacy = title + "/" + java.util.Base64.getEncoder().encodeToString(original.digest());
        if (!legacy.equals(expectedLegacy)) throw new AssertionError("Legacy fingerprint changed");
        String current = identity(game, runtime);
        byte[] oldZip = archive(modules, legacy);
        Path marker = modules.resolve(BuildArchiveIdentity.MARKER);
        FixtureFiles.write(marker, current + "\n");
        byte[] newZip = archive(modules, current);
        Path stage = Files.createDirectory(temp.resolve("strict-stage"));
        var matched = HostedBuildArchive.read(new ByteArrayInputStream(newZip), stage, current, legacy, mac(12));
        if (!matched.equals(current)) throw new AssertionError("New backup failed with matching inputs");
        BuildArchiveIdentity.checkMarker(stage, current);
        if (!HostedBuildArchive.read(new ByteArrayInputStream(oldZip), null, current, legacy, mac(12)).equals(legacy))
            throw new AssertionError("Legacy backup failed with matching inputs");

        if (!HostedBuildArchive.read(new ByteArrayInputStream(oldZip), null, null, legacy, mac(12)).equals(legacy))
            throw new AssertionError("Legacy backup incorrectly requires v2 inputs");
        rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(newZip), null, null, legacy, mac(12)), "different");

        Files.write(sidecar, elf(3));
        if (!legacy.equals(BuildArchiveIdentity.legacy(game, title)))
            throw new AssertionError("Expected legacy sidecar blind spot");
        rejectMismatch(newZip, game, runtime, legacy);
        Files.write(sidecar, elf(2));
        Files.write(sfo, sfo(2));
        if (legacy.equals(BuildArchiveIdentity.legacy(game, title)))
            throw new AssertionError("Legacy ignored update metadata");
        rejectMismatch(newZip, game, runtime, BuildArchiveIdentity.legacy(game, title));
        Files.write(sfo, sfo(1));
        FixtureFiles.write(runtime, "runtime B");
        rejectMismatch(newZip, game, runtime, legacy);
        FixtureFiles.write(runtime, "runtime A");
        Files.delete(sidecar);
        if (!VitaExecutable.requireElf(null, game).equals(raw)) throw new AssertionError("Raw ELF not selected");
        rejectMismatch(newZip, game, runtime, legacy);
        rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(newZip), null, current, legacy, mac(13)), "another");
        FixtureFiles.write(stage.resolve(BuildArchiveIdentity.MARKER), legacy + "\n");
        rejected(() -> BuildArchiveIdentity.checkMarker(stage, current), "different");
    }

    private static String identity(Path game, Path runtime) throws IOException {
        return BuildArchiveIdentity.current(game, VitaExecutable.requireElf(null, game), runtime, "PCSE00240");
    }

    private static void rejectMismatch(byte[] zip, Path game, Path runtime, String legacy) throws Exception {
        rejected(() -> HostedBuildArchive.read(new ByteArrayInputStream(zip), null, identity(game, runtime),
                legacy, mac(12)), "different");
    }

    private static byte[] archive(Path modules, String id) throws Exception {
        var out = new ByteArrayOutputStream();
        HostedBuildArchive.write(out, modules, id, mac(12));
        return out.toByteArray();
    }

    private static byte[] elf(int tail) {
        byte[] bytes = new byte[53];
        bytes[0] = 0x7f;
        bytes[1] = 'E';
        bytes[2] = 'L';
        bytes[3] = 'F';
        bytes[4] = bytes[5] = bytes[6] = 1;
        bytes[18] = 40;
        bytes[52] = (byte) tail;
        return bytes;
    }

    private static byte[] sfo(int marker) {
        var b = java.nio.ByteBuffer.allocate(49).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x46535000).putInt(8, 36).putInt(12, 45).putInt(16, 1).putInt(24, 3);
        ((java.nio.Buffer) b).position(36);
        b.put("CATEGORY\0gp\0".getBytes(StandardCharsets.US_ASCII)).put((byte) marker);
        return b.array();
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
                else target.write(FixtureFiles.bytes(source));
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
