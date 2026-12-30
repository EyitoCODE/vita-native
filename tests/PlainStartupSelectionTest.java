package dev.vitanative.library;
import java.io.*;
import static dev.vitanative.library.PlainStartupSelection.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

final class PlainStartupSelectionTest {
    static final String TITLE = "PCSE99998", VERSION = "01.00";
    private static final PreparedBuildRequest.Checkpoint CHECK = () -> {};
    private static final PreparedPlay.Edition EDITION = new PreparedPlay.Edition(TITLE, VERSION, 2, "a".repeat(64));
    private static final List<PlainStartupSelection.Pick> PICKS=List.of(
      pick("libc","GAME"),pick("libgxm_es4","FIRMWARE"),pick("libgpu_es4","FIRMWARE"),pick("libfios2","GAME"),pick("libult","GAME"));
    private static PlainStartupSelection.Pick pick(String n,String o){return new PlainStartupSelection.Pick(n,PlainStartupSelection.Origin.valueOf(o));}
    private static void require(boolean b){if(!b)throw new AssertionError();}
    interface Check{void run()throws Exception;}
    private static void reject(Check check)throws Exception{
       try{check.run();throw new AssertionError("Expected rejection");}
       catch(IOException|IllegalArgumentException e){}
    }
    static byte[] elf(int tag) {
       ByteBuffer b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
       b.put(new byte[]{0x7f,'E','L','F',1,1,1});
       b.putShort(16,(short)0xfe04).putShort(18,(short)40).putInt(20,1).putInt(24,0)
        .putInt(28,52).putShort(40,(short)52).putShort(42,(short)32).putShort(44,(short)1);
       b.putInt(52,1).putInt(56,128).putInt(68,128).putInt(72,128).putInt(76,5).put(255,(byte)tag);
       return b.array();
    }

    // The synthetic source never goes through a production trust exception. Only this test constructs
    // an in-memory fixture to exercise extraction, binding and the actual compiler argument builder.
    static FirmwareArchive synthetic(boolean extras) throws Exception {
        var files = new HashMap<String, byte[]>();
        for (int i = 0; i < ORDER.size(); i++) {
            String slot = ORDER.get(i);
            if (!slot.equals("libult") && (i < 4 || extras))
                files.put(PreparedBuildRequest.startupFirmwareFilename(slot), elf(10 + i));
        }
        var ctor = FirmwareArchive.class.getDeclaredConstructor(Map.class);
        ctor.setAccessible(true);
        return ctor.newInstance(files);
    }

    static Map<String,byte[]> source() {
        var files = new LinkedHashMap<String,byte[]>();
        files.put("eboot.bin.elf", elf(1));
        files.put("sce_sys/param.sfo", BuildSourceInfoTest.sfo(TITLE, "Synthetic", VERSION));
        files.put("sce_module/libc.suprx.elf", elf(2));
        files.put("sce_module/libfios2.suprx.elf", elf(3));
        files.put("sce_module/libult.suprx.elf", elf(4));
        files.put("sce_module/extra.suprx.elf", elf(5));
        files.put("assets/fixture.dat", new byte[135000]);
        return files;
    }

    static void writeTree(Path dir, Map<String,byte[]> contents) throws IOException {
        for (var e : contents.entrySet()) {
            Path file = dir.resolve(e.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, e.getValue(), StandardOpenOption.CREATE_NEW);
        }
    }

