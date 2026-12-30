package dev.vitanative.library;

import java.io.*;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;

/** One base game. Document IDs are opaque and are never used as filesystem paths. */
final class LinkedInstalledGame {
    private LinkedInstalledGame() {}
    record Node(String id, String name, boolean directory, long size) {}
    interface Reader {
        List<Node> list(String id) throws IOException;
        InputStream open(String id) throws IOException;
    }
    enum Format { ELF, PLAIN_SELF, PROTECTED, UNSUPPORTED, PFS }
    record Review(Format format, PlainGameInput.Sizes sizes, byte[] metadata) {
        boolean eligible() { return format == Format.ELF || format == Format.PLAIN_SELF; }
    }
    private static final long CODE = 128L << 20;
    private static final String SFO = "sce_sys/param.sfo";
    private record Item(Node node, String path, boolean code) {}
    private record Scan(Review review, List<Item> items) {}

    static IOException invalid() {
        return new IOException("Check the linked folder's read access, base game, revision and file limits.");
    }

    // This is a bounded header assessment only. Full validation and the review checksums follow.
    static Review review(Reader reader, String appId, String title, String revision,
                         PreparedBuildRequest.Checkpoint check) throws IOException {
        return scan(reader, appId, title, revision, check).review;
    }

    private static Scan scan(Reader reader, String appId, String title, String revision,
                             PreparedBuildRequest.Checkpoint check) throws IOException {
        try {
            check.check();
            if (!PreparedPlay.validTitle(title) || !PreparedPlay.validVersion(revision)
                    || appId == null || appId.isEmpty()) throw invalid();
            var walker = new Walker(reader, check);
            walker.visited.add(appId);
            walker.walk(appId, "");
            if (walker.metadata == null || walker.entry == null) throw invalid();
            byte[] sfo;
            try (var input = reader.open(walker.metadata.id)) { sfo = StreamReads.read(input, 65537); }
            PlainGameInput.requireLength(walker.metadata.size, sfo.length);
            if (!LinkedLicenseReview.validBase(sfo, title, revision)) throw invalid();
            Format format = walker.pfs ? Format.PFS : probe(reader, walker.entry);
            for (Item item : walker.items) {
                check.check();
                if (format != Format.ELF && format != Format.PLAIN_SELF) break;
                if (!item.code || item.node == walker.entry) continue;
                Format module = probe(reader, item.node);
                if (module != Format.ELF) format = module;
            }
            check.check();
            return new Scan(new Review(format, walker.budget.sizes(), sfo), walker.items);
        } catch (InterruptedIOException stopped) { throw stopped; }
        catch (IOException | RuntimeException failure) { throw invalid(); }
    }

    private static Format probe(Reader reader, Node node) throws IOException {
        try (var input = reader.open(node.id)) {
            byte[] prefix = StreamReads.read(input, 16384);
            if (node.size >= 0 && prefix.length != Math.min(node.size, 16384)) throw invalid();
            if (prefix.length >= 52 && prefix[0] == 0x7f) {
                try {
                    PreparedBuildRequest.requirePlainArmElf(Arrays.copyOf(prefix, 52));
                    return Format.ELF;
                } catch (IOException malformed) { return Format.UNSUPPORTED; }
            }
            return switch (PlainVitaSelf.inspect(new ByteArrayInputStream(prefix), node.size)) {
                case CONTIGUOUS -> Format.PLAIN_SELF;
                case ENCRYPTED -> Format.PROTECTED;
                case UNSUPPORTED -> Format.UNSUPPORTED;
            };
        }
    }

    private static final class Walker {
        final Reader reader;
        final PreparedBuildRequest.Checkpoint check;
        final Set<String> visited = new HashSet<>();
        final List<Item> items = new ArrayList<>();
        final PlainGameInput.Budget budget = new PlainGameInput.Budget();
        Node metadata, entry;
        long moduleBytes;
        boolean pfs;

        Walker(Reader reader, PreparedBuildRequest.Checkpoint check) {
            this.reader = reader;
            this.check = check;
        }

