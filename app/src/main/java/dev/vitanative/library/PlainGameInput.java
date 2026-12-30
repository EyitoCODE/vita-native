package dev.vitanative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.HashMap;
import java.util.zip.ZipFile;

/** Copies an already-plain game's read-only app0 input into private build scratch. */
final class PlainGameInput {
    static final int ELF = 0, FOLDER = 1, ZIP = 2, PKG = 3, LINKED = 4;
    private static final int MAX_ENTRIES = 4096, MAX_DEPTH = 16;
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MIN_FREE_BYTES = 512L * 1024 * 1024;
    private static final long SPACE_CHECK_INTERVAL = 32L * 1024 * 1024;
    static final long STAGING_SPACE = MAX_BYTES + MIN_FREE_BYTES + SPACE_CHECK_INTERVAL;
    private static final long MAX_ELF = 128L * 1024 * 1024;

    private PlainGameInput() {}

    record Staged(Path main, Path app0, String entryKey) {
        String sourceDigest(byte[] app0Fingerprint) {
            return PreparedCheckpoint.digest(entryKey, java.util.Base64.getEncoder().encodeToString(app0Fingerprint));
        }
    }

    static final class UnsupportedModule extends IOException {
        UnsupportedModule(String relative) {
            super("Unsupported executable at " + relative.replaceAll("\\p{Cf}", "?")
                    + ". Choose a complete, already-unprotected source.");
        }
    }

    record Sizes(long input, long retained, long snapshot, long unknownLimit) {
        Sizes(long input, long retained, long snapshot) { this(input, retained, snapshot, MAX_BYTES); }
        Sizes(long input, long retained) { this(input, retained, 0); }

        static long shaderBudget(int mode) {
            return switch (mode) {
                case 1 -> 0;
                case 2 -> (32L + 16) << 20;
                case 3 -> (128L + 64) << 20;
                default -> throw new IllegalArgumentException("Unknown shader mode");
            };
        }

        long retainedPlan() { return retained < 0 ? unknownLimit : retained; }

        long internalPlan(int mode, boolean primaryCopy) {
            // A stream snapshot is released before compilation. Bound unknown selected
            // input by the extraction limit, never by the compressed document size.
            long staged = input < 0 ? unknownLimit : input;
            long extraction = BuildWorkspaceFiles.plusReserve(staged, MIN_FREE_BYTES + SPACE_CHECK_INTERVAL);
            long compile = BuildWorkspaceFiles.plusReserve(staged, BuildWorkspaceFiles.REQUIRED_SPACE_BYTES);
            compile = BuildWorkspaceFiles.plusReserve(compile, shaderBudget(mode));
            if (primaryCopy) compile = BuildWorkspaceFiles.plusReserve(compile, retainedPlan());
            long snapshotPlan = snapshot < 0 && unknownLimit == LicensedPkgInput.MAX_PACKAGE_BYTES ? unknownLimit : Math.max(0, snapshot);
            return Math.max(compile, BuildWorkspaceFiles.plusReserve(extraction, snapshotPlan));
        }
        long peak(long snapshot) {
            if (input < 0 || snapshot < 0) return -1;
            long extract = BuildWorkspaceFiles.plusReserve(snapshot, MIN_FREE_BYTES + SPACE_CHECK_INTERVAL);
            return BuildWorkspaceFiles.plusReserve(input, Math.max(BuildWorkspaceFiles.REQUIRED_SPACE_BYTES, extract));
        }
    }

    static Sizes pkgSizes(long length) throws IOException {
        if (length > LicensedPkgInput.MAX_PACKAGE_BYTES)
            throw new IOException("The PKG exceeds the 8 GiB package limit.");
        // A package copy and its extracted tree can coexist. Estimate the tree
        // from the archive length; the installer enforces its own hard limit.
        return new Sizes(length, length, length, LicensedPkgInput.MAX_PACKAGE_BYTES);
    }

