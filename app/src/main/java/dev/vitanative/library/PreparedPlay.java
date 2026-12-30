package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** Publication and Play identity for explicitly selected, self-contained plain ELF builds. */
public final class PreparedPlay {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;
    private static final String SLOT = "prepared-play";

    record Edition(String title, String version, long packageUpdated, String compatibility) {
        Edition(String title, String version, long packageUpdated) {
            this(title, version, packageUpdated, null);
        }

        Edition {
            if (!validTitle(title) || !validVersion(version) || packageUpdated <= 0
                    || (compatibility != null && !compatibility.matches("[0-9a-f]{64}")))
                throw new IllegalArgumentException("Invalid prepared build edition.");
        }
    }

    static boolean validTitle(String title) {
        return title != null && title.matches("PCS[A-I][0-9]{5}") && !"PCSE00293".equals(title);
    }

    static boolean validVersion(String version) {
        return version != null && version.matches("[0-9]{1,4}[.][0-9]{1,2}");
    }

    static String library(String title) {
        return "libvitanative_" + title.toLowerCase(java.util.Locale.ROOT) + ".so";
    }

    private static final String ALTERNATE = "prepared-alternate";
    private static final String SELECTOR = ".prepared-alternate-active";
    private static final String UPGRADE = "prepared-upgrade";
    private static final String UPGRADE_SELECTOR = ".prepared-upgrade-active";
    private static final String GENERATION_SELECTOR = ".prepared-generation-active";
    static final String CANDIDATE_PROOF = ".prepared-generation-candidate";
    static final String UPGRADE_PROOF = "upgrade-proof";
    private static final String FIRST_FRAME = "guest-frame-seen";
    private static final int CANDIDATE_JOURNAL_LIMIT = 16 * 1024 * 1024;
    private static final List<String> SLOTS = List.of(SLOT, ALTERNATE, UPGRADE);

