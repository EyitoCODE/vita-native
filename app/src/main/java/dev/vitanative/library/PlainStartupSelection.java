package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Explicit startup review for already-unprotected games. All paths below are private, staged copies.
 * No protected executable is converted. The caller must first use PlainGameInput's
 * existing bounded, duplicate-safe staging and select the exact edition. */
final class PlainStartupSelection {
    private PlainStartupSelection() {}
    static final long LIMIT = 128L << 20;
    static final List<String> ORDER = List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2",
            "libult", "libscemp4", "libpvf", "libsceft2");
    private static final Set<String> GAME_SLOTS = Set.of("libc", "libfios2", "libult");
    enum Origin { GAME, FIRMWARE }

    private static boolean permitted(String name, Origin origin) {
        return name != null && ORDER.contains(name)
                && (origin == Origin.GAME && GAME_SLOTS.contains(name)
                || origin == Origin.FIRMWARE && !name.equals("libult"));
    }

    record Pick(String name, Origin origin) {
        Pick {
            if (!permitted(name, origin)) throw new IllegalArgumentException("Unsupported startup module or origin.");
        }
    }

    record Row(Pick pick, String sha256) {
        Row {
            Objects.requireNonNull(pick);
            digest(sha256);
        }
    }

    record Selection(String mainSha256, String firmwareIdentity, String sourceDigest, List<Row> rows) {
        Selection {
            digest(mainSha256);
            digest(firmwareIdentity);
            digest(sourceDigest);
            rows = List.copyOf(rows);
            requirePicks(rows.stream().map(Row::pick).collect(java.util.stream.Collectors.toList()));
            var seen = new HashSet<String>();
            seen.add(mainSha256);
            for (Row row : rows) {
                if (!seen.add(row.sha256)) throw new IllegalArgumentException("Duplicate startup executable.");
            }
        }

        List<Pick> picks() {
            return rows.stream().map(Row::pick).collect(java.util.stream.Collectors.toList());
        }

        List<String> names() {
            return rows.stream().map(row -> row.pick.name).collect(java.util.stream.Collectors.toList());
        }

        String encode() {
            var out = new StringBuilder("plain-startup-v1\nmain=").append(mainSha256)
                    .append("\nfirmware=").append(firmwareIdentity)
                    .append("\nsource=").append(sourceDigest).append('\n');
            for (Row row : rows) out.append(row.pick.name).append('=').append(row.pick.origin)
                    .append('=').append(row.sha256).append('\n');
            return out.toString();
        }

        static Selection decode(String text) {
            if (text == null || text.length() > 1200 || !text.endsWith("\n"))
                throw new IllegalArgumentException("Invalid startup review.");
            String[] lines = text.split("\n", -1);
            if (lines.length < 9 || lines.length > 13 || !lines[0].equals("plain-startup-v1")
                    || !lines[1].startsWith("main=") || !lines[2].startsWith("firmware=")
                    || !lines[3].startsWith("source=")) throw new IllegalArgumentException("Invalid startup review.");
            var rows = new ArrayList<Row>();
            for (int i = 4; i < lines.length - 1; i++) {
                String[] fields = lines[i].split("=", -1);
                if (fields.length != 3) throw new IllegalArgumentException("Invalid startup review.");
                rows.add(new Row(new Pick(fields[0], Origin.valueOf(fields[1])), fields[2]));
            }
            Selection result = new Selection(lines[1].substring(5), lines[2].substring(9), lines[3].substring(7), rows);
            if (!result.encode().equals(text)) throw new IllegalArgumentException("Noncanonical startup review.");
            return result;
        }
    }

    private static void digest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid startup checksum.");
    }

    private static void requirePicks(List<Pick> choices) {
        if (choices.size() < 4) throw new IllegalArgumentException("Choose all four standard startup modules.");
        int prior = -1;
        for (int i = 0; i < choices.size(); i++) {
            int index = ORDER.indexOf(choices.get(i).name);
            if (index <= prior || i < 4 && index != i)
                throw new IllegalArgumentException("Missing, duplicate or out-of-order startup module.");
            prior = index;
        }
        if (choices.get(0).origin != choices.get(3).origin)
            throw new IllegalArgumentException("Select libc and libfios2 together from the same source.");
    }

    private static String gameFile(Pick pick) { return pick.name + ".suprx.elf"; }

    private static void requireRealDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Startup folder unavailable.");
    }

    private static void requireElf(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > LIMIT)
            throw new IOException("Choose already-plain ARM ELF startup modules.");
        PreparedBuildRequest.validateStagedElf(path);
    }

    // Inspect all direct executable candidates; unsupported modules are not automatically compiled.
    // Existing PlainGameInput.target rejects protected wrappers/saves/licenses anywhere in the tree.
    static List<String> scanGameModules(Path app0, PreparedBuildRequest.Checkpoint check) throws IOException {
        requireRealDirectory(app0);
        Path dir = app0.resolve("sce_module");
        // validateCopied moved the chosen entry out of app0. A second one, even under
        // a wrapper, or an off-root module directory must never be treated as data.
        try (var entries = Files.walk(app0, 18)) {
            var iterator = entries.iterator();
            while (iterator.hasNext()) {
                check.check();
                Path entry = iterator.next();
                if (entry.equals(app0)) continue;
                String name = entry.getFileName().toString();
                if (name.equalsIgnoreCase("eboot.bin") || name.equalsIgnoreCase("eboot.bin.elf")
                        || name.equalsIgnoreCase("sce_module") && (!name.equals("sce_module") || !entry.getParent().equals(app0))
                        || name.toLowerCase(Locale.ROOT).endsWith(".suprx.elf") && !entry.getParent().equals(dir))
                    throw new IOException("Unexpected or duplicate game executable path.");
            }
        }
        if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
        requireRealDirectory(dir);
        var spelling = new HashSet<String>();
        var plain = new ArrayList<String>();
        long total = 0;
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path file : files) {
                check.check();
                String name = file.getFileName().toString();
                if (plain.size() >= 4096 || !spelling.add(name.toLowerCase(Locale.ROOT))
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Ambiguous, nested, or linked startup module path.");
                if (!name.matches("[A-Za-z0-9_]{1,64}[.]suprx[.]elf"))
                    throw new IOException("Use only already-plain .suprx.elf files in sce_module.");
                for (String slot : ORDER) {
                    String expected = slot + ".suprx.elf";
                    if (expected.equalsIgnoreCase(name) && !expected.equals(name)
                            && !PreparedBuildRequest.startupFirmwareFilename(slot).equals(name))
                        throw new IOException("Unexpected case for a startup module.");
                }
                requireElf(file);
                total += Files.size(file);
                if (total > LIMIT) throw new IOException("Game startup modules exceed the 128 MiB compiler input limit.");
                plain.add(name);
            }
        }
        Collections.sort(plain);
        return List.copyOf(plain);
    }

    record Candidate(String sha256, long bytes) {}
    // No paths or executable bytes survive scratch cleanup.
    record Inventory(String mainSha256, long mainBytes, String firmwareIdentity, String sourceDigest,
                     List<String> gameFiles, Map<Pick, Candidate> available) {
        Inventory {
            gameFiles = List.copyOf(gameFiles);
            available = Map.copyOf(available);
        }

        Selection select(List<Pick> choices) throws IOException {
            requirePicks(choices);
            long total = mainBytes;
            var rows = new ArrayList<Row>();
            for (Pick pick : choices) {
                Candidate candidate = available.get(pick);
                if (candidate == null) throw new IOException("Selected startup module is missing.");
                total += candidate.bytes;
                if (total > LIMIT) throw new IOException("Startup selection exceeds 128 MiB.");
                rows.add(new Row(pick, candidate.sha256));
            }
            return new Selection(mainSha256, firmwareIdentity, sourceDigest, rows);
        }

        List<String> retained(Selection selection) {
            var files = new ArrayList<>(gameFiles);
            for (Pick pick : selection.picks()) if (pick.origin == Origin.GAME) files.remove(gameFile(pick));
            return List.copyOf(files);
        }
    }

    private static Path module(Path app0, Path firmware, Pick pick) {
        return pick.origin == Origin.GAME ? app0.resolve("sce_module").resolve(gameFile(pick))
                : firmware.resolve(PreparedBuildRequest.startupFirmwareFilename(pick.name));
    }

    static Inventory review(PlainGameInput.Staged game, byte[] fingerprint, FirmwareArchive firmware,
                            Path newFirmwareDir, PreparedBuildRequest.Checkpoint check) throws IOException {
        check.check();
        requireElf(game.main());
        var present = scanGameModules(game.app0(), check);
        Files.createDirectory(newFirmwareDir);
        firmware.extractTo(newFirmwareDir);
        var available = new HashMap<Pick, Candidate>();
        for (String name : ORDER) {
            for (Origin origin : Origin.values()) {
                if (!permitted(name, origin)) continue;
                Pick pick = new Pick(name, origin);
                Path file = module(game.app0(), newFirmwareDir, pick);
                if (origin == Origin.GAME && !present.contains(gameFile(pick))) continue;
                if (origin == Origin.FIRMWARE && Files.notExists(file, LinkOption.NOFOLLOW_LINKS)
                        && ORDER.indexOf(name) >= 4) continue;
                check.check();
                if (origin == Origin.FIRMWARE) requireElf(file);
                available.put(pick, new Candidate(PreparedBuildRequest.executableDigest(file, check), Files.size(file)));
            }
        }
        return new Inventory(PreparedBuildRequest.executableDigest(game.main(), check), Files.size(game.main()),
                firmware.patchBuildIdentity(), game.sourceDigest(fingerprint), present, available);
    }

    static List<Path> verifyAndAppend(PlainGameInput.Staged game, byte[] fingerprint, FirmwareArchive firmware,
                                     Path newFirmwareDir, Selection approved, List<Path> base,
                                     PreparedBuildRequest.Checkpoint check) throws IOException {
        if (approved == null || !firmware.patchBuildIdentity().equals(approved.firmwareIdentity)
                || !game.sourceDigest(fingerprint).equals(approved.sourceDigest))
            throw new IOException("Game data or firmware changed. Review the source again.");
        var inventory = review(game, fingerprint, firmware, newFirmwareDir, check);
        var actual = inventory.select(approved.picks());
        if (!approved.equals(actual) || base.size() != 10 || !base.get(0).equals(game.main())
                || !base.get(1).toString().equals(approved.mainSha256)
                || !base.get(6).toString().equals("--title") || !base.get(8).toString().equals("--version")
                || base.stream().anyMatch(p -> p.toString().equals("--module")))
            throw new IOException("Reviewed startup selection or executable changed.");
        var result = new ArrayList<>(base);
        for (Row row : actual.rows) {
            result.add(Paths.get("--module"));
            result.add(Paths.get(row.pick.name + "=" + row.sha256 + "=" + module(game.app0(), newFirmwareDir, row.pick)));
        }
        return List.copyOf(result);
    }
}