    // Preview reads metadata only. Never materialize a second archive just to estimate space.
    static Sizes estimate(Context context, PreparedBuildRequest request,
                          PreparedBuildRequest.Checkpoint check) throws IOException {
        var resolver = context.getContentResolver();
        if (request.sourceKind() == PKG) {
            long size = reportedSize(resolver, request.main());
            if (size < 0) try (var fd = resolver.openFileDescriptor(request.main(), "r")) {
                if (fd != null) size = fd.getStatSize();
            }
            return pkgSizes(size);
        }
        if (request.sourceKind() == LINKED)
            return LinkedVitaTree.open(context, request.main(), request.title(), check)
                    .review(request.title(), request.version(), check).sizes();
        if (request.sourceKind() == FOLDER) {
            var budget = new Budget();
            budget.preview = true;
            Uri tree = request.main();
            String root = DocumentsContract.getDocumentId(LibraryFiles.treeDocument(tree));
            var seen = new HashSet<String>();
            seen.add(root);
            folder(resolver, tree, root, context.getFilesDir().toPath(), "", seen, budget, check);
            return budget.sizes();
        }
        if (request.sourceKind() == ZIP) {
            android.os.ParcelFileDescriptor opened;
            try { opened = resolver.openFileDescriptor(request.main(), "r"); }
            catch (IOException | SecurityException unavailable) {
                return new Sizes(-1, -1, reportedSize(resolver, request.main()));
            }
            if (opened == null) return new Sizes(-1, -1, reportedSize(resolver, request.main()));
            try (var fd = opened) {
                long length = fd.getStatSize();
                if (length < 0) return new Sizes(-1, -1, reportedSize(resolver, request.main()));
                ZipFile direct;
                try {
                    direct = new ZipFile("/proc/self/fd/" + fd.getFd());
                } catch (IOException | SecurityException streamOnly) {
                    return new Sizes(-1, -1, length);
                }
                try (var zip = direct) {
                    var game = BuildSourceInfo.selectZipGame(zip, request.title(), request.version(), request.archivePrefix());
                    return zipSizes(zip, game.prefix(), check);
                }
            }
        }
        long total = 0;
        var documents = new ArrayList<>(request.modules());
        documents.add(request.main());
        for (var document : documents) {
            check.check();
            try (var fd = resolver.openFileDescriptor(document, "r")) {
                long size = fd == null ? -1 : fd.getStatSize();
                if (size < 0 || size > MAX_ELF - total) return new Sizes(-1, 0);
                total += size;
            }
        }
        return new Sizes(total, 0);
    }