    private static boolean absent(Path p) { return Files.notExists(p, NO_LINK); }
    private record GenerationSelection(long generation, String slot, long nextGeneration) {}
    private static boolean slotName(String name) {
        return SLOTS.contains(name) || name != null && name.matches("prepared-generation-[0-9]{20}");
    }
    private static String generationName(long generation) {
        if (generation < 1) throw new IllegalArgumentException("Invalid prepared generation.");
        return String.format(java.util.Locale.ROOT, "prepared-generation-%020d", generation);
    }
    private static long pathGeneration(String name) {
        if (SLOTS.contains(name)) return 0;
        if (name == null || !name.matches("prepared-generation-[0-9]{20}"))
            throw new IllegalArgumentException("Invalid prepared generation path.");
        try {
            long value = Long.parseLong(name.substring("prepared-generation-".length()));
            if (value < 1 || !generationName(value).equals(name)) throw new IllegalArgumentException();
            return value;
        } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Invalid prepared generation path.", invalid); }
    }
    private static GenerationSelection generationSelection(Path root) {
        Path selector = root.resolve(GENERATION_SELECTOR);
        if (absent(selector)) return null;
        try {
            String[] fields = text(selector, 160).split("\n", -1);
            if (fields.length != 5 || !fields[0].equals("prepared-generation-selection-v1")
                    || !fields[1].matches("0|[1-9][0-9]{0,18}") || !slotName(fields[2])
                    || !fields[3].matches("[1-9][0-9]{0,18}") || !fields[4].isEmpty())
                return null;
            long generation = Long.parseLong(fields[1]);
            long next = Long.parseLong(fields[3]);
            if (pathGeneration(fields[2]) != generation || next <= generation) return null;
            return new GenerationSelection(generation, fields[2], next);
        } catch (IOException | RuntimeException invalid) { return null; }
    }
    private static String legacyActive(Path root) { return absent(root.resolve(SELECTOR)) ? SLOT : ALTERNATE; }
    private static String legacyOther(Path root) { return legacyActive(root).equals(SLOT) ? ALTERNATE : SLOT; }
    private static String explicitActive(Path root) {
        try {
            String value = text(root.resolve(UPGRADE_SELECTOR), 80);
            for (String name : SLOTS) if (value.equals("prepared-selection-v1\n" + name + "\n")) return name;
        } catch (IOException | RuntimeException unavailable) { /* Invalid; never authorize launch. */ }
        return null;
    }
    private static String activeName(Path root) {
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            GenerationSelection selection = generationSelection(root);
            return selection == null ? null : selection.slot();
        }
        if (!absent(root.resolve(UPGRADE_SELECTOR))) {
            String name = explicitActive(root);
            if (name != null) return name;
        }
        return legacyActive(root);
    }
    static boolean ownsSlot(Path root) {
        return !physicalSlots(root).isEmpty() || !absent(root.resolve(SELECTOR))
                || !absent(root.resolve(UPGRADE_SELECTOR)) || !absent(root.resolve(GENERATION_SELECTOR));
    }
    // An incomplete first publication cannot authorize either an apparent old or new build.
    static boolean pendingUpgrade(Path root) {
        GenerationSelection active = generationSelection(root);
        for (Path slot : physicalSlots(root)) {
            if (absent(slot.resolve(CANDIDATE_PROOF))) continue;
            if (active == null) return true;
            if (active.slot().equals(slot.getFileName().toString())) continue;
            try {
                if (readGenerationCandidate(slot).generation() >= active.nextGeneration()) return true;
            } catch (IOException | RuntimeException invalid) { return true; }
        }
        return absent(root.resolve(GENERATION_SELECTOR))
                && absent(root.resolve(UPGRADE_SELECTOR)) && !absent(root.resolve(UPGRADE));
    }
    // Small immutable review identity; the locked recovery still rehashes every protected slot.
    static String pendingUpgradeReview(Path root, String title) {
        if (!absent(root.resolve(GENERATION_SELECTOR))) return generationCandidateReview(root, title);
        return pendingUpgradeIdentity(root, title);
    }

    // Catalogue/UI review only: bounded journal and metadata, never a payload verification.
    // Mutation still requires the full locked recovery checks below.
    static String pendingUpgradeIdentity(Path root, String title) {
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            try {
                PendingGeneration pending = pendingGeneration(root, title);
                return pending == null ? null : generationIdentity(pending.path(), title);
            } catch (IOException | RuntimeException invalid) { return null; }
        }
        if (!pendingUpgrade(root) || !validTitle(title) || !Files.isDirectory(root, NO_LINK)
                || !absent(root.resolve(SELECTOR)) && !Files.isRegularFile(root.resolve(SELECTOR), NO_LINK)) return null;
        Path first = root.resolve(legacyActive(root)), second = root.resolve(legacyOther(root)), third = root.resolve(UPGRADE);
        Edition old = recordedSlot(root, title, first), retained = recordedSlot(root, title, second), candidate = recordedSlot(root, title, third);
        if (old == null || retained == null || candidate == null || !Files.isDirectory(third, NO_LINK)) return null;
        try {
            String proof = text(third.resolve(UPGRADE_PROOF), 256);
            String[] f = proof.split("\n", -1);
            if (f.length != 6 || !f[0].equals("prepared-upgrade-v1") || !f[1].equals(legacyActive(root)) || !f[5].isEmpty()
                    || !f[2].matches("[A-Za-z0-9+/]{43}=") || !f[3].matches("[A-Za-z0-9+/]{43}=")
                    || !f[4].matches("[A-Za-z0-9+/]{43}=")) return null;
            return PreparedCheckpoint.digest("pending-upgrade-v1", title, old.toString(), retained.toString(), candidate.toString(), proof);
        } catch (IOException | RuntimeException invalid) { return null; }
    }
    static boolean validSelector(Path root) {
        if (!absent(root) && !slotInventoryAvailable(root)) return false;
        if (!absent(root.resolve(SELECTOR)) && !Files.isRegularFile(root.resolve(SELECTOR), NO_LINK)) return false;
        for (Path slot : physicalSlots(root))
            if (!slotName(slot.getFileName().toString()) || !Files.isDirectory(slot, NO_LINK)) return false;
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            GenerationSelection selection = generationSelection(root);
            if (selection == null || !Files.isDirectory(root.resolve(selection.slot()), NO_LINK)
                    || pendingUpgrade(root)) return false;
            try {
                for (Path slot : physicalSlots(root))
                    if (pathGeneration(slot.getFileName().toString()) >= selection.nextGeneration()) return false;
                return true;
            } catch (IllegalArgumentException invalid) { return false; }
        }
        if (absent(root.resolve(UPGRADE_SELECTOR))) return !pendingUpgrade(root);
        String name = explicitActive(root);
        return name != null && Files.isDirectory(root.resolve(name), NO_LINK);
    }
    static List<Path> physicalSlots(Path root) {
        var result = new java.util.TreeSet<String>();
        for (String name : SLOTS) if (!absent(root.resolve(name))) result.add(name);
        if (Files.isDirectory(root, NO_LINK)) {
            try (var entries = Files.newDirectoryStream(root)) {
                for (Path entry : entries) {
                    String name = entry.getFileName().toString();
                    if (name.startsWith("prepared-generation-")) result.add(name);
                }
            } catch (IOException | SecurityException ignored) {}
        }
        return result.stream().map(root::resolve).collect(java.util.stream.Collectors.toList());
    }
    private static boolean slotInventoryAvailable(Path root) {
        if (!Files.isDirectory(root, NO_LINK)) return false;
        try (var entries = Files.newDirectoryStream(root)) {
            var iterator = entries.iterator();
            while (iterator.hasNext()) iterator.next();
            return true;
        } catch (IOException | SecurityException unavailable) { return false; }
    }
    static boolean explicitSelection(Path root) { return !absent(root.resolve(UPGRADE_SELECTOR)) || !absent(root.resolve(GENERATION_SELECTOR)); }
    static void verifyActiveForCleanup(Path root, String title, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (!validSelector(root) || !frameSeen(root)) throw new IOException("No confirmed active build frame.");
        verifyComplete(root, slot(root, false), recordedEdition(root, title), check);
    }
    static List<Path> retainedSlots(Path root) {
        String active = activeName(root);
        if (active == null) return physicalSlots(root);
        return physicalSlots(root).stream().filter(path -> !path.getFileName().toString().equals(active))
                .collect(java.util.stream.Collectors.toList());
    }
    static boolean canSwitchRetained(Path root) { return validSelector(root) && retainedSlots(root).size() == 1; }
    static boolean emptyRetained(Path root) { return validSelector(root) && retainedSlots(root).isEmpty(); }
    static Path slot(Path root, boolean other) {
        String active = activeName(root);
        if (active == null) return root.resolve(SLOT);
        if (!other) return root.resolve(active);
        return retainedSlots(root).stream().findFirst().orElseGet(() -> root.resolve(active.equals(SLOT) ? ALTERNATE : SLOT));
    }
    static Path modules(Path root) { return slot(root, false).resolve("modules"); }
    static boolean needsInstalledData(Path root) {
        if (!validSelector(root)) return true;
        for (Path dir : physicalSlots(root)) {
            if (!Files.isDirectory(dir, NO_LINK) || !absent(dir.resolve("requires-app0"))) return true;
        }
        return false;
    }

    static boolean frameSeen(Path root) {
        return validSelector(root) && Files.isDirectory(slot(root, false), NO_LINK)
                && Files.isRegularFile(slot(root, false).resolve(FIRST_FRAME), NO_LINK);
    }

    static boolean noteFrame(Path root, Path started, long initial, long current) throws IOException {
        if (initial < 0 || current <= initial || !validSelector(root) || !started.equals(slot(root, false))
                || !Files.isDirectory(started, NO_LINK)) return false;
        if (!frameSeen(root)) Files.createFile(started.resolve(FIRST_FRAME));
        return true;
    }

    /** A fresh guest flip is startup evidence only. Never infer success from loading SDL. */
    public static void observeLaunch(android.app.Activity activity, String title,
                                     java.nio.channels.FileChannel session) {
        if (!validTitle(title) || session == null || !session.isOpen()) return;
        Path root = activity.getFilesDir().toPath().resolve("games").resolve(title);
        if (!ownsSlot(root) || frameSeen(root)) return;
        Path started = slot(root, false);
        long[] samples = new long[HudFrameSamples.RING_SIZE];
        long initial;
        try { initial = GameHud.snapshot(samples); }
        catch (LinkageError | RuntimeException unavailable) { return; }
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        long until = android.os.SystemClock.uptimeMillis() + 120_000;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (!session.isOpen() || activity.isFinishing() || activity.isDestroyed()
                        || android.os.SystemClock.uptimeMillis() > until) return;
                try {
                    if (!noteFrame(root, started, initial, GameHud.snapshot(samples)))
                        main.postDelayed(this, 400);
                } catch (IOException | LinkageError | RuntimeException unavailable) {
                    // Keep the warning when the bridge or storage cannot establish a launch.
                }
            }
        }, 400);
    }

    // Catalogue identity is metadata only. It does not authorize loading a prepared module.
    static Edition recordedEdition(Path root, String title) {
        return recordedEdition(root, title, false);
    }

    static Edition recordedEdition(Path root, String title, boolean other) {
        return validSelector(root) || pendingUpgradeIdentity(root, title) != null ? recordedSlot(root, title, slot(root, other)) : null;
    }
    static Edition recordedSlot(Path root, String title, Path slot) {
        try {
            if (!slot.getParent().equals(root) || !slotName(slot.getFileName().toString())
                    || !Files.isDirectory(root, NO_LINK) || !Files.isDirectory(root.resolve("fs"), NO_LINK)
                    || !Files.isDirectory(slot, NO_LINK)) return null;
            if (Files.exists(slot.resolve("requires-app0"), NO_LINK)
                    && !Files.isRegularFile(root.resolve("fs/app0/sce_sys/param.sfo"), NO_LINK)) return null;
            var stored = text(slot.resolve("edition"), 160).split("\n", -1);
            if ((stored.length != 4 && stored.length != 5) || !stored[0].equals(title)
                    || !stored[stored.length - 1].isEmpty()) return null;
            return new Edition(title, stored[1], Long.parseLong(stored[2]), stored.length == 5 ? stored[3] : null);
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    static boolean matchesInstall(Edition edition, long packageUpdated, String compatibility) {
        // Legacy editions do not describe their compiler/runtime: keep the original install restriction.
        return edition.compatibility() == null ? edition.packageUpdated() == packageUpdated
                : edition.compatibility().equals(compatibility);
    }

    static Edition open(Path root, String title, long packageUpdated, String compatibility) {
        if (!validSelector(root) || LegacyPkgPublication.pendingPlain(root)) return null;
        var edition = recordedEdition(root, title);
        if (edition == null || !matchesInstall(edition, packageUpdated, compatibility)) return null;
        try {
            verify(modules(root), edition);
            return edition;
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    /** Launch-only, signed-package reviewed prior identity. All mutation/upgrade
     * paths keep using the exact current-token methods above. */
    static Edition openForLaunch(Path root, String title, long updated, PreparedLaunchCompatibility policy) {
        Edition exact = open(root, title, updated, policy.current());
        if (exact != null) return exact;
        Edition older = recordedEdition(root, title);
        if (older == null || !policy.permitsPrior(older.compatibility())) return null;
        Edition checked = open(root, title, updated, older.compatibility());
        // A previously generated module without its bounded manifest cannot use the reviewed-prior route.
        return checked != null && warningFingerprint(root, checked, true) != null ? checked : null;
    }

    private static String warningFileIdentity(Path path) throws IOException {
        var attrs = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, NO_LINK);
        if (!attrs.isRegularFile()) throw new IOException("Invalid warning file");
        return String.valueOf(attrs.fileKey()) + ":" + attrs.creationTime() + ":" + attrs.lastModifiedTime() + ":" + attrs.size();
    }

    /** Cheap identity of this active generation and recorded compiler manifest.
     * Actual prior-module checksum is reverified with the title lock before SDL. */
    static String warningFingerprint(Path root, Edition edition, boolean requireManifest) {
        try {
            if (!validSelector(root) || LegacyPkgPublication.pendingPlain(root)
                    || !edition.equals(recordedEdition(root, edition.title()))) return null;
            Path selected = slot(root, false), stamp = selected.resolve("modules.sha256");
            var fields = new java.util.ArrayList<String>();
            fields.add(selected.getFileName().toString());
            fields.add(String.valueOf(generationSelection(root)));
            fields.add(warningFileIdentity(selected.resolve("edition")));
            if (Files.notExists(stamp, NO_LINK)) {
                if (requireManifest) return null;
                fields.add("no-manifest");
            } else {
                if (!Files.isRegularFile(stamp, NO_LINK)) return null;
                try (InputStream in = Files.newInputStream(stamp, NO_LINK)) {
                    byte[] digest = StreamReads.read(in, 33);
                    if (digest.length != 32) return null;
                    fields.add(java.util.Base64.getEncoder().encodeToString(digest));
                }
            }
            try (var entries = Files.list(selected.resolve("modules"))) {
                var list = entries.sorted().limit(19).collect(StreamLists.immutable());
                if (list.size() > 18) return null;
                for (Path file : list) {
                    fields.add(file.getFileName().toString());
                    fields.add(warningFileIdentity(file));
                }
            }
            if (!edition.equals(recordedEdition(root, edition.title())) || !selected.equals(slot(root, false))) return null;
            return PreparedCheckpoint.digest(fields.toArray(new String[0]));
        } catch (IOException | RuntimeException invalid) { return null; }
    }

    static Edition open(Path root, String title, long packageUpdated) {
        return open(root, title, packageUpdated, null);
    }

    private static String text(Path path, int limit) throws IOException {
        requireFile(path);
        try (InputStream in = Files.newInputStream(path, NO_LINK)) {
            byte[] bytes = StreamReads.read(in, limit + 1);
            if (bytes.length > limit) throw new IOException("Prepared build metadata is too large.");
            return new String(bytes, StandardCharsets.US_ASCII);
        }
    }

    private static void requireFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, NO_LINK) || Files.size(path) == 0)
            throw new IOException("Incomplete prepared build.");
    }

    static void verify(Path modules, Edition edition) throws IOException {
        if (!Files.isDirectory(modules, NO_LINK)) throw new IOException("Missing prepared modules.");
        requireFile(modules.resolve("game.img"));
        var launch = text(modules.resolve("launch.txt"), 4096).split("\n", -1);
        if (launch.length != 8 || !launch[0].equals("arg $FILES/game.img")
                || !launch[1].matches("arg [1-9a-f][0-9a-f]{0,7}")
                || !launch[2].equals("arg 100000000000")
                || !launch[3].equals("env RECOMP_TITLE=" + edition.title())
                || !launch[4].equals("env RECOMP_GAME_VERSION=" + edition.version())
                || !launch[5].equals("env RECOMP_LOG=0") || !launch[7].isEmpty())
            throw new IOException("Invalid prepared launch descriptor.");
        String prefix = "env RECOMP_MODULES=";
        if (!launch[6].startsWith(prefix)) throw new IOException("Invalid prepared module list.");
        var expected = new java.util.HashSet<>(List.of("game.img", "launch.txt", library(edition.title())));
        String names = launch[6].substring(prefix.length());
        if (!names.isEmpty()) {
            var images = names.split(",", -1);
            if (images.length > 15) throw new IOException("Too many prepared module images.");
            for (String name : images) {
                if (!name.matches("\\$FILES/mod_[a-z][a-z0-9_]{0,23}[.]img")
                        || !expected.add(name.substring(7)))
                    throw new IOException("Invalid prepared module image.");
                requireFile(modules.resolve(name.substring(7)));
            }
        }
        try (var entries = Files.list(modules)) {
            if (!expected.equals(entries.map(path -> path.getFileName().toString())
                    .collect(java.util.stream.Collectors.toSet())))
                throw new IOException("Unexpected prepared module output.");
        }
        Path guest = modules.resolve(library(edition.title()));
        requireFile(guest);
        try (var in = Files.newInputStream(guest, NO_LINK)) {
            byte[] header = StreamReads.read(in, 64);
            if (header.length != 64 || header[0] != 0x7f || header[1] != 'E' || header[2] != 'L'
                    || header[3] != 'F' || header[4] != 2 || header[5] != 1 || header[6] != 1)
                throw new IOException("Invalid prepared guest library.");
            var elf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            if (elf.getShort(16) != 3 || elf.getShort(18) != 183 || elf.getInt(20) != 1)
                throw new IOException("Invalid prepared guest architecture.");
        }
    }

    // Bind the launch descriptor to the reviewed slot order, including restored compiler output.
    static void verifyStartup(Path modules, Edition edition, List<String> expected) throws IOException {
        verify(modules, edition);
        String images = expected.stream().map(name -> "$FILES/mod_" + name + ".img")
                .collect(java.util.stream.Collectors.joining(","));
        if (edition.compatibility() == null || expected.isEmpty()
                || !text(modules.resolve("launch.txt"), 4096).split("\n", -1)[6].equals("env RECOMP_MODULES=" + images))
            throw new IOException("Compiled startup modules differ from the reviewed selection.");
    }

    /** A fresh title directory is reserved before a single atomic visibility point. */
    static void publish(Path games, Path staged, Edition edition) throws IOException {
        publish(games, staged, edition, null);
    }

    private static void stamp(Path staged, Edition edition, Path app0) throws IOException {
        if (app0 != null) {
            if (!Files.isDirectory(app0, NO_LINK)
                    || !Files.isRegularFile(app0.resolve("sce_sys/param.sfo"), NO_LINK))
                throw new IOException("The staged game data is missing.");
            Files.createFile(staged.resolve("requires-app0"));
        }
        verify(staged.resolve("modules"), edition);
        String identity = edition.compatibility() == null ? "" : edition.compatibility() + "\n";
        byte[] metadata = (edition.title() + "\n" + edition.version()
                + "\n" + edition.packageUpdated() + "\n" + identity).getBytes(StandardCharsets.US_ASCII);
        Files.write(staged.resolve("edition"), metadata, java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    /** Caller holds the non-recovering title lock. Never overwrite either build. */
    static void replace(Path root, Path staged, Edition edition, Edition reviewed, Path data,
                        PreparedBuildRequest.Checkpoint check) throws IOException {
        if (reviewed == null || !reviewed.equals(recordedEdition(root, edition.title()))
                || !reviewed.version().equals(edition.version()) || edition.compatibility() == null
                || !emptyRetained(root)
                || Files.exists(slot(root, false).resolve("requires-app0"), NO_LINK) != (data != null))
            throw new IOException("The installed build changed or already has a retained copy.");
        if (data != null) PreparedDataMatch.requireSame(root.resolve("fs/app0"), data, check);
        publishGeneration(root, staged, edition, data, false, check);
    }

    static void selectOther(Path root, Edition active, Edition target, long updated, String token)
            throws IOException {
        if (active == null || target == null || !active.title().equals(target.title())
                || !active.version().equals(target.version()) || !matchesInstall(target, updated, token)
                || !active.equals(recordedEdition(root, active.title()))
                || !canSwitchRetained(root)
                || !target.equals(recordedEdition(root, active.title(), true)))
            throw new IOException("The other build changed or is incompatible with this app.");
        verify(slot(root, true).resolve("modules"), target);
        Path marker = root.resolve(SELECTOR);
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            long generation = pathGeneration(slot(root, true).getFileName().toString());
            GenerationSelection current = generationSelection(root);
            if (current == null) throw new IOException("The prepared generation selector is invalid.");
            writeGenerationSelection(root, generation, slot(root, true).getFileName().toString(),
                    current.nextGeneration());
        } else if (!absent(root.resolve(UPGRADE_SELECTOR))) {
            writeSelection(root, slot(root, true).getFileName().toString(), true);
        } else if (Files.exists(marker, NO_LINK)) Files.delete(marker);
        else Files.createFile(marker);
    }

    /** Reviewed identity for the exceptional bounded upgrade. No capability or token is inferred from a file name. */
    record UpgradeReview(String activeSlot, Edition retained, String token, String reviewedStamps) {
        UpgradeReview {
            if (!slotName(activeSlot) || retained == null
                    || token == null || !token.matches("[0-9a-f]{64}") || reviewedStamps == null || !reviewedStamps.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid incompatible upgrade review.");
        }
        String encode() {
            return activeSlot + "|" + retained.title() + "|" + retained.version() + "|" + retained.packageUpdated()
                    + "|" + retained.compatibility() + "|" + token + "|" + reviewedStamps;
        }
        static UpgradeReview decode(String value) {
            if (value == null || value.length() > 320) throw new IllegalArgumentException("Invalid upgrade review.");
            String[] f = value.split("\\|", -1);
            if (f.length != 7) throw new IllegalArgumentException("Invalid upgrade review.");
            return new UpgradeReview(f[0], new Edition(f[1], f[2], Long.parseLong(f[3]), f[4]), f[5], f[6]);
        }
    }
    private record SlotStamp(String slot, String hash) {}
    private record GenerationCandidate(long generation, long baseGeneration, String activeSlot,
                                       Edition edition, boolean strictOld, String selectorHash, List<SlotStamp> slots,
                                       String candidateHash) {}

    private static String selectorText(long generation, String name, long nextGeneration) {
        return "prepared-generation-selection-v1\n" + generation + "\n" + name + "\n" + nextGeneration + "\n";
    }

    private static void writeGenerationSelection(Path root, long generation, String name, long next) throws IOException {
        if (!slotName(name) || generation != pathGeneration(name) || next <= generation
                || !Files.isDirectory(root.resolve(name), NO_LINK))
            throw new IOException("Invalid prepared generation selection.");
        Path target = root.resolve(GENERATION_SELECTOR);
        boolean replacing = !absent(target);
        if (replacing && generationSelection(root) == null)
            throw new IOException("The prepared generation selector is invalid.");
        Path temp = root.resolve(".prepared-generation-selection-" + java.util.UUID.randomUUID());
        try {
            forceWrite(temp, selectorText(generation, name, next));
            if (replacing) Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }

    private static void ensureGenerationSelection(Path root) throws IOException {
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            if (generationSelection(root) == null || !validSelector(root))
                throw new IOException("The prepared generation selector is invalid.");
            return;
        }
        if (pendingUpgrade(root)) throw new IOException("Resume the pending prepared upgrade first.");
        String current = activeName(root);
        if (current == null || !Files.isDirectory(root.resolve(current), NO_LINK))
            throw new IOException("The active prepared build cannot be identified.");
        long generation = pathGeneration(current);
        writeGenerationSelection(root, generation, current, nextGeneration(root));
    }

    private static long nextGeneration(Path root) throws IOException {
        GenerationSelection active = generationSelection(root);
        long max = active == null ? 0 : active.nextGeneration() - 1;
        for (Path slot : physicalSlots(root)) {
            String name = slot.getFileName().toString();
            if (name.startsWith("prepared-generation-")) max = Math.max(max, pathGeneration(name));
        }
        if (max == Long.MAX_VALUE) throw new IOException("Prepared generation identifiers are exhausted.");
        return max + 1;
    }

    private static GenerationCandidate readGenerationCandidate(Path slot) throws IOException {
        String[] f = text(slot.resolve(CANDIDATE_PROOF), CANDIDATE_JOURNAL_LIMIT).split("\n", -1);
        if (f.length < 12 || !f[0].equals("prepared-generation-candidate-v1")
                || !f[1].matches("[1-9][0-9]{0,18}") || !f[2].matches("0|[1-9][0-9]{0,18}")
                || !slotName(f[3]) || !validTitle(f[4]) || !validVersion(f[5])
                || !f[6].matches("[1-9][0-9]{0,18}") || !f[7].matches("[0-9a-f]{64}")
                || !f[8].matches("strict|ordinary") || !f[9].matches("[0-9a-f]{64}")
                || !f[10].matches("[1-9][0-9]{0,8}")
                || !f[f.length - 1].isEmpty())
            throw new IOException("Invalid prepared generation candidate journal.");
        long generation = Long.parseLong(f[1]), baseGeneration = Long.parseLong(f[2]);
        if (!generationName(generation).equals(slot.getFileName().toString())
                || pathGeneration(f[3]) != baseGeneration) throw new IOException("Prepared generation binding changed.");
        int count = Integer.parseInt(f[10]);
        if (f.length != 13 + count) throw new IOException("Invalid prepared generation inventory.");
        var stamps = new java.util.ArrayList<SlotStamp>();
        var names = new java.util.HashSet<String>();
        for (int i = 0; i < count; i++) {
            String[] row = f[11 + i].split("\\t", -1);
            if (row.length != 2 || !slotName(row[0]) || !row[1].matches("[A-Za-z0-9+/]{43}=")
                    || !names.add(row[0])) throw new IOException("Invalid prepared generation inventory.");
            stamps.add(new SlotStamp(row[0], row[1]));
        }
        String candidateHash = f[11 + count];
        if (!candidateHash.matches("[A-Za-z0-9+/]{43}=")) throw new IOException("Invalid prepared candidate checksum.");
        return new GenerationCandidate(generation, baseGeneration, f[3],
                new Edition(f[4], f[5], Long.parseLong(f[6]), f[7]), f[8].equals("strict"),
                f[9], List.copyOf(stamps), candidateHash);
    }

    private record PendingGeneration(Path path, GenerationCandidate candidate, GenerationSelection active,
                                     List<Path> old) {}

    // The selected generation number, not the first directory carrying a historical proof,
    // identifies the one pending candidate. Retained generated slots keep their journals.
    private static PendingGeneration pendingGeneration(Path root, String title) throws IOException {
        if (!validTitle(title) || !Files.isDirectory(root, NO_LINK) || !slotInventoryAvailable(root)
                || !pendingUpgrade(root)) return null;
        GenerationSelection active = generationSelection(root);
        if (active == null) return null;
        List<Path> inventory = physicalSlots(root);
        Path path = root.resolve(generationName(active.nextGeneration()));
        if (!inventory.contains(path) || !Files.isDirectory(path, NO_LINK)
                || !Files.isDirectory(root.resolve(active.slot()), NO_LINK)) return null;
        for (Path item : inventory) {
            if (!slotName(item.getFileName().toString()) || !Files.isDirectory(item, NO_LINK)
                    || !item.equals(path) && pathGeneration(item.getFileName().toString()) >= active.nextGeneration())
                return null;
        }
        GenerationCandidate candidate = readGenerationCandidate(path);
        if (!candidate.edition().title().equals(title) || candidate.generation() != active.nextGeneration()
                || candidate.baseGeneration() != active.generation() || !candidate.activeSlot().equals(active.slot())
                || !candidate.edition().equals(recordedSlot(root, title, path))
                || !candidate.selectorHash().equals(PreparedCheckpoint.digest(
                        "prepared-generation-selector-v1", selectorText(active.generation(), active.slot(),
                                active.nextGeneration())))) return null;
        List<Path> old = inventory.stream().filter(item -> !item.equals(path)).collect(StreamLists.immutable());
        if (old.size() != candidate.slots().size()) return null;
        for (int i = 0; i < old.size(); i++) {
            Edition edition = recordedSlot(root, title, old.get(i));
            if (!old.get(i).getFileName().toString().equals(candidate.slots().get(i).slot())
                    || edition == null || !edition.version().equals(candidate.edition().version())) return null;
        }
        return new PendingGeneration(path, candidate, active, old);
    }

    private static String generationIdentity(Path path, String title) throws IOException {
        return PreparedCheckpoint.digest("prepared-generation-pending-v1", title,
                text(path.resolve(CANDIDATE_PROOF), CANDIDATE_JOURNAL_LIMIT));
    }

    private static String generationCandidateReview(Path root, String title) {
        try {
            PendingGeneration pending = pendingGeneration(root, title);
            if (pending == null) return null;
            for (int i = 0; i < pending.old().size(); i++)
                if (!pending.candidate().slots().get(i).hash().equals(hash(pending.old().get(i), () -> {}))) return null;
            if (!pending.candidate().candidateHash().equals(upgradeHash(pending.path(), () -> {}))) return null;
            return generationIdentity(pending.path(), title);
        } catch (IOException | RuntimeException invalid) { return null; }
    }

    // Structural readiness only; this predicate may offer review even when a payload later fails verification.
    static boolean upgradeEligible(Path root, Edition reviewed, String token) {
        if (reviewed == null || token == null || !token.matches("[0-9a-f]{64}") || reviewed.compatibility() == null
                || token.equals(reviewed.compatibility()) || !validSelector(root)
                || !absent(root.resolve(".update")) || LegacyPkgPublication.pending(root)
                || !reviewed.equals(recordedEdition(root, reviewed.title()))) return false;
        List<Path> retainedPaths = retainedSlots(root);
        if (retainedPaths.isEmpty() || Files.isSymbolicLink(root.resolve("fs/app0"))) return false;
        boolean data = !absent(slot(root, false).resolve("requires-app0"));
        for (Path path : physicalSlots(root)) {
            Edition edition = recordedSlot(root, reviewed.title(), path);
            if (edition == null || edition.compatibility() == null || token.equals(edition.compatibility())
                    || !edition.version().equals(reviewed.version())
                    || data != !absent(path.resolve("requires-app0"))
                    || !Files.isDirectory(path.resolve("modules"), NO_LINK)
                    || !Files.isRegularFile(path.resolve("modules.sha256"), NO_LINK)
                    || data && (!Files.isRegularFile(path.resolve("requires-app0"), NO_LINK)
                    || !Files.isRegularFile(path.resolve("app0.sha256"), NO_LINK))) return false;
        }
        return true;
    }

    static UpgradeReview upgradeReview(Path root, Edition reviewed, String token) {
        if (!upgradeEligible(root, reviewed, token)) return null;
        try {
            List<Path> retainedPaths = retainedSlots(root);
            if (retainedPaths.isEmpty()) return null;
            Edition retained = recordedSlot(root, reviewed.title(), retainedPaths.get(0));
            if (retained == null) return null;
            var stamps = new java.util.ArrayList<String>();
            for (Path path : physicalSlots(root)) {
                Edition edition = recordedSlot(root, reviewed.title(), path);
                if (edition == null || edition.compatibility() == null || token.equals(edition.compatibility())
                        || !edition.version().equals(reviewed.version())) return null;
                verifyComplete(root, path, edition, () -> {});
                stamps.add(path.getFileName() + ":" + hash(path, () -> {}));
            }
            stamps.add(0, "upgrade-generations-v2");
            return new UpgradeReview(activeName(root), retained, token,
                    PreparedCheckpoint.digest(stamps.toArray(new String[0])));
        } catch (IOException | RuntimeException unavailable) { return null; }
    }

    private static String hash(Path slot, PreparedBuildRequest.Checkpoint check) throws IOException {
        return java.util.Base64.getEncoder().encodeToString(PreparedDataMatch.fingerprint(slot, check));
    }
    private static String upgradeHash(Path slot, PreparedBuildRequest.Checkpoint check) throws IOException {
        return java.util.Base64.getEncoder().encodeToString(PreparedDataMatch.upgradeFingerprint(slot, check));
    }
    private static void verifyComplete(Path root, Path slot, Edition edition, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (edition == null) throw new IOException("Incomplete upgrade edition.");
        verify(slot.resolve("modules"), edition);
        if (!PreparedDataMatch.verifyModules(slot, check)) throw new IOException("Compiled checksum missing; preserve the old build.");
        Path requirement = slot.resolve("requires-app0");
        if (!absent(requirement)) {
            if (!Files.isRegularFile(requirement, NO_LINK) || Files.isSymbolicLink(root.resolve("fs/app0"))
                    || !PreparedDataMatch.verifyData(slot, root.resolve("fs/app0"), check))
                throw new IOException("Original game checksum unavailable; preserve the old build.");
        } else if (!absent(slot.resolve("app0.sha256"))) throw new IOException("Unexpected game-data checksum.");
    }
    private static void verifyOrdinaryOld(Path root, Path slot, Edition edition,
                                          PreparedBuildRequest.Checkpoint check) throws IOException {
        if (edition == null) throw new IOException("Incomplete prepared edition.");
        verify(slot.resolve("modules"), edition);
        Path moduleStamp = slot.resolve("modules.sha256");
        if (!absent(moduleStamp) && !PreparedDataMatch.verifyModules(slot, check))
            throw new IOException("The previous compiled checksum changed.");
        Path requirement = slot.resolve("requires-app0");
        if (!absent(requirement)) {
            if (!Files.isRegularFile(requirement, NO_LINK) || Files.isSymbolicLink(root.resolve("fs/app0"))
                    || !Files.isDirectory(root.resolve("fs/app0"), NO_LINK))
                throw new IOException("The previous game-data ownership changed.");
            Path dataStamp = slot.resolve("app0.sha256");
            if (!absent(dataStamp) && !PreparedDataMatch.verifyData(slot, root.resolve("fs/app0"), check))
                throw new IOException("The previous game-data checksum changed.");
        } else if (!absent(slot.resolve("app0.sha256")))
            throw new IOException("Unexpected previous game-data checksum.");
    }
    private static void forceWrite(Path file, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        try (var ch = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE, NO_LINK)) {
            var b = ByteBuffer.wrap(bytes);
            while (b.hasRemaining()) ch.write(b);
            ch.force(true);
        }
    }
    private static void writeSelection(Path root, String name, boolean replacing) throws IOException {
        if (!SLOTS.contains(name)) throw new IOException("Invalid active build selection.");
        Path target = root.resolve(UPGRADE_SELECTOR);
        if (replacing != !absent(target) || replacing && !Files.isRegularFile(target, NO_LINK))
            throw new IOException("The build selector changed.");
        Path temp = root.resolve(".prepared-selection-" + java.util.UUID.randomUUID());
        try {
            forceWrite(temp, "prepared-selection-v1\n" + name + "\n");
            if (replacing) Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }
    /** Caller holds title lock. Never overwrite or retire either protected build. */
    static void replaceUpgrade(Path root, Path staged, Edition edition, Edition reviewed, UpgradeReview review,
                               Path data, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (review == null || !review.equals(upgradeReview(root, reviewed, edition.compatibility()))
                || !edition.title().equals(reviewed.title()) || !edition.version().equals(reviewed.version())
                || (!absent(slot(root, false).resolve("requires-app0")) != (data != null)))
            throw new IOException("The reviewed incompatible builds changed.");
        for (Path protectedSlot : physicalSlots(root)) {
            Edition protectedEdition = recordedSlot(root, edition.title(), protectedSlot);
            if (protectedEdition == null) throw new IOException("A retained prepared generation cannot be identified.");
            verifyComplete(root, protectedSlot, protectedEdition, check);
        }
        if (data != null) PreparedDataMatch.requireSame(root.resolve("fs/app0"), data, check);
        if (!review.equals(upgradeReview(root, reviewed, edition.compatibility())))
            throw new IOException("The reviewed incompatible generations changed.");
        publishGeneration(root, staged, edition, data, true, check);
    }

    private static void publishGeneration(Path root, Path staged, Edition edition, Path data,
                                          boolean strictOld, PreparedBuildRequest.Checkpoint check) throws IOException {
        ensureGenerationSelection(root);
        GenerationSelection base = generationSelection(root);
        if (base == null || pendingUpgrade(root)) throw new IOException("A prepared generation is already pending.");
        List<Path> protectedSlots = physicalSlots(root);
        if (protectedSlots.isEmpty() || nextGeneration(root) == Long.MAX_VALUE)
            throw new IOException("The prepared generation inventory cannot be reviewed.");
        long generation = nextGeneration(root);
        String candidateName = generationName(generation);
        if (!absent(root.resolve(candidateName))) throw new IOException("The prepared generation destination is occupied.");
        var slots = new java.util.ArrayList<SlotStamp>();
        for (Path protectedSlot : protectedSlots) {
            Edition old = recordedSlot(root, edition.title(), protectedSlot);
            if (old == null) throw new IOException("A retained prepared generation cannot be identified.");
            if (strictOld) verifyComplete(root, protectedSlot, old, check);
            else verifyOrdinaryOld(root, protectedSlot, old, check);
            slots.add(new SlotStamp(protectedSlot.getFileName().toString(), hash(protectedSlot, check)));
        }
        if (!absent(staged.resolve(FIRST_FRAME)) || !absent(staged.resolve(UPGRADE_PROOF))
                || !absent(staged.resolve(CANDIDATE_PROOF)))
            throw new IOException("Unexpected prepared generation state.");
        stamp(staged, edition, data);
        verifyComplete(root, staged, edition, check);
        String selectorHash = PreparedCheckpoint.digest("prepared-generation-selector-v1",
                selectorText(base.generation(), base.slot(), base.nextGeneration()));
        String newHash = upgradeHash(staged, check);
        StringBuilder proof = new StringBuilder("prepared-generation-candidate-v1\n")
                .append(generation).append('\n').append(base.generation()).append('\n')
                .append(base.slot()).append('\n').append(edition.title()).append('\n')
                .append(edition.version()).append('\n').append(edition.packageUpdated()).append('\n')
                .append(edition.compatibility()).append('\n').append(strictOld ? "strict" : "ordinary").append('\n')
                .append(selectorHash).append('\n')
                .append(slots.size()).append('\n');
        for (SlotStamp old : slots) proof.append(old.slot()).append('\t').append(old.hash()).append('\n');
        proof.append(newHash).append('\n');
        if (proof.length() > CANDIDATE_JOURNAL_LIMIT)
            throw new IOException("The prepared generation journal exceeds its safe size limit.");
        forceWrite(staged.resolve(CANDIDATE_PROOF), proof.toString());
        check.check();
        if (!base.equals(generationSelection(root)) || !protectedSlots.equals(physicalSlots(root)))
            throw new IOException("The prepared generation inventory changed.");
        for (int i = 0; i < protectedSlots.size(); i++)
            if (!slots.get(i).hash().equals(hash(protectedSlots.get(i), check)))
                throw new IOException("A retained prepared generation changed.");
        if (!newHash.equals(upgradeHash(staged, check)))
            throw new IOException("The staged prepared generation changed.");
        Files.move(staged, root.resolve(candidateName), StandardCopyOption.ATOMIC_MOVE);
        // The moved candidate is its own durable journal until explicit recovery commits the selector.
        check.check();
        recoverUpgrade(root, edition.title(), edition.compatibility(), edition.packageUpdated(), check);
    }

    private static void recoverGenerationCandidate(Path root, String title, String token, long updated,
                                                   PreparedBuildRequest.Checkpoint check) throws IOException {
        String reviewed = pendingUpgradeReview(root, title);
        if (reviewed == null || token == null || !token.matches("[0-9a-f]{64}"))
            throw new IOException("No verifiable pending prepared generation.");
        PendingGeneration pending = pendingGeneration(root, title);
        if (pending == null) throw new IOException("No unique pending prepared generation.");
        GenerationCandidate candidate = pending.candidate();
        Path candidatePath = pending.path();
        if (candidate == null || candidatePath == null || !candidate.edition().title().equals(title)
                || !matchesInstall(candidate.edition(), updated, token)
                || !candidate.edition().compatibility().equals(token)
                || !absent(root.resolve(".update")) || LegacyPkgPublication.pending(root))
            throw new IOException("The pending prepared generation identity changed.");
        GenerationSelection active = generationSelection(root);
        if (active == null || active.generation() != candidate.baseGeneration()
                || !active.slot().equals(candidate.activeSlot())
                || !candidate.selectorHash().equals(PreparedCheckpoint.digest(
                        "prepared-generation-selector-v1", selectorText(active.generation(), active.slot(),
                                active.nextGeneration()))))
            throw new IOException("The pending prepared generation base selection changed.");
        Path selectedCandidatePath = candidatePath;
        List<Path> old = physicalSlots(root).stream().filter(path -> !path.equals(selectedCandidatePath)).collect(StreamLists.immutable());
        if (old.size() != candidate.slots().size()) throw new IOException("The pending generation inventory changed.");
        for (int i = 0; i < old.size(); i++) {
            SlotStamp stamp = candidate.slots().get(i);
            Edition edition = recordedSlot(root, title, old.get(i));
            if (!old.get(i).getFileName().toString().equals(stamp.slot()) || edition == null
                    || !edition.version().equals(candidate.edition().version())
                    || !stamp.hash().equals(hash(old.get(i), check)))
                throw new IOException("A protected prepared generation changed.");
            if (candidate.strictOld()) verifyComplete(root, old.get(i), edition, check);
            else verifyOrdinaryOld(root, old.get(i), edition, check);
        }
        if (!absent(candidatePath.resolve(FIRST_FRAME))
                || !candidate.candidateHash().equals(upgradeHash(candidatePath, check)))
            throw new IOException("The pending candidate bytes changed.");
        verifyComplete(root, candidatePath, candidate.edition(), check);
        check.check();
        if (!reviewed.equals(pendingUpgradeReview(root, title)) || !active.equals(generationSelection(root)))
            throw new IOException("The pending prepared generation review changed.");
        if (candidate.generation() != active.nextGeneration())
            throw new IOException("The pending prepared generation number is not the next generation.");
        writeGenerationSelection(root, candidate.generation(), candidatePath.getFileName().toString(),
                candidate.generation() + 1);
    }

    /** Caller holds title lock, explicit reviewed recovery only. No lost slot is reconstructed or removed. */
    static void recoverUpgrade(Path root, String title, String token, long updated,
                               PreparedBuildRequest.Checkpoint check) throws IOException {
        if (!absent(root.resolve(GENERATION_SELECTOR))) {
            recoverGenerationCandidate(root, title, token, updated, check);
            return;
        }
        recoverLegacyUpgrade(root, title, token, updated, check);
    }

    private static void recoverLegacyUpgrade(Path root, String title, String token, long updated,
                                             PreparedBuildRequest.Checkpoint check) throws IOException {
        if (pendingUpgradeReview(root, title) == null || token == null || !token.matches("[0-9a-f]{64}")
                || !absent(root.resolve(SELECTOR)) && !Files.isRegularFile(root.resolve(SELECTOR), NO_LINK)
                || !absent(root.resolve(".update")) || LegacyPkgPublication.pending(root))
            throw new IOException("No verifiable pending upgrade.");
        Path first = root.resolve(legacyActive(root)), second = root.resolve(legacyOther(root)), third = root.resolve(UPGRADE);
        String[] proof = text(third.resolve(UPGRADE_PROOF), 256).split("\n", -1);
        Edition old = recordedSlot(root, title, first), retained = recordedSlot(root, title, second), candidate = recordedSlot(root, title, third);
        if (proof.length != 6 || !proof[0].equals("prepared-upgrade-v1") || !proof[1].equals(legacyActive(root))
                || !proof[5].isEmpty() || old == null || retained == null || candidate == null
                || old.compatibility() == null || retained.compatibility() == null || token.equals(old.compatibility())
                || token.equals(retained.compatibility()) || !token.equals(candidate.compatibility()) || !matchesInstall(candidate, updated, token)
                || !old.version().equals(candidate.version()) || !retained.version().equals(candidate.version())
                || !absent(third.resolve(FIRST_FRAME))) throw new IOException("The pending upgrade identity changed.");
        boolean requires = !absent(first.resolve("requires-app0"));
        if (requires != !absent(second.resolve("requires-app0")) || requires != !absent(third.resolve("requires-app0")))
            throw new IOException("The pending upgrade data ownership changed.");
        verifyComplete(root, first, old, check); verifyComplete(root, second, retained, check); verifyComplete(root, third, candidate, check);
        if (!proof[2].equals(hash(first, check)) || !proof[3].equals(hash(second, check)) || !proof[4].equals(upgradeHash(third, check)))
            throw new IOException("The pending upgrade bytes changed; no selection was made.");
        check.check();
        writeSelection(root, UPGRADE, false);
        writeGenerationSelection(root, pathGeneration(UPGRADE), UPGRADE, nextGeneration(root));
    }

    static void publish(Path games, Path staged, Edition edition, Path app0) throws IOException {
        stamp(staged, edition, app0);
        Files.createDirectories(games);
        if (!Files.isDirectory(games, NO_LINK)) throw new IOException("Invalid private games directory.");
        Path root = games.resolve(edition.title());
        Files.createDirectory(root); // Never overlay an installed title or its save directory.
        Path fs = root.resolve("fs");
        Path data = fs.resolve("app0");
        boolean installedData = false;
        try {
            Files.createDirectory(fs);
            if (app0 != null) {
                Files.move(app0, data, StandardCopyOption.ATOMIC_MOVE);
                installedData = true;
            }
            Files.move(staged, root.resolve(SLOT), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            try {
                if (installedData) Files.move(data, app0, StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(fs);
                Files.delete(root);
            }
            catch (IOException cleanup) { failed.addSuppressed(cleanup); }
            throw failed;
        }
    }
}