        void walk(String id, String prefix) throws IOException {
            check.check();
            var children = reader.list(id);
            if (children.size() > 4096) throw invalid();
            for (Node node : children) {
                check.check();
                if (node.id == null || node.id.isEmpty() || node.name == null || node.name.indexOf('/') >= 0
                        || node.size < -1 || !visited.add(node.id) || visited.size() > 4097) throw invalid();
                if ("sce_pfs".equalsIgnoreCase(node.name)) { pfs = true; continue; }
                String path = prefix + node.name;
                boolean main = "eboot.bin".equals(path) || "eboot.bin.elf".equals(path);
                boolean module = "sce_module/".equals(prefix);
                String lower = node.name.toLowerCase(Locale.ROOT);
                if (prefix.isEmpty() && Set.of("savedata0", "savedata1", "save-backups", "saves", "trophy", "trophies", "addcont",
                        "dlc", "patch", "user", "ux0", "vs0", "os0").contains(lower)) throw invalid();
                if (module) {
                    if (node.directory || !node.name.matches("[A-Za-z0-9_]{1,64}[.]suprx([.]elf)?"))
                        throw invalid();
                    if (node.name.endsWith(".suprx")) path += ".elf";
                    if (node.size > 0 && (moduleBytes += node.size) > CODE) throw invalid();
                } else if (!main && (lower.endsWith(".elf") || lower.equals("eboot.bin"))
                        || lower.equals("sce_module") && (!node.directory || !path.equals("sce_module")))
                    throw invalid();
                // Apply the existing strict app0 grammar after the single allowed module rename.
                PlainGameInput.target(Paths.get("input"), path, budget);
                if (main) {
                    if (entry != null || node.directory) throw invalid();
                    entry = node;
                }
                if (SFO.equals(path)) {
                    if (node.directory || node.size > 65536) throw invalid();
                    metadata = node;
                }
                if ((main || module) && node.size > CODE) throw invalid();
                items.add(new Item(node, path, main || module));
                if (node.directory) walk(node.id, path + "/");
                else budget.count(path, node.size);
            }
        }
    }

    static PlainGameInput.Staged stage(Reader reader, String appId, String title, String revision,
                                       Path work, PreparedBuildRequest.Checkpoint check) throws IOException {
        return stage(reader, appId, title, revision, work, check, new PlainGameInput.Budget());
    }

    // Caller owns a newly allocated, disposable private work directory, including on cancellation.
    static PlainGameInput.Staged stage(Reader reader, String appId, String title, String revision, Path work,
                                       PreparedBuildRequest.Checkpoint check, PlainGameInput.Budget budget)
            throws IOException {
        try {
            Scan scan = scan(reader, appId, title, revision, check);
            if (!scan.review.eligible() || !Files.isDirectory(work, LinkOption.NOFOLLOW_LINKS)) throw invalid();
            Path base = Files.createDirectory(work.resolve("game-input"));
            budget.linked = true;
            var originals = new TreeMap<String, String>();
            for (Item item : scan.items) {
                check.check();
                Path dest = PlainGameInput.target(base, item.path, budget);
                if (item.node.directory) { Files.createDirectory(dest); continue; }
                Path raw = item.code ? work.resolve("linked-code") : dest;
                long before = budget.written;
                MessageDigest digest = item.code ? sha() : null;
                try (var input = reader.open(item.node.id)) {
                    PlainGameInput.copy(item.code ? new DigestInputStream(input, digest) : input,
                            raw, item.path, budget, check);
                }
                long size = budget.written - before;
                PlainGameInput.requireLength(item.node.size, size);
                if (item.node.size == -1) {
                    try (var again = reader.open(item.node.id)) {
                        if (budget.streamed != null && budget.streamed.containsKey(raw))
                            PlainGameInput.verifyStream(again, size, budget.streamed.get(raw), check);
                        else try (var staged = Files.newInputStream(raw, LinkOption.NOFOLLOW_LINKS)) {
                            PlainGameInput.requireRepeatable(staged, again, check);
                        }
                    }
                }
                if (item.code) {
                    originals.put(item.path, PreparedCheckpoint.digest(item.node.name,
                            Base64.getEncoder().encodeToString(digest.digest())));
                    unwrap(raw, dest, check);
                }
                if (item.path.equals(SFO) && !Arrays.equals(scan.review.metadata, Files.readAllBytes(dest)))
                    throw invalid();
            }
            check.check();
            var staged = PlainGameInput.validateCopied(base, work, title, revision);
            PlainStartupSelection.scanGameModules(staged.app0(), check);
            // Bind even the discarded wrapper bytes and original module spellings to recovery.
            return new PlainGameInput.Staged(staged.main(), staged.app0(),
                    PreparedCheckpoint.digest(staged.entryKey(), originals.toString()));
        } catch (InterruptedIOException | BuildWorkspaceFiles.Full stopped) { throw stopped; }
        catch (IOException | RuntimeException failure) { throw invalid(); }
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static void unwrap(Path raw, Path dest, PreparedBuildRequest.Checkpoint check) throws IOException {
        boolean wrapped;
        try (var input = Files.newInputStream(raw, LinkOption.NOFOLLOW_LINKS)) {
            wrapped = input.read() == 'S';
        }
        if (wrapped) {
            PlainVitaSelf.extract(raw, dest, check::check);
            Files.delete(raw);
        } else Files.move(raw, dest);
        PreparedBuildRequest.validateStagedElf(dest);
    }
}
