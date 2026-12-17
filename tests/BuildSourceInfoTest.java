package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Synthetic metadata and ZIPs only. */
public final class BuildSourceInfoTest {
    private static final String SFO = "sce_sys/param.sfo";
    private static final byte[] BOOT = new byte[1];

    public static void main(String[] args) throws Exception {
        byte[] title = sfo("PCSE00240", "Fixture Game", "01.02");
        Game want = new Game("PCSE00240", "Fixture Game", "01.02");
        require(BuildSourceInfo.identify(title).equals(want), "folder metadata");
        require(read(Map.of(SFO, title, "eboot.bin", BOOT)).equals(want), "flat ZIP");
        Map<String, byte[]> wrapped = new LinkedHashMap<>();
        wrapped.put("nativ-data.txt", new byte[1]);
        wrapped.put("app0/eboot.bin", BOOT);
        wrapped.put("app0/" + SFO, title);
        require(read(wrapped).equals(want), "Project Nativ-style ZIP");
        Game cleaned = BuildSourceInfo.identify(sfo("PCSE00240", "Fixture\n\u202EGame", "not-a-version"));
        require(cleaned.name().equals("Fixture  Game") && cleaned.version().isEmpty(), "clean UI metadata");
        rejects(() -> BuildSourceInfo.identify(sfo("INVALID", "Fixture", "1.00")));
        rejects(() -> BuildSourceInfo.identify(new byte[12]));
        rejects(() -> read(Map.of(SFO, title)));
        rejects(() -> read(Map.of(SFO, title, "app0/" + SFO, title, "eboot.bin", BOOT)));
        rejects(() -> read(Map.of("app0/" + SFO, title, "eboot.bin", BOOT)));
        rejects(() -> read(Map.of(SFO, title, "eboot.bin", BOOT, "app0/eboot.bin", BOOT)));
        rejects(() -> read(Map.of(SFO, new byte[128 * 1024 + 1], "eboot.bin", BOOT)));
        byte[] arm = BOOT_ELF();
        require(check(Map.of(SFO, title, "eboot.bin", arm), "PCSE00240", true) == VitaExecutable.RAW_ELF,
                "preflight accepts matching Vita ARM ELF");
        require(check(Map.of("eboot.bin", arm), "PCSE00240", false) == VitaExecutable.RAW_ELF,
                "fixed profiles can still use old exports without SFO metadata");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT, "eboot.bin.elf", arm),
                "PCSE00240", true) == VitaExecutable.SIDECAR_ELF, "recognize an ELF sidecar");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT, "sce_pfs/marker", BOOT),
                "PCSE00240", true) == VitaExecutable.PFS, "recognize encrypted PFS ZIP inputs");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT), "PCSE00240", true) == VitaExecutable.INVALID,
                "reject malformed executable header");
        rejects(() -> check(Map.of(SFO, title, "eboot.bin", arm), "PCSA00011", true));
        rejects(() -> check(Map.of("eboot.bin", arm), "PCSE00240", true));
        reviewGameUpdate();
        System.out.println("First-build source detection and ZIP preflight tests passed.");
    }

    private static void reviewGameUpdate() throws Exception {
        var root = Files.createTempDirectory("vita-update-metadata-fixture-");
        String id = "PCSE00240";
        String content = "FIXTURE-PCSE00240-00001";
        try {
            var absent = GameUpdateReview.installed(root, id, false);
            require(!absent.prepared() && !absent.recovering() && absent.revision() == null,
                    "unprepared title does not infer a version");
            var meta = root.resolve("fs/app0/sce_sys/param.sfo");
            Files.createDirectories(meta.getParent());
            Files.write(meta, sfo(id, "Fixture", "01.09", "gd", content));
            var installed = GameUpdateReview.installed(root, id, true);
            require(installed.revision().version().equals("01.09"), "read installed app revision from prepared metadata");
            var stock = PatchPlanPresentation.readStock(root.resolve("fs/app0"), id);
            require(stock != null && stock.version().equals("01.00") && stock.appVersion().equals("01.09"),
                    "patch preview distinguishes SFO version and app revision");
            require(PatchPlanPresentation.readStock(root.resolve("fs/app0"), "PCSF00016") == null,
                    "unknown patch source when prepared metadata is for another title");
            var next = GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gp", content));
            require(GameUpdateReview.compare(id, installed, next) == GameUpdateReview.Candidate.REVIEWED,
                    "newer matching title metadata");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.9", "gp", content)))
                    == GameUpdateReview.Candidate.NOT_NEWER, "compare revisions numerically");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gd", content)))
                    == GameUpdateReview.Candidate.NOT_UPDATE, "base-game package is not an update");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo("PCSF00016", "Fixture", "01.10", "gp", content)))
                    == GameUpdateReview.Candidate.WRONG_TITLE, "wrong regional title ID");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gp", "OTHER-EDITION")))
                    == GameUpdateReview.Candidate.WRONG_EDITION, "same title with a different content ID");
            require(GameUpdateReview.compare(id, installed, null) == GameUpdateReview.Candidate.UNVERIFIED,
                    "missing provider metadata remains unknown");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "bogus", "gp", content)))
                    == GameUpdateReview.Candidate.UNVERIFIED, "unknown version is never treated as newer");
            Files.createDirectory(root.resolve(".update"));
            var recovering = GameUpdateReview.installed(root, id, true);
            require(recovering.recovering() && recovering.revision() == null, "do not report in-flight swap as installed");
            require(Files.isDirectory(root.resolve(".update")), "preview does not run recovery");
            Files.delete(root.resolve(".update"));
            Files.write(meta, sfo("PCSF00016", "Fixture", "01.10", "gd", content));
            require(GameUpdateReview.installed(root, id, true).revision() == null, "mismatched prepared metadata stays unavailable");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static byte[] sfo(String id, String name, String version) {
        return sfo(id, name, version, "", "");
    }

    private static byte[] sfo(String id, String name, String version, String category, String contentId) {
        String[] names = {"TITLE_ID", "TITLE", "VERSION", "APP_VER", "CATEGORY", "CONTENT_ID"};
        String[] values = {id, name, "01.00", version, category, contentId};
        int keyStart = 20 + 16 * names.length;
        int valueStart = keyStart;
        for (String key : names) valueStart += key.length() + 1;
        ByteBuffer bytes = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(0, 0x46535000).putInt(8, keyStart).putInt(12, valueStart).putInt(16, names.length);
        int keyOffset = 0, valueOffset = 0;
        for (int i = 0; i < names.length; i++) {
            byte[] key = (names[i] + "\0").getBytes(StandardCharsets.US_ASCII);
            byte[] value = (values[i] + "\0").getBytes(StandardCharsets.UTF_8);
            int entry = 20 + i * 16;
            bytes.putShort(entry, (short) keyOffset).putInt(entry + 4, value.length).putInt(entry + 12, valueOffset);
            bytes.position(keyStart + keyOffset).put(key);
            bytes.position(valueStart + valueOffset).put(value);
            keyOffset += key.length;
            valueOffset += value.length;
        }
        return java.util.Arrays.copyOf(bytes.array(), valueStart + valueOffset);
    }

    private static byte[] BOOT_ELF() {
        byte[] bytes = new byte[52];
        byte[] prefix = {0x7f, 'E', 'L', 'F', 1, 1, 1};
        System.arraycopy(prefix, 0, bytes, 0, prefix.length);
        bytes[18] = 40;
        return bytes;
    }

    private static Game read(Map<String, byte[]> entries) throws IOException {
        return withZip(entries, BuildSourceInfo::readZip);
    }

    private static VitaExecutable check(Map<String, byte[]> entries, String title, boolean requireMetadata)
            throws IOException {
        return withZip(entries, zip -> BuildSourceInfo.checkZip(zip, title, requireMetadata));
    }

    private interface ReadZip<T> { T run(ZipFile zip) throws IOException; }

    private static <T> T withZip(Map<String, byte[]> entries, ReadZip<T> read) throws IOException {
        var file = Files.createTempFile("vita-source-info-test-", ".zip");
        try {
            try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
                for (var entry : entries.entrySet()) {
                    out.putNextEntry(new ZipEntry(entry.getKey()));
                    out.write(entry.getValue());
                    out.closeEntry();
                }
            }
            try (ZipFile zip = new ZipFile(file.toFile())) {
                return read.run(zip);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private interface Checked { void run() throws IOException; }

    private static void rejects(Checked input) throws Exception {
        try {
            input.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Invalid game input was accepted");
    }

    private static void require(boolean value, String caseName) {
        if (!value) throw new AssertionError(caseName);
    }
}
