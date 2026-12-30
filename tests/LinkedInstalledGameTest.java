package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.vitanative.library.LinkedInstalledGame.Format;
import dev.vitanative.library.LinkedInstalledGame.Node;
import dev.vitanative.library.PlainStartupSelection.Pick;
import static dev.vitanative.library.PlainStartupSelection.Origin.*;
import static dev.vitanative.library.PlainStartupSelectionTest.*;

/** Synthetic document provider -> linked eligibility -> fresh private stage -> startup binding. */
public final class LinkedInstalledGameTest {
    private static final PreparedBuildRequest.Checkpoint CHECK = () -> {};
    private static final String ROOT = "fixture-private-7", SYS = "9", BOOT = "4", DATA = "2";
    private static final String CONTENT = "UP0000-" + TITLE + "_00-MOCKBASE00000000";
    private static int assertions;

    // Build the exact contiguous layout around the *same* synthetic ARM ELF used by startup tests.
    private static byte[] wrapper(byte[] elf) {
        int header = 0x1000;
        var b = ByteBuffer.allocate(header + elf.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x00454353).putInt(4, 3).putShort(8, (short)0xc0).putShort(10, (short)1)
                .putInt(12, 0x600).putLong(0x10, header).putLong(0x18, elf.length).putLong(0x20, b.capacity())
                .putLong(0x38, 0xa0).putLong(0x40, 0xe0).putLong(0x50, 0x100)
                .putLong(0x100, header + 128).putLong(0x108, 128).putLong(0x110, 1).putLong(0x118, 2);
        System.arraycopy(elf, 0, b.array(), 0xa0, 52);
        System.arraycopy(elf, 52, b.array(), 0xe0, 32);
        System.arraycopy(elf, 0, b.array(), header, elf.length);
        return b.array();
    }

    // Deliberately opaque IDs. Resolving names as IDs, walking parents or reading unselected
    // siblings fails the fixture. No Android SDK stub is ever invoked.
    private static final class Tree implements LinkedInstalledGame.Reader {
        final Map<String, List<Node>> rows = new HashMap<>();
        final Map<String, byte[]> bytes = new HashMap<>();
        final Map<String, Integer> reads = new HashMap<>();
        boolean changeOnReopen, denied;

        Tree(byte[] executable) {
            rows.put(ROOT, new ArrayList<>());
            dir(ROOT, SYS, "sce_sys");
            file(SYS, "5", "param.sfo", LinkedLicenseReviewTest.sfo(TITLE, VERSION, "gd", CONTENT));
            file(ROOT, BOOT, "eboot.bin", executable);
        }

        void dir(String parent, String id, String name) {
            rows.get(parent).add(new Node(id, name, true, -1));
            rows.putIfAbsent(id, new ArrayList<>());
        }

        void file(String parent, String id, String name, byte[] content) {
            rows.get(parent).add(new Node(id, name, false, content.length));
            bytes.put(id, content);
        }

        void size(String id, long length) {
            rows.get(ROOT).replaceAll(n -> n.id().equals(id) ? new Node(id, n.name(), false, length) : n);
        }

        @Override public List<Node> list(String id) throws IOException {
            if (denied) throw new IOException("Grant lost for content://fixture-private/" + id);
            if (!rows.containsKey(id)) throw new AssertionError("Read outside selected app");
            return List.copyOf(rows.get(id));
        }

        @Override public InputStream open(String id) {
            if (!bytes.containsKey(id)) throw new AssertionError("Opened an unselected document");
            byte[] content = bytes.get(id);
            if (reads.merge(id, 1, Integer::sum) > 1 && changeOnReopen && DATA.equals(id)) {
                content = content.clone();
                content[content.length - 1] ^= 1;
            }
            return new ByteArrayInputStream(content);
        }
    }

    private static void require(boolean result, String label) {
        if (!result) throw new AssertionError(label);
        assertions++;
    }

    private interface Attempt { void run() throws Exception; }

    private static void reject(String label, Attempt attempt) throws Exception {
        try { attempt.run(); }
        catch (IOException denied) {
            String detail = String.valueOf(denied.getMessage());
            require(!detail.contains("fixture-private") && !detail.contains(CONTENT)
                    && !detail.contains("content://"), "Private information in " + label);
            return;
        }
        throw new AssertionError("Accepted " + label);
    }

