package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;

public final class Vita3kTrophyImportTest {
    private static final long NOW = 1800000000L;
    private static final Map<Integer, Vita3kTrophyMerge.Definition> SET = Map.of(
            0, new Vita3kTrophyMerge.Definition(4, false),
            32, new Vita3kTrophyMerge.Definition(3, true),
            127, new Vita3kTrophyMerge.Definition(2, false));
    private static ByteBuffer bytes(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
    private static void check(boolean success, String message) { if (!success) throw new AssertionError(message); }
    interface Task { void run() throws IOException; }
    private static void reject(Task test) throws IOException {
        try { test.run(); throw new AssertionError("Expected rejection"); }
        catch (IOException expected) {}
    }
    private static byte[] fixture() {
        byte[] source = new byte[Vita3kTrophyMerge.SOURCE_BYTES];
        source[4] = 1; // earned 0
        source[8] = 1; // earned 32
        source[24] = 1; // 32 is hidden
        var v = bytes(source);
        v.putInt(0, 0x12d5819a).putInt(40, 3).putInt(44, -1).putInt(48, 3);
        v.putInt(1136, 4).putInt(1136 + 32 * 4, 3).putInt(1136 + 127 * 4, 2);
        v.putLong(112, NOW - 100).putLong(112 + 32 * 8, NOW + 100);
        return source;
    }

    private static void writeTrp(java.nio.file.Path file, String xml) throws IOException {
        byte[] data = xml.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (var out = new java.io.RandomAccessFile(file.toFile(), "rw")) {
            out.setLength(0);
            out.writeInt(0xdca24d00);
            out.seek(16); out.writeInt(1); out.writeInt(64);
            out.seek(64); out.write("TROPCONF.SFM".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            out.seek(96); out.writeLong(128); out.writeLong(data.length);
            out.seek(128); out.write(data);
        }
    }
    public static void main(String[] args) throws Exception {
        String recorded = "Trophies: 1 imported, 0 already unlocked, 1 sets checked.";
        check(SetupTrophyStatus.display(recorded).equals(
                "Trophy setup totals (across runs): 1 imported, 0 already unlocked, 1 sets checked."),
                "persisted prior setup count is clearly cumulative");
        String pending = "Trophies will be checked in the background.";
        check(SetupTrophyStatus.display(pending).equals(pending) && SetupTrophyStatus.display("").isEmpty(),
                "pending and absent status are unchanged");
        byte[] source = fixture(), untouched = source.clone();
        byte[] original = new byte[Vita3kTrophyMerge.NATIVE_BYTES];
        original[0] = 'N'; original[1] = 'T'; original[2] = 'R'; original[3] = '1';
        original[4] = 1; original[19] = (byte) 128;
        bytes(original).putLong(20, Vita3kTrophyMerge.RTC_EPOCH + (NOW - 20) * 1000000L);
        bytes(original).putLong(20 + 127 * 8, 138L);
        var merged = Vita3kTrophyMerge.preview(source, original, SET, NOW);
        check(merged.added() == 1 && merged.duplicates() == 1 && merged.withoutDates() == 1
                && merged.earlierDates() == 1, "review counts");
        byte[] out = merged.nativeBytes();
        check(out[4] == 1 && out[8] == 1 && out[19] == (byte)128, "union; stock-only ID retained");
        check(bytes(out).getLong(20) == Vita3kTrophyMerge.RTC_EPOCH + (NOW - 100) * 1000000L, "correct earliest timestamp units");
        check(bytes(out).getLong(20 + 32 * 8) == 0 && bytes(out).getLong(20 + 127 * 8) == 138,
                "no date invention; unrelated stock ticks unchanged");
        check(Arrays.equals(source, untouched) && original[8] == 0, "preview did not write source or destination");
        check(!Vita3kTrophyMerge.preview(source, out, SET, NOW).changed(), "second preview is idempotent");
        reject(() -> Vita3kTrophyMerge.preview(source, original, Map.of(0, SET.get(0)), NOW));
        var wrongMetadata = source.clone(); wrongMetadata[24] = 0;
        reject(() -> Vita3kTrophyMerge.preview(wrongMetadata, original, SET, NOW));
        var badMagic = source.clone(); badMagic[0] = 0;
        reject(() -> Vita3kTrophyMerge.preview(badMagic, original, SET, NOW));
        var badId = source.clone(); badId[4] |= 2;
        reject(() -> Vita3kTrophyMerge.preview(badId, original, SET, NOW));
        reject(() -> Vita3kTrophyMerge.preview(Arrays.copyOf(source, source.length - 1), original, SET, NOW));
        reject(() -> Vita3kTrophyMerge.preview(Arrays.copyOf(source, source.length + 1), original, SET, NOW));
        reject(() -> Vita3kTrophyMerge.preview(source, new byte[4], SET, NOW));

        var root = Files.createTempDirectory("vita3k-trophies-synthetic-");
        String title = "PCSF99999";
        var fs = Files.createDirectories(root.resolve("games").resolve(title).resolve("fs"));
        var saves = new HostedSaves(root.toFile(), title);
        try (var running = saves.openSession()) {
            reject(() -> saves.openTrophyImportSession().close());
        }
        try (var importing = saves.openTrophyImportSession()) {
            reject(() -> saves.openSession().close());
        }
        var recovery = Files.createDirectory(fs.resolve(".savedata-recovery"));
        reject(() -> saves.openTrophyImportSession().close());
        check(Files.isDirectory(recovery) && Files.notExists(fs.resolve("savedata0")),
                "trophy import did not run save recovery");
        var active = Files.createDirectory(root.resolve("linked-profile"));
        var target = active.resolve("NPWR99999_00.dat");
        var another = Files.createDirectory(root.resolve("other-profile")).resolve(target.getFileName());
        var provider = root.resolve("TROPUSR.DAT");
        Files.write(provider, source);
        Files.write(target, original);
        Files.write(another, original);
        int[] calls = {0};
        reject(() -> TrophyImportStore.commit(target, original, merged, () -> {
            if (++calls[0] == 2) throw new IOException("cancelled before atomic commit");
        }));
        check(Arrays.equals(Files.readAllBytes(target), original), "cancel no target change");
        try(var files=Files.list(active)){check(files.noneMatch(e->e.getFileName().toString().startsWith(".import-trophies-")),
                "cancel cleaned owned staging; safety copy retained");}
        try(var copies=Files.list(active.resolve(".import-backups"))){
            var copy=copies.findFirst().orElseThrow();
            check(Arrays.equals(Files.readAllBytes(copy),original),"verified original trophy bytes backed up");
        }
        reject(() -> TrophyImportStore.commit(target, new byte[0], merged, () -> {}));
        TrophyImportStore.commit(target, original, merged, () -> {});
        check(Arrays.equals(Files.readAllBytes(target), out), "atomic merge bytes");
        var nativeMerge=Vita3kTrophyMerge.previewNative(out,original,SET,NOW);
        check(nativeMerge.added()==1&&nativeMerge.duplicates()>=1,"native-format union retains duplicate accounting");
        var wrong=out.clone();wrong[5]|=1;
        reject(()->Vita3kTrophyMerge.previewNative(wrong,original,SET,NOW));
        check(Arrays.equals(Files.readAllBytes(another), original), "other profile unchanged");
        check(Arrays.equals(Files.readAllBytes(provider), source), "source unchanged");
        TrophyImportStore.commit(target, out, Vita3kTrophyMerge.preview(source, out, SET, NOW), () -> {
            throw new AssertionError("No-op should not stage a write");
        });
        // First setup must not create a fake installed title, or put a second copy beside legacy default progress.
        reject(() -> SetupTrophyTarget.destination(root.resolve("unbuilt/fs"), "default", "NPWR99999_00"));
        var legacy = Files.createDirectory(fs.resolve("trophy"));
        var setupStock = SetupTrophyTarget.destination(fs, "default", "NPWR99999_00");
        check(setupStock.equals(legacy.resolve("NPWR99999_00.dat")), "legacy default remains authoritative");
        Files.write(setupStock, original);
        String linkedId = "11111111-2222-3333-4444-555555555555";
        var setupLinked = SetupTrophyTarget.destination(fs, linkedId, "NPWR99999_00");
        check(!Files.exists(setupLinked.getParent()), "review did not create a profile trophy folder");
        var linkedMerge = Vita3kTrophyMerge.preview(source, null, SET, NOW);
        TrophyImportStore.commit(setupLinked, null, linkedMerge, () -> {});
        // Simulate interruption after the atomic file write but before the setup journal records it.
        byte[] reopened = TrophyImportStore.read(SetupTrophyTarget.destination(fs, linkedId, "NPWR99999_00"));
        var retry = Vita3kTrophyMerge.preview(source, reopened, SET, NOW);
        check(!retry.changed() && retry.duplicates() == 2, "interrupted setup retry is merge-idempotent");
        check(Arrays.equals(Files.readAllBytes(setupStock), original), "linked setup preserved legacy stock trophies");
        Files.createDirectory(fs.resolve("trophy-default"));
        reject(() -> SetupTrophyTarget.destination(fs, "default", "NPWR99999_00"));
        check(Files.notExists(root.resolve("unbuilt")), "unsupported/unbuilt title stayed untouched");        // Linked-only path: exact title SFO identity and exact TRP set agree before a private trophy-only root.
        String linkedTitle = "PCSA12345", linkedSet = "NPWR12345_00";
        byte[] linkedSfo = linkedTitle.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        java.util.function.Function<byte[], String> titleDecoder =
                bytes -> new String(bytes, java.nio.charset.StandardCharsets.US_ASCII);
        check(SetupTrophyTarget.matchesTitle(linkedTitle, linkedSfo, titleDecoder), "linked SFO exact title");
        check(!SetupTrophyTarget.matchesTitle("PCSB12345", linkedSfo, titleDecoder), "wrong region/title refused");
        check(!SetupTrophyTarget.matchesTitle(linkedTitle, new byte[65537], titleDecoder), "oversized linked SFO refused");
        check(SetupTrophyTarget.unique(java.util.List.of(linkedTitle)) != null, "one exact linked candidate");
        check(SetupTrophyTarget.unique(java.util.List.of(linkedTitle, "PCSB12345")) == null, "ambiguous set deferred");
        check(SetupTrophyTarget.unique(java.util.List.of()) == null, "missing linked set deferred");
        var fixtureTrp = root.resolve("TROPHY.TRP");
        writeTrp(fixtureTrp, "<trophyconf><trophy id=\"000\" ttype=\"B\"/>"
                + "<trophy id=\"032\" ttype=\"S\" hidden=\"yes\"/><trophy id=\"127\" ttype=\"G\"/></trophyconf>");
        var freshDefinitions = TrophyCatalog.importDefinitionsFile(fixtureTrp);
        check(freshDefinitions.equals(SET), "linked TRP exact definitions");
        var freshMerge = Vita3kTrophyMerge.preview(source, null, freshDefinitions, NOW);
        var freshRoot = SetupTrophyTarget.ensureTrophyOnlyRoot(root, linkedTitle);
        var freshFs = freshRoot.resolve("fs");
        try (var locked = new HostedSaves(root.toFile(), linkedTitle).openTrophyImportSession()) {
            var freshTarget = SetupTrophyTarget.destination(freshFs, "default", linkedSet);
            TrophyImportStore.commit(freshTarget, null, freshMerge, () -> {});
            check(Arrays.equals(TrophyImportStore.read(freshTarget), freshMerge.nativeBytes()), "linked-only import before any build");
        }
        check(Files.notExists(freshFs.resolve("app0")) && Files.notExists(freshRoot.resolve("modules")),
                "link-only import did not fabricate an installed game");
        writeTrp(fixtureTrp, "<trophyconf><trophy id=\"000\" ttype=\"G\"/></trophyconf>");
        reject(() -> Vita3kTrophyMerge.preview(source, null, TrophyCatalog.importDefinitionsFile(fixtureTrp), NOW));        writeTrp(fixtureTrp, "<trophyconf><trophy id=\"000\" ttype=\"B\"/><trophy id=\"000\" ttype=\"B\"/></trophyconf>");
        reject(() -> TrophyCatalog.importDefinitionsFile(fixtureTrp));
        System.out.println("Vita3K trophy schema, linked-only setup routing and atomic import: passed.");
    }
}
