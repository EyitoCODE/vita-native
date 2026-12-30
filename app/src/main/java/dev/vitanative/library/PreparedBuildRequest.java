package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

record PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind,
                            String archivePrefix, PreparedPlay.Edition previous, int workers, int shaderMode,
                            String profile, String destination, boolean internal,
                            BuildQueueRecovery.Entry recovery, String jobId, String legacyToken,
                            PlainStartupSelection.Selection startup, PreparedPlay.UpgradeReview upgrade) {
    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind,
                         String archivePrefix, PreparedPlay.Edition previous, int workers, int shaderMode,
                         String profile, String destination, boolean internal,
                         BuildQueueRecovery.Entry recovery, String jobId, String legacyToken,
                         PlainStartupSelection.Selection startup) {
        this(title, version, main, modules, sourceKind, archivePrefix, previous, workers, shaderMode,
                profile, destination, internal, recovery, jobId, legacyToken, startup, null);
    }
    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind,
                         String archivePrefix, PreparedPlay.Edition previous, int workers, int shaderMode,
                         String profile, String destination, boolean internal,
                         BuildQueueRecovery.Entry recovery, String jobId) {
        this(title, version, main, modules, sourceKind, archivePrefix, previous, workers, shaderMode,
                profile, destination, internal, recovery, jobId, null, null);
    }

    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind,
                         String archivePrefix, PreparedPlay.Edition previous) {
        this(title, version, main, modules, sourceKind, archivePrefix, previous, 1, 2, null, null, false, null, null);
    }

    static final int MAX_WORKERS = 8;
    private static final long TWO_WORKER_MEMORY = 3L * 1024 * 1024 * 1024;
    private static final long EXTRA_WORKER_MEMORY = 1536L * 1024 * 1024;

    static boolean validWorkerCount(int requested) { return requested >= 1 && requested <= MAX_WORKERS; }

    static int workerCeiling(int cpus) { return Math.max(1, Math.min(MAX_WORKERS, cpus)); }

    static int workerLimit(int requested, int cpus, long available, boolean low) {
        // Retain the existing 3 GiB floor for two workers. Each extra slot needs another 1.5 GiB;
        // the compiler also budgets individual jobs and checks live free memory as work runs.
        if (!validWorkerCount(requested) || low || available < TWO_WORKER_MEMORY) return 1;
        int memoryLimit = (int)Math.min(MAX_WORKERS, 2 + (available - TWO_WORKER_MEMORY) / EXTRA_WORKER_MEMORY);
        return Math.min(requested, Math.min(workerCeiling(cpus), memoryLimit));
    }

    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind,
                         String archivePrefix) {
        this(title, version, main, modules, sourceKind, archivePrefix, null);
    }

    static PreparedPlay.Edition reviewed(android.os.Bundle b) {
        if (b == null || !b.containsKey("replace_title")) return null;
        return new PreparedPlay.Edition(b.getString("replace_title"), b.getString("replace_version"),
                b.getLong("replace_install"), b.getString("replace_token"));
    }

    static void remember(android.os.Bundle b, PreparedPlay.Edition previous) {
        if (previous == null) return;
        b.putString("replace_title", previous.title());
        b.putString("replace_version", previous.version());
        b.putLong("replace_install", previous.packageUpdated());
        b.putString("replace_token", previous.compatibility());
    }

    static PreparedPlay.UpgradeReview upgrade(android.os.Bundle b) {
        return b == null || !b.containsKey("prepared_upgrade") ? null : PreparedPlay.UpgradeReview.decode(b.getString("prepared_upgrade"));
    }
    static void rememberUpgrade(android.os.Bundle b, PreparedPlay.UpgradeReview upgrade) {
        if (upgrade != null) b.putString("prepared_upgrade", upgrade.encode());
    }

    /** Catalog membership and community ratings confer neither permission nor a veto. */
    static boolean supportsTarget(String title, boolean packagedProfile) {
        return PreparedPlay.validTitle(title) && !HostedBuild.TITLE.equals(title) && !packagedProfile;
    }

    boolean targetAvailable(Path root) {
        if (legacyToken != null) return classicPlainMigration()
                ? LegacyPkgPublication.matchesPlain(root, title, version, legacyToken)
                : LegacyPkgPublication.matches(root, legacyToken);
        if (stockPreparedRebuild() && !LegacyStockMigration.preparedCandidate(root, previous)) return false;
        if (upgrade != null) return upgrade.equals(PreparedPlay.upgradeReview(root, previous, upgrade.token()));
        return previous == null ? Files.notExists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                : previous.equals(PreparedPlay.recordedEdition(root, title)) && PreparedPlay.emptyRetained(root);
    }
    boolean classicPlainMigration() {
        return legacyToken != null && (sourceKind == PlainGameInput.FOLDER || sourceKind == PlainGameInput.ZIP);
    }
    boolean stockClassicMigration() { return HostedBuild.TITLE.equals(title) && classicPlainMigration(); }
    boolean stockPreparedRebuild() {
        return HostedBuild.TITLE.equals(title) && LegacyStockMigration.VERSION.equals(version)
                && previous != null && legacyToken == null && !internal
                && (sourceKind == PlainGameInput.FOLDER || sourceKind == PlainGameInput.ZIP);
    }
    boolean reviewedStockSource() { return stockClassicMigration() || stockPreparedRebuild(); }
    boolean supportsReviewedTarget(HostedBuild build) {
        return title.equals(build.titleId) && (supportsTarget(title, build.hasPackagedProfile())
                || stockClassicMigration() && build.exactStockMigrationProfile()
                || stockPreparedRebuild() && LegacyStockMigration.preparedCandidate(build, previous));
    }
    boolean sourceReviewedForQueue() {
        if (sourceKind == PlainGameInput.LINKED) return startup != null;
        return !reviewedStockSource() || LegacyStockMigration.exactSelection(startup);
    }
    static final String ACTION = "dev.vitanative.library.BUILD_PREPARED";
    static final String TOOLKIT = "prepared-builder.zip";
    private static final long INPUT_LIMIT = 128L * 1024 * 1024;
    private static final long KIT_LIMIT = 1024L * 1024 * 1024;

    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules) {
        this(title, version, main, modules, PlainGameInput.ELF, null);
    }

    PreparedBuildRequest(String title, String version, Uri main, List<Uri> modules, int sourceKind) {
        this(title, version, main, modules, sourceKind, null);
    }

    PreparedBuildRequest {
        if (!validWorkerCount(workers) || shaderMode < 1 || shaderMode > 3
                || !PreparedPlay.validTitle(title) || !PreparedPlay.validVersion(version)
                || previous != null && (!previous.title().equals(title) || !previous.version().equals(version))
                || upgrade != null && (previous == null || legacyToken != null || internal
                        || !upgrade.retained().title().equals(title) || !upgrade.retained().version().equals(version)
                        || previous.compatibility() == null || upgrade.retained().compatibility() == null
                        || upgrade.token().equals(previous.compatibility()) || upgrade.token().equals(upgrade.retained().compatibility()))
                || legacyToken != null && (previous != null || !internal || !legacyToken.matches("[0-9a-f]{64}")
                        || sourceKind != PlainGameInput.PKG && (sourceKind != PlainGameInput.FOLDER && sourceKind != PlainGameInput.ZIP
                            || !supportsTarget(title, false) && !(HostedBuild.TITLE.equals(title) && LegacyStockMigration.VERSION.equals(version))))
                || HostedBuild.TITLE.equals(title) && previous != null
                        && (!LegacyStockMigration.VERSION.equals(version) || internal || legacyToken != null
                            || sourceKind != PlainGameInput.FOLDER && sourceKind != PlainGameInput.ZIP)
                || !content(main) || sourceKind < PlainGameInput.ELF || sourceKind > PlainGameInput.LINKED
                || sourceKind == PlainGameInput.LINKED && (!internal || previous != null || legacyToken != null
                        || upgrade != null || !supportsTarget(title, false))
                || (startup != null && sourceKind != PlainGameInput.FOLDER && sourceKind != PlainGameInput.ZIP
                        && sourceKind != PlainGameInput.LINKED)
                || (sourceKind == PlainGameInput.PKG && modules.size() != 1)
                || (sourceKind != PlainGameInput.ELF && sourceKind != PlainGameInput.PKG && !modules.isEmpty())
                || (archivePrefix != null && (sourceKind != PlainGameInput.ZIP
                        || !BuildSourceInfo.validZipPrefix(archivePrefix)))
                || modules.size() > 15 || !modules.stream().allMatch(PreparedBuildRequest::content)
                || modules.contains(main) || new java.util.HashSet<>(modules).size() != modules.size())
            throw new IllegalArgumentException("Select distinct plain ELF documents and a title ID and revision.");
        modules = List.copyOf(modules);
    }

    private static boolean content(Uri uri) { return uri != null && "content".equals(uri.getScheme()); }

    static boolean preparedOnly(Context context) {
        try (var input = context.getAssets().open("prepared-only.txt")) {
            return input.read() == '1';
        } catch (IOException absent) {
            return false;
        }
    }

    static String launchCompatibility(Context context) {
        try (var input = context.getAssets().open("prepared-compatibility.txt")) {
            byte[] bytes = StreamReads.read(input, 67);
            String message = new String(bytes, java.nio.charset.StandardCharsets.US_ASCII);
            return message.matches("[0-9a-f]{64}\n") ? message.substring(0, 64) : null;
        } catch (IOException absent) {
            return null;
        }
    }

    static boolean available(Context context) {
        try (var input = context.getAssets().open(TOOLKIT)) {
            return input.read() != -1;
        } catch (IOException unavailable) {
            return false;
        }
    }

    static String destination(Context context, String title) {
        return PreparedCheckpoint.digest(String.valueOf(new VitaNativeStorage(context).gameLocation(title)));
    }

    private boolean currentProfileDestination(Context context) {
        return profile != null && profile.equals(UserProfiles.activeId(context))
                && destination(context, title).equals(destination) && (previous == null || !internal)
                && (upgrade == null || upgrade.token().equals(launchCompatibility(context)));
    }

    boolean current(Context context) {
        return currentProfileDestination(context)
                && (sourceKind != PlainGameInput.LINKED || new LibraryFiles(context).linkedScopeCurrent(main, title))
                && (!(classicPlainMigration() || stockPreparedRebuild()) || preparedOnly(context) && launchCompatibility(context) != null
                        && supportsReviewedTarget(new HostedBuild(context, title))
                        && (!reviewedStockSource() || startup == null || sourceReviewedForQueue()));
    }

    /** After a successful stock replacement, the previous edition is intentionally
     * no longer active. Recheck the exact published current edition and original
     * profile/destination instead of reusing the stale prepublication predicate. */
    boolean currentPublishedStock(Context context, PreparedPlay.Edition edition) {
        if (!stockPreparedRebuild() || edition == null || !currentProfileDestination(context)
                || !title.equals(edition.title()) || !version.equals(edition.version())
                || edition.compatibility() == null || !edition.compatibility().equals(launchCompatibility(context))) return false;
        var build = new HostedBuild(context, title);
        return build.exactStockMigrationProfile() && edition.equals(PreparedPlay.recordedEdition(build.root, title))
                && LegacyStockMigration.preparedCandidate(build, edition);
    }

    BuildQueueRecovery.Plan plan() {
        var fields = new ArrayList<>(List.of(profile, destination, title, version, Integer.toString(sourceKind),
                String.valueOf(previous), archivePrefix == null ? "-" : "+" + archivePrefix, main.toString()));
        if (legacyToken != null) fields.add("legacy:" + legacyToken);
        if (upgrade != null) fields.add("upgrade:" + upgrade.encode());
        if (startup != null) fields.add(startup.encode());
        for (Uri module : modules) fields.add(module.toString());
        return new BuildQueueRecovery.Plan(jobId, PreparedCheckpoint.digest(fields.toArray(new String[0])),
                workers, shaderMode, internal, previous != null, null, startup);
    }

    boolean matchesReview() {
        return recovery == null || recovery.plan() != null && recovery.title().equals(title)
                && recovery.plan().rebuild() == (previous != null)
                && java.util.Objects.equals(startup, recovery.plan().startup())
                && version.equals(recovery.revision()) && plan().source().equals(recovery.plan().source());
    }

    static final String STARTUP = "prepared_plain_startup", SOURCE = "prepared_source_digest";

    // The journal source deliberately excludes scheduling options. Transport also binds the
    // pending entry and all displayed settings, so losing a field cannot create a fresh job.
    String reviewDigest() {
        return PreparedCheckpoint.digest(plan().source(), recovery == null ? "-" : recovery.encode(),
                Integer.toString(workers), Integer.toString(shaderMode), Boolean.toString(internal));
    }

    static PlainStartupSelection.Selection startup(android.os.Bundle b) {
        return b != null && b.containsKey(STARTUP) ? PlainStartupSelection.Selection.decode(b.getString(STARTUP)) : null;
    }

    static PreparedBuildRequest from(Intent intent) {
        try { return readIntent(intent); }
        catch (RuntimeException malformed) { throw new IllegalArgumentException("Invalid prepared build request.", malformed); }
    }

    private static PreparedBuildRequest readIntent(Intent intent) {
        String review = intent.getStringExtra("prepared_review");
        ArrayList<Uri> extras = intent.getParcelableArrayListExtra("prepared_modules");
        var fields = intent.getExtras();
        if (extras == null || fields == null || !(fields.get("prepared_internal") instanceof Boolean)
                || !(fields.get("prepared_source_kind") instanceof Integer)
                || !(fields.get("prepared_workers") instanceof Integer)
                || !(fields.get("prepared_shaders") instanceof Integer)
                || fields.get("prepared_review") != null && review == null)
            throw new IllegalArgumentException("Incomplete prepared request.");
        var request = new PreparedBuildRequest(intent.getStringExtra("title_id"), intent.getStringExtra("game_version"),
                intent.getData(), extras,
                intent.getIntExtra("prepared_source_kind", PlainGameInput.ELF),
                intent.getStringExtra("prepared_archive_prefix"), reviewed(intent.getExtras()),
                intent.getIntExtra("prepared_workers", 1), intent.getIntExtra("prepared_shaders", 2),
                intent.getStringExtra("prepared_profile"), intent.getStringExtra("prepared_destination"),
                intent.getBooleanExtra("prepared_internal", false),
                review == null ? null : BuildQueueRecovery.Entry.parse(review), java.util.UUID.randomUUID().toString(),
                intent.getStringExtra("prepared_legacy_token"), startup(intent.getExtras()), upgrade(intent.getExtras()));
        if (request.profile == null || request.destination == null
                || !request.reviewDigest().equals(intent.getStringExtra(SOURCE)) || !request.matchesReview())
            throw new IllegalArgumentException("Prepared source review changed.");
        return request;
    }

    Intent toIntent(Context context, Class<? extends android.app.Service> target) {
        var intent = new Intent(context, target).setAction(ACTION).setData(main)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("title_id", title).putExtra("game_version", version)
                .putExtra("prepared_profile", profile).putExtra("prepared_destination", destination)
                .putExtra("prepared_internal", internal)
                .putExtra(SOURCE, reviewDigest())
                .putExtra("prepared_legacy_token", legacyToken)
                .putExtra("prepared_review", recovery == null ? null : recovery.encode())
                .putExtra("prepared_source_kind", sourceKind)
                .putExtra("prepared_workers", workers).putExtra("prepared_shaders", shaderMode)
                .putExtra("prepared_archive_prefix", archivePrefix)
                .putParcelableArrayListExtra("prepared_modules", new ArrayList<>(modules));
        if (startup != null) intent.putExtra(STARTUP, startup.encode());
        var documents = android.content.ClipData.newRawUri("Prepared ELF", main);
        for (Uri module : modules) documents.addItem(new android.content.ClipData.Item(module));
        intent.setClipData(documents);
        var review = new android.os.Bundle();
        remember(review, previous);
        rememberUpgrade(review, upgrade);
        intent.putExtras(review);
        return intent;
    }

    @FunctionalInterface
    interface Checkpoint { void check() throws IOException; }

    List<Path> stage(Context context, Path work, Path toolkit, Path zig, Path runtime, Path output,
                     Checkpoint checkpoint) throws IOException {
        var paths = new ArrayList<Path>();
        var documents = new ArrayList<>(List.of(main));
        documents.addAll(modules);
        long[] remaining = {INPUT_LIMIT};
        for (int i = 0; i < documents.size(); i++) {
            Path target = work.resolve("input-" + i + ".elf");
            MessageDigest hash = sha256();
            var resolver = context.getContentResolver();
            Uri document = documents.get(i);
            long expected;
            try (var descriptor = resolver.openAssetFileDescriptor(document, "r")) {
                if (descriptor == null) throw new IOException("Could not open the selected plain ELF.");
                expected = descriptor.getLength();
                if (expected < 0) expected = PlainGameInput.reportedSize(resolver, document);
                if (expected > remaining[0]) throw new IOException("The selected plain ELF inputs are too large.");
                try (var input = new DigestInputStream(descriptor.createInputStream(), hash)) {
                    byte[] header = StreamReads.read(input, 52);
                    requirePlainArmElf(header);
                    remaining[0] -= header.length;
                    if (remaining[0] < 0) throw new IOException("The selected plain ELF inputs are too large.");
                    copy(input, target, remaining, checkpoint, header);
                }
            }
            PlainGameInput.requireLength(expected, Files.size(target));
            if (expected < 0) {
                checkpoint.check();
                try (var staged = Files.newInputStream(target); var again = resolver.openInputStream(document)) {
                    if (again == null) throw new IOException("The selected ELF could not be reopened.");
                    PlainGameInput.requireRepeatable(staged, again, checkpoint);
                }
            }
            String digest = String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, hash.digest()));
            validateStagedElf(target);
            if (i == 0) {
                paths.addAll(List.of(target, java.nio.file.Paths.get(digest), toolkit, zig, runtime, output,
                        java.nio.file.Paths.get("--title"), java.nio.file.Paths.get(title), java.nio.file.Paths.get("--version"), java.nio.file.Paths.get(version)));
            } else {
                paths.add(java.nio.file.Paths.get("--module"));
                paths.add(java.nio.file.Paths.get("module" + i + "=" + digest + "=" + target));
            }
        }
        return List.copyOf(paths);
    }

    static void requirePlainArmElf(byte[] header) throws IOException {
        if (header.length != 52 || header[0] != 0x7f || header[1] != 'E' || header[2] != 'L'
                || header[3] != 'F' || header[4] != 1 || header[5] != 1 || header[6] != 1
                || header[18] != 40 || header[19] != 0)
            throw new IOException("Select an already-unprotected ARM ELF file.");
    }

    // Mirror the pinned generator's validate_elf on the private copy. Do not trust the
    // provider's size, allocate a segment image, or execute any part of the input.
    static void validateStagedElf(Path path) throws IOException {
        try (var file = Files.newByteChannel(path, StandardOpenOption.READ, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            long length = file.size();
            var header = readTable(file, 52);
            requirePlainArmElf(header.array());
            int kind = Short.toUnsignedInt(header.getShort(16));
            int entry = header.getInt(24);
            long offset = Integer.toUnsignedLong(header.getInt(28));
            int count = Short.toUnsignedInt(header.getShort(44));
            if ((kind != 0xfe00 && kind != 0xfe04) || header.getInt(20) != 1
                    || header.getShort(40) != 52 || header.getShort(42) != 32 || count < 1 || count > 32
                    || offset < 52 || offset + 32L * count > length)
                throw new IOException("Unsupported or incomplete Vita ELF program header.");
            file.position(offset);
            var table = readTable(file, count * 32);
            long total = 0;
            boolean module = false;
            for (int i = 0; i < count; i++) {
                int p = i * 32;
                if (table.getInt(p) != 1) continue;
                long start = Integer.toUnsignedLong(table.getInt(p + 4));
                long address = Integer.toUnsignedLong(table.getInt(p + 8));
                long bytes = Integer.toUnsignedLong(table.getInt(p + 16));
                long memory = Integer.toUnsignedLong(table.getInt(p + 20));
                total += memory;
                if (bytes > memory || start + bytes > length || address + memory > (1L << 32))
                    throw new IOException("A load segment is truncated or outside the ARM address space.");
                if (total > (128L << 20)) throw new IOException("ELF memory exceeds the 128 MiB compiler limit.");
                if (i == (entry >>> 30)) module = (entry & 0x3fffffffL) + 0x54 <= bytes;
            }
            if (!module) throw new IOException("Missing or incomplete ELF module information.");
        }
    }

    private static java.nio.ByteBuffer readTable(java.nio.channels.SeekableByteChannel file, int size) throws IOException {
        var result = java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        while (result.hasRemaining()) if (file.read(result) <= 0) throw new IOException("Truncated ELF header.");
        return result;
    }

    List<Path> stagedGameArgs(Path input, Path toolkit, Path zig, Path runtime, Path output,
                              Checkpoint checkpoint) throws IOException {
        String digest = executableDigest(input, checkpoint);
        return List.of(input, java.nio.file.Paths.get(digest), toolkit, zig, runtime, output,
                java.nio.file.Paths.get("--title"), java.nio.file.Paths.get(title),
                java.nio.file.Paths.get("--version"), java.nio.file.Paths.get(version));
    }

    List<Path> stagedLicensedGameArgs(Context context, PlainGameInput.Staged game, Path source,
                                      Path toolkit, Path zig, Path runtime, Path output,
                                      Checkpoint checkpoint) throws IOException {
        var paths = new ArrayList<>(stagedGameArgs(game.main(), toolkit, zig, runtime, output, checkpoint));
        Path firmwareDir = source.resolve("startup-firmware");
        Files.createDirectory(firmwareDir);
        new FirmwareStore(context).read().extractTo(firmwareDir);
        Path shipped = game.app0().resolve("sce_module");
        var names = startupModuleNames(shipped, firmwareDir);
        long total = Files.size(game.main());
        for (String name : names) {
            checkpoint.check();
            Path module = firmwareDir.resolve(startupFirmwareFilename(name));
            if (name.equals("libc") || name.equals("libfios2") || name.equals("libult")) {
                Path own = shipped.resolve(name + ".suprx.elf");
                if (Files.isRegularFile(own, java.nio.file.LinkOption.NOFOLLOW_LINKS)) module = own;
            }
            validateStagedElf(module);
            total += Files.size(module);
            if (total > INPUT_LIMIT) throw new IOException("The Vita startup modules exceed the prepared input limit.");
            String digest = executableDigest(module, checkpoint);
            paths.add(java.nio.file.Paths.get("--module"));
            paths.add(java.nio.file.Paths.get(name + "=" + digest + "=" + module));
        }
        return List.copyOf(paths);
    }

    // Keep established base/ULT slots stable. Optional firmware is already
    // digest-validated by FirmwareArchive; the generator checks its pins again.
    static List<String> startupModuleNames(Path shipped, Path firmware) {
        var names = new ArrayList<>(List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2"));
        if (Files.isRegularFile(shipped.resolve("libult.suprx.elf"), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            names.add("libult");
        for (String name : List.of("libscemp4", "libpvf", "libsceft2")) {
            if (Files.isRegularFile(firmware.resolve(startupFirmwareFilename(name)), java.nio.file.LinkOption.NOFOLLOW_LINKS))
                names.add(name);
        }
        return List.copyOf(names);
    }

    static String startupFirmwareFilename(String name) {
        return (name.equals("libsceft2") ? "libSceFt2" : name) + ".suprx.elf";
    }

    static String executableDigest(Path input, Checkpoint checkpoint) throws IOException {
        MessageDigest hash = sha256();
        try (InputStream in = Files.newInputStream(input, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = in.read(buffer)) != -1;) {
                checkpoint.check();
                hash.update(buffer, 0, n);
            }
        }
        return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, hash.digest()));
    }

    static void unpack(Context context, Path root, Checkpoint checkpoint) throws IOException {
        long[] remaining = {KIT_LIMIT};
        int count = 0;
        var seen = new java.util.HashSet<String>();
        try (var zip = new ZipInputStream(context.getAssets().open(TOOLKIT))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                checkpoint.check();
                if (++count > 16000) throw new IOException("Prepared toolkit has too many entries.");
                String name = entry.getName();
                if (entry.isDirectory()) {
                    if (!name.matches("(nativ(/recompiler|/decrypt)?|bindings(/capstone)?|kit|python|zig-lib)/")
                            && !allowed(name + "directory")) throw new IOException("Unreviewed prepared toolkit path.");
                    continue;
                }
                if (!allowed(name) || !seen.add(name.toLowerCase(java.util.Locale.ROOT)))
                    throw new IOException("Unreviewed prepared toolkit path.");
                Path target = root.resolve(name);
                Files.createDirectories(target.getParent());
                copy(zip, target, remaining, checkpoint, new byte[0]);
            }
        }
    }

    static boolean allowed(String name) {
        if (!name.matches("[A-Za-z0-9_.+/-]+") || name.startsWith("/")) return false;
        for (String part : name.split("/"))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return name.matches("generate_prepared_guest[.]py|guest_module[.](c|h|map)"
                + "|nativ/recompiler/(analyze[.]py|imports[.]py|recomp[.]py|mkimage[.]py|rt[.]h)|nativ/decrypt/nidmap[.]tsv|nativ/recompiler/seeds/libgxm_es4[.]txt"
                + "|(kit|python|zig-lib|bindings/capstone)/.+");
    }

    private static void copy(InputStream input, Path target, long[] remaining,
                             Checkpoint checkpoint, byte[] header) throws IOException {
        try (var out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
            out.write(header);
            byte[] buffer = new byte[64 * 1024];
            for (int count; (count = input.read(buffer)) != -1;) {
                checkpoint.check();
                if (count == 0) throw new IOException("File provider stopped responding.");
                remaining[0] -= count;
                if (remaining[0] < 0) throw new IOException("Prepared input exceeds its size limit.");
                out.write(buffer, 0, count);
            }
        }
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