    private static LinkedInstalledGame.Review probe(Tree tree) throws IOException {
        return LinkedInstalledGame.review(tree, ROOT, TITLE, VERSION, CHECK);
    }

    private static PlainGameInput.Staged prepare(Tree tree, Path root) throws IOException {
        return LinkedInstalledGame.stage(tree, ROOT, TITLE, VERSION, Files.createTempDirectory(root, "in"), CHECK);
    }

    private static void builds(Path root, Format expected) throws Exception {
        byte[] main = elf(1), module = elf(2);
        var tree = new Tree(expected == Format.ELF ? main : wrapper(main));
        tree.dir(ROOT, "6", "sce_module");
        tree.file("6", "3", "libc.suprx", expected == Format.ELF ? module : wrapper(module));
        tree.file("6", "8", "libfios2.suprx.elf", elf(3));
        tree.file(ROOT, DATA, "asset.dat", new byte[131073]);
        tree.dir(SYS, "trophy-dir", "trophy");
        tree.file("trophy-dir", "trophy-data", "trophy.trp", new byte[]{1,2,3});
        tree.size(DATA, -1);
        var original = new HashMap<String, byte[]>();
        tree.bytes.forEach((id, value) -> original.put(id, value.clone()));
        var report = probe(tree);
        require(report.format() == expected && report.eligible(), "Wrong plain classification");
        require(!tree.reads.containsKey(DATA), "Probe copied bulk game data");
        require(!report.toString().contains(ROOT), "Opaque provider ID leaked from review");
        var budget = new PlainGameInput.Budget();
        budget.streamed = new HashMap<>();
        var first = LinkedInstalledGame.stage(tree, ROOT, TITLE, VERSION,
                Files.createTempDirectory(root, "review"), CHECK, budget);
        require(Arrays.equals(Files.readAllBytes(first.main()), main), "Wrong normalized ELF");
        require(Arrays.equals(Files.readAllBytes(first.app0().resolve("sce_module/libc.suprx.elf")), module),
                "Wrong normalized module");
        require(!Files.exists(first.app0().resolve("sce_module/libc.suprx"))
                && !Files.exists(first.app0().resolve("eboot.bin")), "Duplicate source executables retained");
        require(tree.reads.get(DATA) >= 2 && Files.size(first.app0().resolve("asset.dat")) == 0
                && budget.streamed.containsKey(first.app0().resolve("asset.dat")),
                "Review should stream hashes and independently check unknown sizes");

        var fw = synthetic(true);
        var fingerprint = PreparedDataMatch.fingerprint(first.app0(), budget.streamed, CHECK);
        var inventory = PlainStartupSelection.review(first, fingerprint, fw,
                first.main().resolveSibling("startup"), CHECK);
        var selection = inventory.select(List.of(new Pick("libc", GAME),
                new Pick("libgxm_es4", FIRMWARE), new Pick("libgpu_es4", FIRMWARE), new Pick("libfios2", GAME)));
        var plan = new BuildQueueRecovery.Plan(UUID.randomUUID().toString(), selection.sourceDigest(),
                1, 2, true, false, null, selection);
        var encoded = plan.encode();
        require(!encoded.contains(ROOT) && !encoded.contains(CONTENT) && !encoded.contains("content://")
                && !encoded.contains("asset.dat") && !selection.encode().contains(ROOT), "Sensitive recovery hint");
        var restored = BuildQueueRecovery.Plan.parse(encoded);
        require(restored.equals(plan), "Startup review changed during recovery");
        var fresh = prepare(tree, root);
        require(Arrays.equals(Files.readAllBytes(fresh.app0().resolve("asset.dat")), original.get(DATA))
                && Arrays.equals(PreparedDataMatch.fingerprint(fresh.app0(), CHECK), fingerprint),
                "Worker and review game-data digests differ");
        require(Arrays.equals(Files.readAllBytes(fresh.app0().resolve("sce_sys/trophy/trophy.trp")), new byte[]{1,2,3}),
                "Legitimate base game trophy resources omitted");
        var arguments = append(fresh, fw, restored.startup());
        require(arguments.size() == 18 && PreparedDataMatch.gameIdentity(arguments).game().equals(selection.mainSha256()),
                "Worker did not bind approved executables");
        require(original.entrySet().stream().allMatch(e -> Arrays.equals(e.getValue(), tree.bytes.get(e.getKey()))),
                "Modified source bytes");
        for (String id : List.of(BOOT, "3", DATA)) {
            byte[] changed = tree.bytes.get(id).clone();
            changed[changed.length - 1] ^= 32;
            tree.bytes.put(id, changed);
            var altered = prepare(tree, root);
            reject("changed input after startup review", () -> append(altered, fw, selection));
            tree.bytes.put(id, original.get(id));
        }
        if (expected == Format.PLAIN_SELF) {
            byte[] replacement = original.get(BOOT).clone();
            replacement[0x250] ^= 1; // padding only, decoded ELF unchanged
            tree.bytes.put(BOOT, replacement);
            var altered = prepare(tree, root);
            require(Arrays.equals(Files.readAllBytes(altered.main()), main), "Padding changed decoded ELF");
            reject("changed wrapper bytes", () -> append(altered, fw, restored.startup()));
        }
    }