    static Path zip(Path root, Map<String,byte[]> files, String prefix) throws IOException {
        Path input = Files.createTempFile(root, "fixture", ".zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(input))) {
            for (var entry : files.entrySet()) {
                out.putNextEntry(new ZipEntry(prefix + entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return input;
    }

    static PlainGameInput.Staged stage(Path root, Path archive, String prefix) throws IOException {
        Path work = Files.createTempDirectory(root, "stage");
        Path copied = Files.createDirectory(work.resolve("input"));
        try (var zip = new ZipFile(archive.toFile())) {
            var row = BuildSourceInfo.selectZipGame(zip, TITLE, VERSION, prefix);
            PlainGameInput.stageZipRoot(zip, row.prefix(), copied, CHECK);
            return PlainGameInput.validateCopied(copied, work, TITLE, VERSION, row.prefix());
        }
    }

    static Inventory inventory(PlainGameInput.Staged game, FirmwareArchive firmware) throws IOException {
        return review(game, PreparedDataMatch.fingerprint(game.app0(), CHECK), firmware,
                game.main().resolveSibling(UUID.randomUUID().toString()), CHECK);
    }

    static List<Path> base(PlainGameInput.Staged game) throws IOException {
        return List.of(game.main(), Paths.get(PreparedBuildRequest.executableDigest(game.main(), CHECK)),
                Paths.get("tools"), Paths.get("zig"), Paths.get("runtime"), Paths.get("output"),
                Paths.get("--title"), Paths.get(TITLE), Paths.get("--version"), Paths.get(VERSION));
    }

    static List<Path> append(PlainGameInput.Staged game, FirmwareArchive firmware, Selection selection)
            throws IOException {
        return verifyAndAppend(game, PreparedDataMatch.fingerprint(game.app0(), CHECK), firmware,
                game.main().resolveSibling(UUID.randomUUID().toString()), selection, base(game), CHECK);
    }

    static void run(Path root) throws Exception {
        var fw = synthetic(true);
        var core = synthetic(false);
        ByteArrayOutputStream fake = new ByteArrayOutputStream();
        fw.writeZip(fake);
        reject(() -> FirmwareArchive.readZip(new ByteArrayInputStream(fake.toByteArray())));
        Path archive = zip(root, source(), "app0/");
        byte[] original = Files.readAllBytes(archive);
        var game = stage(root, archive, null);
        var inv = inventory(game, fw);
        var s = inv.select(PICKS);
        require(s.equals(Selection.decode(s.encode())));
        require(inv.retained(s).equals(List.of("extra.suprx.elf")));
        require(!PreparedBuildRequest.supportsTarget(HostedBuild.TITLE, false)
                && !PreparedBuildRequest.supportsTarget(TITLE, true)
                && PreparedBuildRequest.supportsTarget(TITLE, false));
        var all = new ArrayList<Pick>();
        for (String name : ORDER) all.add(new Pick(name, name.equals("libult") ? Origin.GAME : Origin.FIRMWARE));
        var both = inv.select(all);
        require(both.names().equals(ORDER) && inv.retained(both).size() == 3);
        var noModules = source();
        noModules.keySet().removeIf(name -> name.startsWith("sce_module/"));
        var alone = stage(root, zip(root, noModules, ""), "");
        var trusted = inventory(alone, core);
        reject(() -> trusted.select(PICKS));
        var firmwareOnly = trusted.select(all.subList(0, 4));
        require(append(alone, core, firmwareOnly).size() == 18 && trusted.retained(firmwareOnly).isEmpty());
        for (var selected : List.of(s, both, inv.select(PICKS.subList(0, 4)))) {
            var args = append(game, fw, selected);
            require(args.size() == 10 + 2 * selected.rows().size());
            require(args.subList(0, 10).equals(base(game)));
            String compiler = selected.mainSha256();
            for (int i = 0; i < selected.rows().size(); i++) {
                Row row = selected.rows().get(i);
                require(args.get(10 + 2*i).toString().equals("--module"));
                String[] fields = args.get(11 + 2*i).toString().split("=", 3);
                Path file = Paths.get(fields[2]);
                require(fields[0].equals(row.pick().name()) && fields[1].equals(row.sha256())
                        && PreparedBuildRequest.executableDigest(file, CHECK).equals(fields[1]));
                require(file.startsWith(game.app0()) == (row.pick().origin() == Origin.GAME));
                compiler += "|" + fields[0] + "=" + fields[1];
            }
            require(PreparedDataMatch.gameIdentity(args).equals(
                    new PreparedDataMatch.InputIdentity(selected.mainSha256(), compiler)));
        }
        var flat = stage(root, zip(root, source(), ""), "");
        Path folder = Files.createTempDirectory(root, "folder");
        writeTree(folder.resolve("copy"), source());
        var local = PlainGameInput.validateCopied(folder.resolve("copy"), folder, TITLE, VERSION);
        require(inventory(local, fw).select(PICKS).equals(inventory(flat, fw).select(PICKS)));
        require(PreparedDataMatch.gameIdentity(append(local, fw, inventory(local, fw).select(PICKS)))
                .equals(PreparedDataMatch.gameIdentity(append(game, fw, s))));
        reject(() -> append(flat, fw, s)); // same bytes, different reviewed prefix
        reject(() -> stage(root, archive, "other/"));
        reject(() -> append(game, core, s)); // same selected bytes, changed firmware set
        reject(() -> inventory(game, core).select(all));
        reject(() -> verifyAndAppend(game, PreparedDataMatch.fingerprint(game.app0(), CHECK), fw,
                game.app0(), s, base(game), CHECK));
        reject(() -> verifyAndAppend(game, PreparedDataMatch.fingerprint(game.app0(), CHECK), fw,
                root.resolve("cancelled"), s, base(game), () -> { throw new IOException("cancel"); }));
        require(Files.notExists(root.resolve("cancelled")));
        var injected = new ArrayList<>(base(game));
        injected.add(Paths.get("--module"));
        reject(() -> verifyAndAppend(game, PreparedDataMatch.fingerprint(game.app0(), CHECK), fw,
                root.resolve("injected"), s, injected, CHECK));
        reject(() -> append(game, fw, Selection.decode(s.encode().replace(s.rows().get(0).sha256(), "e".repeat(64)))));
        reject(() -> Selection.decode(s.encode() + "x"));
        reject(() -> Selection.decode(s.encode().replace("GAME", "game")));
        reject(() -> Selection.decode(s.encode().replace("libult=", "libc=")));
        reject(() -> Selection.decode(s.encode().replace("libult=", "../libult=")));
        reject(() -> Selection.decode(s.encode().replace("libult=", "libface=")));
        reject(() -> pick("libgpu_es4", "GAME"));
        reject(() -> pick("libult", "FIRMWARE"));
        reject(() -> inv.select(PICKS.subList(0, 3)));
        reject(() -> inv.select(List.of(PICKS.get(0), PICKS.get(1), PICKS.get(2), all.get(3))));
        reject(() -> inv.select(List.of(PICKS.get(0), PICKS.get(0), PICKS.get(2), PICKS.get(3))));
        reject(() -> new Inventory(inv.mainSha256(), LIMIT, inv.firmwareIdentity(),
                inv.sourceDigest(), inv.gameFiles(), inv.available()).select(PICKS));
        for (String name : List.of("eboot.bin", "other/eboot.bin", "other/sce_module/libult.suprx.elf",
                "sce_module/LIBC.suprx.elf", "sce_module/nested/in.suprx.elf",
                "sce_module/raw.suprx", "sce_sys/about/right.suprx", "sce_module/invalid.suprx.elf",
                "savedata/test", "sce_pfs/fixture", "license/data", "../escape")) {
            var bad = source();
            bad.put(name, name.endsWith("invalid.suprx.elf") ? new byte[]{'S','C','E',0} : elf(8));
            reject(() -> inventory(stage(root, zip(root, bad, ""), ""), fw));
        }
        for (String name : List.of("sce_module/libc.suprx.elf", "sce_module/extra.suprx.elf",
                "sce_sys/param.sfo", "assets/fixture.dat")) {
            Path file = game.app0().resolve(name);
            byte[] prior = Files.readAllBytes(file);
            byte[] changed = prior.clone();
            changed[changed.length-1] ^= 64;
            Files.write(file, changed);
            reject(() -> append(game, fw, s));
            Files.write(file, prior);
        }
        Path libc = game.app0().resolve("sce_module/libc.suprx.elf");
        Files.write(libc, elf(3));
        reject(() -> inventory(game, fw).select(PICKS));
        Files.delete(libc);
        reject(() -> inventory(game, fw).select(PICKS));
        Files.write(libc, elf(2));
        Files.write(game.main(), elf(9));
        reject(() -> append(game, fw, s));
        Files.write(game.main(), new byte[]{0});
        reject(() -> inventory(game, fw));
        require(Arrays.equals(original, Files.readAllBytes(archive)));
        recovery(root, both, s);
    }

    static void compiled(Path modules, List<String> names) throws IOException {
        Files.createDirectories(modules);
        Files.write(modules.resolve("game.img"), new byte[]{1});
        var images = new StringJoiner(",");
        for (String name : names) {
            String file = "mod_" + name + ".img";
            images.add("$FILES/" + file);
            Files.write(modules.resolve(file), new byte[]{2});
        }
        var elf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        elf.put(new byte[]{127,'E','L','F',2,1,1}).putShort(16,(short)3).putShort(18,(short)183).putInt(20,1);
        Files.write(modules.resolve(PreparedPlay.library(TITLE)), elf.array());
        FixtureFiles.write(modules.resolve("launch.txt"), "arg $FILES/game.img\narg 1\narg 100000000000\n"
                + "env RECOMP_TITLE=" + TITLE + "\nenv RECOMP_GAME_VERSION=" + VERSION
                + "\nenv RECOMP_LOG=0\nenv RECOMP_MODULES=" + images + "\n");
    }

    static void recovery(Path root, Selection s, Selection other) throws Exception {
        String id = UUID.randomUUID().toString(), hash = PreparedCheckpoint.digest(s.encode());
        var plan = new BuildQueueRecovery.Plan(id, hash, 1, 2, false, false, null, s);
        var old = new BuildQueueRecovery.Plan(id, hash, 1, 2, false, false);
        require(BuildQueueRecovery.Plan.parse(old.encode()).startup() == null);
        require(!plan.encode().contains("app0") && !plan.encode().contains("content:"));
        reject(() -> BuildQueueRecovery.Plan.parse(plan.encode() + "="));
        var active = new BuildQueueRecovery.Entry(TITLE, BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.ACTIVE, UUID.randomUUID().toString(), VERSION, plan);
        var dir = Files.createDirectories(PreparedCheckpoint.workspace(root, TITLE, id));
        var modules = dir.resolve("compiled/modules");
        compiled(modules, s.names());
        PreparedPlay.verifyStartup(modules, EDITION, s.names());
        reject(() -> PreparedPlay.verifyStartup(modules, EDITION, other.names()));
        var swapped = new ArrayList<>(s.names());
        Collections.swap(swapped, 0, 1);
        reject(() -> PreparedPlay.verifyStartup(modules, EDITION, swapped));
        var journal = new BuildQueueRecovery(root);
        journal.put(active);
        require(new BuildQueueRecovery(root).entries().equals(List.of(active)));
        PreparedCheckpoint.seal(dir, Files.createDirectory(dir.resolve("proof")), plan, EDITION, "input", CHECK);
        var forged = new BuildQueueRecovery.Entry(TITLE, active.kind(), active.stage(), active.attemptToken(), VERSION,
                new BuildQueueRecovery.Plan(id, hash, 1, 2, false, false, null, other));
        require(PreparedCheckpoint.restore(root, Files.createTempDirectory(root, "forged"), forged,
                EDITION, "input", CHECK) == null);
        var retry = new BuildQueueRecovery.Plan(UUID.randomUUID().toString(), hash, 2, 2, false, false, null, s);
        var carried = PreparedCheckpoint.remember(root, retry, active);
        require(id.equals(carried.fallback()) && carried.startup().equals(s));
        require(PreparedCheckpoint.remember(root, old, active).fallback() == null);
        var waiting = new BuildQueueRecovery.Entry(TITLE, active.kind(), BuildQueueRecovery.Stage.WAITING,
                null, VERSION, carried);
        journal.put(waiting);
        require(new BuildQueueRecovery(root).entries().equals(List.of(waiting)));
        var full = new BuildQueueRecovery(Files.createDirectory(root.resolve("full")));
        var batch = new ArrayList<BuildQueueRecovery.Entry>();
        for (int n = 0; n < 64; n++) batch.add(new BuildQueueRecovery.Entry(
                "PCSE" + (90000 + n), active.kind(), active.stage(), UUID.randomUUID().toString(), VERSION, carried));
        full.putAll(batch);
        require(full.entries().equals(batch));
        reject(() -> full.put(waiting));
        full.put(new BuildQueueRecovery.Entry(TITLE, BuildQueueRecovery.Kind.GAME, BuildQueueRecovery.Stage.WAITING));
        require(full.entries().equals(batch));
        for (var job : List.of(active, waiting)) {
            var recovered = PreparedCheckpoint.restore(root, Files.createTempDirectory(root, "restore"), job,
                    EDITION, "input", CHECK);
            PreparedPlay.verifyStartup(recovered.resolve("modules"), EDITION, s.names());
            require(PreparedCheckpoint.restore(root, Files.createTempDirectory(root, "miss"), job,
                    EDITION, "changed", CHECK) == null);
        }
        Path games = root.resolve("games"), live = games.resolve(TITLE);
        var original = stage(root, zip(root, source(), ""), "");
        var first = root.resolve("first");
        compiled(first.resolve("modules"), List.of());
        PreparedPlay.publish(games, first, EDITION, original.app0());
        FixtureFiles.write(live.resolve("save-sentinel"), "untouched");
        byte[] before = PreparedDataMatch.fingerprint(live, CHECK);
        var next = stage(root, zip(root, source(), ""), "");
        Path incoming = root.resolve("candidate");
        compiled(incoming.resolve("modules"), s.names());
        Path file = next.app0().resolve("sce_module/libc.suprx.elf");
        Files.write(file, elf(8));
        Files.write(incoming.resolve("modules.sha256"),
                PreparedDataMatch.fingerprint(incoming.resolve("modules"), CHECK));
        PreparedDataMatch.stamp(incoming, PreparedDataMatch.fingerprint(next.app0(), CHECK));
        reject(() -> PreparedPlay.replace(live, incoming, EDITION, EDITION, next.app0(), CHECK));
        require(Arrays.equals(before, PreparedDataMatch.fingerprint(live, CHECK)));
        Files.write(file, elf(2));
        Files.write(incoming.resolve("app0.sha256"), PreparedDataMatch.fingerprint(next.app0(), CHECK));
        PreparedPlay.replace(live, incoming, EDITION, EDITION, next.app0(), CHECK);
        PreparedPlay.verifyStartup(PreparedPlay.modules(live), EDITION, s.names());
        PreparedPlay.selectOther(live, EDITION, EDITION, EDITION.packageUpdated(), EDITION.compatibility());
        require(PreparedPlay.slot(live, false).equals(live.resolve("prepared-play"))
                && FixtureFiles.read(live.resolve("save-sentinel")).equals("untouched"));
        PreparedDataMatch.requireSame(live.resolve("fs/app0"), next.app0(), CHECK);
    }

    public static void main(String[] argv) throws Exception {
        Path root = Files.createTempDirectory(Paths.get("."), "plain-synthetic-").normalize();
        try { run(root); }
        finally { BuildWorkspaceFiles.remove(root); }
        System.out.println("Synthetic plain startup selection, arguments, source, recovery and rollback passed.");
    }
}