    static long reportedSize(ContentResolver resolver, Uri source) {
        try (var cursor = resolver.query(source, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return Math.max(-1, cursor.getLong(0));
        } catch (RuntimeException unknownSize) { /* Validate against a second read instead. */ }
        return -1;
    }

    /** Exercise exactly the pre-compiler path in a disposable private tree. No publication or repair. */
    static String verifySource(Context context, LibraryFiles.Entry entry, String profile) throws IOException {
        var game = entry.game();
        var archive = entry.archive();
        if (archive == null && (entry.source() == null || !DocumentsContract.isTreeUri(entry.source())))
            throw new IOException("Choose a supported game folder or ZIP.");
        Path work = Files.createTempDirectory(context.getCacheDir().toPath(), "verify-input-");
        try {
            PreparedBuildRequest.Checkpoint check = () -> {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Verification interrupted.");
            };
            var staged = stage(context, archive == null ? entry.source() : archive.uri(), archive == null ? FOLDER : ZIP,
                    work, game.titleId(), game.version(), archive == null ? null : archive.selected().prefix(),
                    ignored -> {}, check);
            String title = game.titleId();
            Path files = context.getFilesDir().toPath(), root = files.resolve("games").resolve(title);
            String structural = "The source passed staging, edition and executable checks.";
            if (!PreparedPlay.ownsSlot(root)) return structural + " No prepared build was available for comparison.";
            if (!GameRemoval.localPath(files, root.resolve("save.lock"))) throw new IOException("Reconnect local storage.");
            try (var session = new HostedSaves(context.getFilesDir(), title, profile).openPatchBuildSession()) {
                var edition = PreparedPlay.recordedEdition(root, title);
                if (edition == null || !game.version().equals(edition.version()) || !profile.equals(UserProfiles.activeId(context))
                        || AndroidBuildService.building(title) || AndroidBuildService.queued(title))
                    throw new IOException("Build, profile or edition changed. Verify again.");
                var slot = PreparedPlay.slot(root, false);
                boolean data = PreparedDataMatch.verifyData(slot, staged.app0(), check);
                boolean code = PreparedDataMatch.verifyInput(slot, PreparedBuildRequest.executableDigest(staged.main(), check));
                return structural + (data ? " Game data matches this slot." : " No game data checksum was recorded.")
                        + (code ? " The original executable matches." : " No original executable checksum was recorded.");
            }
        } finally { BuildWorkspaceFiles.remove(work); }
    }

    static Staged stage(Context context, Uri source, int kind, Path work,
                        String title, String version, String archivePrefix,
                        java.util.function.IntConsumer extraction,
                        PreparedBuildRequest.Checkpoint check) throws IOException {
        return stage(context, source, kind, work, title, version, archivePrefix, extraction, check, new Budget());
    }

    static PlainStartupSelection.Inventory inspect(Context context, PreparedBuildRequest request, Path work,
                                                   FirmwareArchive firmware, PreparedBuildRequest.Checkpoint check)
            throws IOException {
        Budget review = new Budget();
        review.streamed = new HashMap<>();
        var staged = stage(context, request.main(), request.sourceKind(), work, request.title(),
                request.version(), request.archivePrefix(), ignored -> {}, check, review);
        byte[] fingerprint;
        try { fingerprint = PreparedDataMatch.fingerprint(staged.app0(), review.streamed, check); }
        catch (java.io.InterruptedIOException cancelled) { throw cancelled; }
        catch (IOException invalid) {
            if (request.sourceKind() != ZIP) throw invalid;
            throw new LibraryFiles.ZipReviewFailure("Could not verify the selected ZIP's staged game-data checksums.", invalid);
        }
        try { return PlainStartupSelection.review(staged, fingerprint, firmware, work.resolve("firmware"), check); }
        catch (UnsupportedModule | BuildWorkspaceFiles.Full | java.io.InterruptedIOException terminal) { throw terminal; }
        catch (IOException invalid) {
            if (request.sourceKind() != ZIP) throw invalid;
            throw new LibraryFiles.ZipReviewFailure("Could not verify the ZIP's plain startup executables and firmware module inventory.", invalid);
        }
    }

    private static Staged stage(Context context, Uri source, int kind, Path work,
                                String title, String version, String archivePrefix,
                                java.util.function.IntConsumer extraction,
                                PreparedBuildRequest.Checkpoint check, Budget budget) throws IOException {
        if (kind == LINKED) {
            var linked = LinkedVitaTree.open(context, source, title, check);
            return LinkedInstalledGame.stage(linked.reader(), linked.appId(), title, version, work, check, budget);
        }
        ContentResolver resolver = context.getContentResolver();
        Path copied = Files.createDirectory(work.resolve("game-input"));
        String prefix = "";
        if (kind == FOLDER) {
            if (!DocumentsContract.isTreeUri(source)) throw new IOException("Choose one game folder.");
            // A scanned subfolder is a document within a tree grant. Never walk its siblings.
            String root = DocumentsContract.getDocumentId(LibraryFiles.treeDocument(source));
            var seen = new HashSet<String>();
            seen.add(root);
            folder(resolver, source, root, copied, "", seen, budget, check);
        } else if (kind == ZIP) {
            // Resolve the approved root and copy only its descendants from the
            // same ZIP handle. Unselected games are never decompressed.
            var library = new LibraryFiles(context);
            prefix = retryDirectZip(copied,
                    () -> library.readBuildZip(source, zip -> stageSelectedZip(zip, title, version, archivePrefix,
                            copied, check, extraction, budget), check),
                    () -> {
                        // Only a direct entry transport failure can reach this branch.
                        // Reset all review accounting, including streamed placeholder digests.
                        Budget fresh = new Budget();
                        if (budget.streamed != null) fresh.streamed = new HashMap<>();
                        String selected = library.readPreparedBuildZip(source, zip -> stageSelectedZip(zip, title, version,
                                archivePrefix, copied, check, extraction, fresh), check);
                        if (budget.streamed != null) {
                            budget.streamed.clear();
                            budget.streamed.putAll(fresh.streamed);
                        }
                        return selected;
                    });
        } else throw new IOException("Unsupported game source.");

        try { return validateCopied(copied, work, title, version, prefix); }
        catch (IOException invalid) {
            if (kind != ZIP || invalid instanceof java.io.InterruptedIOException) throw invalid;
            throw new LibraryFiles.ZipReviewFailure("The ZIP's extracted executable or edition could not be verified.", invalid);
        }
    }

    @FunctionalInterface interface ZipAttempt<T> { T run() throws IOException; }

    /** Retry exactly once, only on typed direct-provider transport failure.
     * The caller owns the newly created disposable input directory; never a title or external source. */
    static <T> T retryDirectZip(Path copied, ZipAttempt<T> direct, ZipAttempt<T> snapshot) throws IOException {
        try { return direct.run(); }
        catch (LibraryFiles.DirectZipReadFailure transport) {
            if (!"game-input".equals(copied.getFileName().toString())
                    || !Files.isDirectory(copied, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isDirectory(copied.getParent(), LinkOption.NOFOLLOW_LINKS))
                throw new LibraryFiles.ZipReviewFailure("The temporary ZIP review location changed.", transport);
            BuildWorkspaceFiles.remove(copied);
            Files.createDirectory(copied);
            return snapshot.run();
        }
    }

    private static String stageSelectedZip(ZipFile zip, String title, String version, String archivePrefix,
                                          Path copied, PreparedBuildRequest.Checkpoint check,
                                          java.util.function.IntConsumer extraction, Budget budget) throws IOException {
        BuildSourceInfo.ZipGame selected;
        try { selected = BuildSourceInfo.selectZipGame(zip, title, version, archivePrefix); }
        catch (java.io.InterruptedIOException cancelled) { throw cancelled; }
        catch (IOException | IllegalArgumentException invalid) {
            throw new LibraryFiles.ZipReviewFailure("The ZIP inventory or selected title and revision could not be verified.", invalid);
        }
        try { stageZipRoot(zip, selected.prefix(), copied, check, extraction, budget); }
        catch (BuildWorkspaceFiles.Full | UnsupportedModule | LibraryFiles.ZipEntryTransportFailure |
               java.io.InterruptedIOException terminal) { throw terminal; }
        catch (IOException | IllegalArgumentException invalid) {
            throw new LibraryFiles.ZipReviewFailure("The ZIP entry paths, sizes or integrity checks failed.", invalid);
        }
        return selected.prefix();
    }

    static Staged validateCopied(Path copied, Path work, String title, String version) throws IOException {
        return validateCopied(copied, work, title, version, "");
    }

    static Staged validateCopied(Path copied, Path work, String title, String version, String prefix) throws IOException {
        Path app0 = copied;
        if (!hasEntry(app0)) {
            // Support one named wrapper folder, never select between several games.
            try (var entries = Files.list(copied)) {
                var single = entries.limit(2).collect(java.util.stream.Collectors.toList());
                if (single.size() != 1 || !Files.isDirectory(single.get(0), LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Choose one complete game folder or ZIP.");
                app0 = single.get(0);
            }
        }
        Path bin = app0.resolve("eboot.bin");
        Path elf = app0.resolve("eboot.bin.elf");
        if (Files.exists(bin) == Files.exists(elf))
            throw new IOException("Use one already-plain entry: eboot.bin or eboot.bin.elf.");
        Path main = Files.exists(elf) ? elf : bin;
        if (!Files.isRegularFile(main, LinkOption.NOFOLLOW_LINKS) || Files.size(main) > MAX_ELF)
            throw new IOException("Invalid game executable.");
        PreparedBuildRequest.validateStagedElf(main);

        Path sfo = app0.resolve("sce_sys").resolve("param.sfo");
        byte[] metadata;
        if (!Files.isRegularFile(sfo, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("The game folder is missing sce_sys/param.sfo.");
        try (InputStream in = Files.newInputStream(sfo)) {
            metadata = StreamReads.read(in, 64 * 1024 + 1);
        }
        if (metadata.length > 64 * 1024 || !title.equals(LibraryFiles.readSfoTitleId(metadata)))
            throw new IOException("The selected game does not match this title ID.");
        String category = LibraryFiles.readSfoString(metadata, "CATEGORY");
        if ("gp".equals(category) || "ac".equals(category))
            throw new IOException("Select the base game instead of an update or add-on.");
        String actualVersion = LibraryFiles.readSfoString(metadata, "APP_VER");
        if (!version.equals(actualVersion))
            throw new IOException("The selected game does not match this revision.");
        // The runtime reads data from fs/app0; compiled code is published separately.
        Path isolated = Files.move(main, work.resolve("game-entry.elf"));
        return new Staged(isolated, app0, PreparedCheckpoint.digest(prefix, copied.relativize(main).toString()));
    }

    // Package-visible for synthetic staging coverage; callers supply an app-private empty root.
    static void stageZipRoot(ZipFile zip, String prefix, Path copied,
                             PreparedBuildRequest.Checkpoint check) throws IOException {
        stageZipRoot(zip, prefix, copied, check, ignored -> {});
    }

    static void stageZipRoot(ZipFile zip, String prefix, Path copied, PreparedBuildRequest.Checkpoint check,
                             java.util.function.IntConsumer progress) throws IOException {
        stageZipRoot(zip, prefix, copied, check, progress, new Budget());
    }

    private static void stageZipRoot(ZipFile zip, String prefix, Path copied, PreparedBuildRequest.Checkpoint check,
                                     java.util.function.IntConsumer progress, Budget budget) throws IOException {
        budget.total = zipSizes(zip, prefix, check).input();
        if (budget.streamed == null && copied.toFile().getUsableSpace() < budget.total + MIN_FREE_BYTES)
            throw new BuildWorkspaceFiles.Full("Not enough private space for extraction.", budget.total + MIN_FREE_BYTES + SPACE_CHECK_INTERVAL);
        budget.progress = progress;
        progress.accept(0);
        var entries = zip.entries();
        int count = 0;
        while (entries.hasMoreElements()) {
            check.check();
            var entry = entries.nextElement();
            String name = entry.getName();
            if (!name.startsWith(prefix) || name.equals(prefix)) continue;
            if (++count > MAX_ENTRIES) throw new IOException("Too many selected game ZIP entries.");
            String relative = name.substring(prefix.length());
            if (entry.isDirectory()) relative = relative.substring(0, relative.length() - 1);
            Path dest = target(copied, relative, budget);
            if (entry.isDirectory()) {
                if (entry.getSize() > 0) throw new IOException("A ZIP directory contains file data.");
                Files.createDirectories(dest);
            } else {
                if (entry.getSize() < 0 || entry.getSize() > budget.bytes || entry.getCrc() < 0)
                    throw new IOException("Game input exceeds the 2 GiB staging limit or lacks ZIP integrity metadata.");
                Files.createDirectories(dest.getParent());
                long before = budget.written;
                var checksum = new java.util.zip.CRC32();
                try (var input = new java.util.zip.CheckedInputStream(LibraryFiles.zipEntryInput(zip, entry), checksum)) {
                    copy(input, dest, relative, budget, check);
                }
                if (budget.written - before != entry.getSize() || checksum.getValue() != entry.getCrc())
                    throw new IOException("A selected game file failed ZIP integrity verification.");
            }
        }
        progress.accept(1000);
    }

    static void checkZipEntry(ZipFile zip, BuildSourceInfo.ZipGame row) throws IOException {
        if (!PreparedPlay.validVersion(row.game().version())) throw new IOException("Missing game revision.");
        var boot = zip.getEntry(row.prefix() + "eboot.bin");
        var elf = zip.getEntry(row.prefix() + "eboot.bin.elf");
        if ((boot == null) == (elf == null)) throw new IOException("Select one plain game executable.");
        var entry = boot == null ? elf : boot;
        if (entry.isDirectory() || entry.getSize() < 52 || entry.getSize() > MAX_ELF)
            throw new IOException("Invalid game executable length.");
        try (var input = zip.getInputStream(entry)) {
            PreparedBuildRequest.requirePlainArmElf(StreamReads.read(input, 52));
        }
    }

    static Sizes zipSizes(ZipFile zip, String prefix, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (!BuildSourceInfo.validZipPrefix(prefix)) throw new IOException("Invalid selected ZIP root.");
        var budget = new Budget();
        var sizes = zip.entries();
        int selected = 0;
        while (sizes.hasMoreElements()) {
            check.check();
            var entry = sizes.nextElement();
            String name = entry.getName();
            if (!name.startsWith(prefix) || name.equals(prefix)) continue;
            if (++selected > MAX_ENTRIES || entry.getSize() < 0)
                throw new IOException("Game input exceeds staging limits or lacks ZIP sizes.");
            budget.count(name.substring(prefix.length()), entry.getSize());
        }
        if (budget.total == 0) throw new IOException("Empty game input.");
        return budget.sizes();
    }

    private static boolean hasEntry(Path path) {
        return Files.exists(path.resolve("eboot.bin")) || Files.exists(path.resolve("eboot.bin.elf"));
    }

    static final class Budget {
        long bytes = MAX_BYTES;
        long written, total, executable;
        boolean preview, unknown, linked;
        HashMap<Path,String> streamed; // Non-null only for disposable module review.
        long moduleBytes;
        int executables;

        void count(String name, long size) throws IOException {
            if (size < 0) { unknown = true; return; }
            if (size > MAX_BYTES - total) throw new IOException("Game input exceeds the 2 GiB staging limit.");
            total += size;
            if (name.matches("([^/]+/)?eboot[.]bin([.]elf)?")) {
                executable = size;
                executables++;
            }
        }

        Sizes sizes() {
            return unknown ? new Sizes(-1, -1) : new Sizes(total, executables == 1 ? total - executable : -1);
        }
        int lastPercent;
        java.util.function.IntConsumer progress;
        long nextSpaceCheck;
        final HashSet<String> paths = new HashSet<>();
        final HashMap<String, String> spelling = new HashMap<>();
    }

    static Path target(Path base, String name, Budget budget) throws IOException {
        String[] parts = name.split("/", -1);
        if (parts.length > MAX_DEPTH || name.length() > 768) throw new IOException("Game path is too long.");
        StringBuilder prefix = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\\') >= 0
                    || part.indexOf(':') >= 0 || part.codePoints().anyMatch(Character::isISOControl))
                throw new IOException("Invalid game data path.");
            if (part.endsWith(".") || part.endsWith(" ")) throw new IOException("Ambiguous game name.");
            if (prefix.length() > 0) prefix.append('/');
            prefix.append(part);
            String original = prefix.toString();
            String previous = budget.spelling.putIfAbsent(original.toLowerCase(Locale.ROOT), original);
            if (previous != null && !previous.equals(original))
                throw new IOException("Game input contains names that differ only by case.");
            String lower = part.toLowerCase(Locale.ROOT);
            if (lower.equals("license") || lower.equals("sealedkey") || lower.equals("work.bin")
                    || lower.endsWith(".rif") || lower.endsWith(".pup") || lower.endsWith(".pkg")
                    || lower.equals("savedata") || lower.equals("sce_pfs"))
                throw new IOException("A game source must not include licenses, firmware, protected data, or saves.");
            if (lower.endsWith(".self") || lower.endsWith(".suprx") || lower.endsWith(".skprx"))
                throw new UnsupportedModule(original);
        }
        if (budget.paths.size() >= MAX_ENTRIES || !budget.paths.add(name.toLowerCase(Locale.ROOT)))
            throw new IOException("Too many entries or duplicate game paths.");
        Path dest = base.resolve(name).normalize();
        if (!dest.startsWith(base) || dest.equals(base)) throw new IOException("Invalid game data path.");
        return dest;
    }

    private static void folder(ContentResolver resolver, Uri tree, String id, Path base, String prefix,
                               HashSet<String> visited, Budget budget,
                               PreparedBuildRequest.Checkpoint check) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String[] fields = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE};
        record Child(String id, String name, String mime, long size) {}
        var rows = new ArrayList<Child>();
        try (var cursor = resolver.query(children, fields, null, null, null)) {
            if (cursor == null) throw new IOException("Could not list the selected game folder.");
            var extras = cursor.getExtras();
            if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                    || extras.getString(DocumentsContract.EXTRA_ERROR) != null))
                throw new IOException("Folder listing incomplete. Wait for storage to finish loading and retry.");
            while (cursor.moveToNext()) {
                check.check();
                if (rows.size() >= MAX_ENTRIES) throw new IOException("Too many game folder entries.");
                rows.add(new Child(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                        cursor.isNull(3) ? -1 : cursor.getLong(3)));
            }
        }
        for (Child child : rows) {
            check.check();
            if (child.id() == null || child.name() == null || child.name().indexOf('/') >= 0
                    || !visited.add(child.id())) throw new IOException("Invalid game folder entry.");
            String relative = prefix + child.name();
            Path dest = target(base, relative, budget);
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(child.mime())) {
                if (!budget.preview) Files.createDirectory(dest);
                folder(resolver, tree, child.id(), base, relative + "/", visited, budget, check);
            } else {
                if (budget.preview) {
                    budget.count(relative, child.size());
                    continue;
                }
                Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, child.id());
                long before = budget.written;
                try (InputStream input = open(resolver, document)) { copy(input, dest, relative, budget, check); }
                requireLength(child.size(), budget.written - before);
                if (child.size() == -1) {
                    if (budget.streamed != null && budget.streamed.containsKey(dest)) {
                        try (InputStream again = open(resolver, document)) {
                            verifyStream(again, budget.written - before, budget.streamed.get(dest), check);
                        }
                        continue;
                    }
                    try (InputStream again = open(resolver, document);
                         InputStream staged = Files.newInputStream(dest, LinkOption.NOFOLLOW_LINKS)) {
                        requireRepeatable(staged, again, check);
                    }
                }
            }
        }
    }

    // Unknown provider lengths require an independent read, bounded by the staged copy.
    static void requireRepeatable(InputStream staged, InputStream source,
                                  PreparedBuildRequest.Checkpoint check) throws IOException {
        byte[] left = new byte[65536], right = new byte[65536];
        for (;;) {
            check.check();
            int n = StreamReads.read(staged, left, 0, left.length);
            if (StreamReads.read(source, right, 0, n) != n || n < left.length && source.read() != -1)
                throw new IOException("An unknown-size game file changed length between reads.");
            for (int i = 0; i < n; i++) if (left[i] != right[i])
                throw new IOException("An unknown-size game file changed between reads.");
            if (n < left.length) return;
        }
    }

    static void requireLength(long expected, long actual) throws IOException {
        if (expected < -1 || expected >= 0 && actual != expected)
            throw new IOException("A game file changed size or could not be read completely.");
    }

    private static InputStream open(ContentResolver resolver, Uri file) throws IOException {
        InputStream input = resolver.openInputStream(file);
        if (input == null) throw new IOException("Could not read the selected game input.");
        return input;
    }

    private static java.security.MessageDigest sha256() {
        try { return java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static void verifyStream(InputStream input, long remaining, String expected,
                                     PreparedBuildRequest.Checkpoint check) throws IOException {
        var hash = sha256();
        byte[] buffer = new byte[65536];
        for (int n; (n = input.read(buffer)) != -1;) {
            check.check();
            if (n == 0 || (remaining -= n) < 0) throw new IOException("Game file changed during review.");
            hash.update(buffer, 0, n);
        }
        if (remaining != 0 || !expected.equals(java.util.Base64.getEncoder().encodeToString(hash.digest())))
            throw new IOException("Game file changed during review.");
    }

    static void copy(InputStream input, Path dest, String relative, Budget budget,
                             PreparedBuildRequest.Checkpoint check) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        // Keep the original tree (including empty files) for duplicate and wrapper checks.
        // Stream every byte for the same size/CRC/content checks as the real worker.
        boolean inspect = budget.streamed != null;
        boolean bounded = inspect || budget.linked;
        boolean module = bounded && relative.matches("([^/]+/)?sce_module/[^/]+");
        boolean executable = module || bounded && relative.matches("([^/]+/)?eboot[.]bin([.]elf)?");
        if (executable && !module && ++budget.executables > 1)
            throw new IOException("Choose a game with one entry executable.");
        boolean metadata = bounded && relative.matches("([^/]+/)?sce_sys/param[.]sfo");
        var hash = inspect && !executable && !metadata ? sha256() : null;
        long start = budget.written;
        try (var out = Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW)) {
            for (int n; (n = input.read(buffer)) != -1;) {
                check.check();
                if (n == 0) throw new IOException("Game input stopped responding.");
                budget.bytes -= n;
                if (budget.bytes < 0) throw new IOException("Game input exceeds the 2 GiB staging limit.");
                if (budget.written >= budget.nextSpaceCheck) {
                    if (dest.getParent().toFile().getUsableSpace() < MIN_FREE_BYTES + SPACE_CHECK_INTERVAL)
                        throw new BuildWorkspaceFiles.Full("Not enough private space to stage game files safely.", STAGING_SPACE);
                    budget.nextSpaceCheck = budget.written + SPACE_CHECK_INTERVAL;
                }
                if (hash != null) hash.update(buffer, 0, n);
                else {
                    if (module && (budget.moduleBytes += n) > MAX_ELF)
                        throw new IOException("Game startup modules exceed 128 MiB.");
                    if ((executable || metadata) && budget.written - start + n > (metadata ? 65536 : MAX_ELF))
                        throw new IOException("Metadata or executable exceeds the review limit.");
                    out.write(buffer, 0, n);
                }
                budget.written += n;
                if (budget.progress != null) {
                    int percent = (int)Math.min(99, budget.written * 100 / budget.total);
                    if (percent > budget.lastPercent) {
                        budget.lastPercent = percent;
                        budget.progress.accept(percent * 10);
                    }
                }
            }
        }
        if (hash != null) budget.streamed.put(dest, java.util.Base64.getEncoder().encodeToString(hash.digest()));
    }
}