    private static void blocked(Path root, Tree tree, Format format) throws Exception {
        var result = probe(tree);
        require(result.format() == format && !result.eligible(), "Wrong blocked classification for " + format);
        reject(format + " at worker stage", () -> prepare(tree, root));
    }

    private static void formats(Path root) throws Exception {
        byte[] unsupported = wrapper(elf(1)), protectedHeader = unsupported.clone();
        unsupported[0x110] = 2; // SCE v3/type1 alone says nothing about compatibility or protection.
        protectedHeader[0x118] = 1;
        blocked(root, new Tree(unsupported), Format.UNSUPPORTED);
        blocked(root, new Tree(protectedHeader), Format.PROTECTED);
        var mixed = new Tree(elf(1));
        mixed.dir(ROOT, "6", "sce_module");
        mixed.file("6", "3", "libc.suprx", protectedHeader);
        blocked(root, mixed, Format.PROTECTED);
        var pfs = new Tree(elf(1));
        pfs.dir(ROOT, "6", "sce_pfs");
        blocked(root, pfs, Format.PFS);
        // A prefix probe may allow further checks. Only a full private check can accept the ELF.
        byte[] invalid = elf(1);
        invalid[16] = 1;
        for (byte[] bytes : List.of(invalid, wrapper(invalid), Arrays.copyOf(elf(1), 130)))
            reject("malformed ARM ELF", () -> prepare(new Tree(bytes), root));
        var badModule = new Tree(elf(1));
        badModule.dir(ROOT, "6", "sce_module");
        badModule.file("6", "3", "libc.suprx", wrapper(invalid));
        reject("malformed module", () -> prepare(badModule, root));
    }

    private static void denied(Path root, String label, Tree tree) throws Exception {
        reject(label + " on review", () -> probe(tree));
        reject(label + " on build", () -> prepare(tree, root));
    }

    private static void boundaries(Path root) throws Exception {
        var tree = new Tree(elf(1));
        tree.denied = true;
        denied(root, "missing read permission", tree);
        tree.denied = false;
        for (byte[] sfo : List.of(LinkedLicenseReviewTest.sfo("PCSE99997", VERSION, "gd", null),
                LinkedLicenseReviewTest.sfo(TITLE, "01.01", "gd", CONTENT),
                LinkedLicenseReviewTest.sfo(TITLE, VERSION, "gp", CONTENT),
                LinkedLicenseReviewTest.sfo(TITLE, VERSION, "ac", CONTENT), new byte[65537])) {
            tree.bytes.put("5", sfo);
            tree.rows.get(SYS).set(0, new Node("5", "param.sfo", false, sfo.length));
            denied(root, "wrong or invalid metadata", tree);
        }
        for (String name : List.of("work.bin", "fixture-private.rif", "FIRMWARE.PUP", "x.pkg", "sealedkey",
                "..", "../escape", "a/b", "a\\b", "A:B", "eboot.bin.elf", "EBOOT.bin", "other.")) {
            var bad = new Tree(elf(1));
            bad.file(ROOT, "1", name, elf(4));
            denied(root, "forbidden name", bad);
            require(!bad.reads.containsKey("1"), "Opened a forbidden document");
        }
        for (String name : List.of("license", "savedata", "savedata0", "savedata1", "save-backups", "trophy", "dlc", "addcont", "patch", "ux0", "vs0", "os0")) {
            var bad = new Tree(elf(1));
            bad.dir(ROOT, "1", name);
            denied(root, "excluded directory", bad);
        }
        var cycle = new Tree(elf(1));
        cycle.dir(SYS, ROOT, "child");
        denied(root, "recursive provider ID", cycle);
        var duplicate = new Tree(elf(1));
        duplicate.rows.get(ROOT).add(new Node(BOOT, "asset.dat", false, 256));
        denied(root, "duplicate provider ID", duplicate);
        var aliases = new Tree(elf(1));
        aliases.dir(ROOT, "6", "sce_module");
        aliases.file("6", "3", "libc.suprx", elf(2));
        aliases.file("6", "8", "libc.suprx.elf", elf(3));
        denied(root, "normalized module collision", aliases);
        var tooDeep = new Tree(elf(1));
        String parent = ROOT;
        for (int i = 0; i < 17; ++i) {
            tooDeep.dir(parent, "d" + i, "child");
            parent = "d" + i;
        }
        denied(root, "excessive depth", tooDeep);
        var tooMany = new Tree(elf(1));
        for (int i = 0; i < 4097; ++i) tooMany.file(ROOT, "x" + i, "a" + i, new byte[0]);
        denied(root, "excessive entry count", tooMany);
        var large = new Tree(elf(1));
        large.file(ROOT, DATA, "asset.dat", new byte[1]);
        large.size(DATA, (2L << 30) + 1);
        denied(root, "oversize data", large);
        large.size(DATA, 9);
        reject("short provider read", () -> prepare(large, root));
        var changed = new Tree(elf(1));
        changed.file(ROOT, DATA, "asset.dat", new byte[128]);
        changed.size(DATA, -1);
        changed.changeOnReopen = true;
        reject("different bytes on reopen", () -> prepare(changed, root));
    }

    private static void interrupted(Path root) throws Exception {
        var tree = new Tree(wrapper(elf(1)));
        tree.file(ROOT, DATA, "asset.dat", new byte[131073]);
        Path work = Files.createTempDirectory(root, "cancel");
        try {
            LinkedInstalledGame.stage(tree, ROOT, TITLE, VERSION, work, () -> {
                if (tree.reads.containsKey(DATA)) throw new InterruptedIOException("Cancelled");
            });
            throw new AssertionError("Cancellation ignored");
        } catch (InterruptedIOException expected) {
            require(tree.reads.containsKey(DATA), "Cancellation occurred before copy");
        } finally { BuildWorkspaceFiles.remove(work); }
        require(Files.notExists(work) && Arrays.equals(tree.bytes.get(BOOT), wrapper(elf(1))),
                "Partial staging persisted or source changed");
        require(Arrays.equals(Files.readAllBytes(prepare(tree, root).main()), elf(1)), "Retry failed");
    }

    private static void symlink(Path root) throws Exception {
        Path target = Files.createDirectory(root.resolve("original"));
        Path sentinel = Files.write(target.resolve("save"), new byte[]{1, 2, 3});
        Path link = root.resolve("redirect");
        try { Files.createSymbolicLink(link, target.toAbsolutePath()); }
        catch (UnsupportedOperationException | FileSystemException unavailable) {
            System.out.println("SKIP linked work-directory symlink creation unavailable on this host.");
            return;
        }
        try {
            var tree = new Tree(elf(1));
            reject("redirected work directory", () ->
                    LinkedInstalledGame.stage(tree, ROOT, TITLE, VERSION, link, CHECK));
            try (var files = Files.list(target)) {
                require(Files.isSymbolicLink(link) && files.count() == 1
                        && Arrays.equals(Files.readAllBytes(sentinel), new byte[]{1, 2, 3}),
                        "Symlink target changed");
            }
        } finally { Files.delete(link); }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Paths.get("."), "linked-test-").normalize();
        try {
            builds(root, Format.ELF);
            builds(root, Format.PLAIN_SELF);
            formats(root);
            boundaries(root);
            interrupted(root);
            symlink(root);
        } finally { BuildWorkspaceFiles.remove(root); }
        System.out.println("Linked installed-game review, staging and startup binding passed (" + assertions + " checks).");
    }
}
