package dev.vitanative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A user-selected document tree holds archives and, with direct access, installed game assets. */
public final class VitaNativeStorage {
    private static final String CONFIG = "managed-storage-uri";
    private static final String ERROR = "managed-storage-error";
    private static final String DIRECTORY_MIME = Document.MIME_TYPE_DIR;
    private static final int STORAGE_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final Object WRITES = new Object();
    private static final java.util.concurrent.Executor SAVE_SYNC = Executors.newSingleThreadExecutor();
    private final Context context;
    private final ContentResolver resolver;
    private final Path internal;

    VitaNativeStorage(Context context) {
        this.context = context.getApplicationContext();
        resolver = context.getContentResolver();
        internal = context.getFilesDir().toPath();
    }

    Uri location() {
        try {
            String stored = new String(Files.readAllBytes(internal.resolve(CONFIG)), StandardCharsets.UTF_8);
            return Uri.parse(stored);
        } catch (IOException unavailable) {
            return null;
        }
    }

    boolean hasSyncError() { return Files.isRegularFile(internal.resolve(ERROR)); }

    void configure(Uri tree, boolean reuse) throws Exception {
        if (!LibraryFiles.isTreeSelection(tree)) throw new IOException("Choose a folder for Vita Native.");
        Uri parent = LibraryFiles.treeDocument(tree);
        var source = new LibraryFiles(context).vita3kSource();
        Uri linkedRoot = source == null ? null : LibraryFiles.treeDocument(source.root());
        if (linkedRoot != null && LibraryFiles.contains(resolver, linkedRoot, parent)) {
            throw new IOException("Choose a separate folder outside your linked Vita3K storage.");
        }
        Uri existing = location();
        boolean same = existing != null && existing.getAuthority().equals(parent.getAuthority())
                && DocumentsContract.getDocumentId(existing).equals(DocumentsContract.getDocumentId(parent));
        if (existing != null && !(reuse && same) && (LibraryFiles.contains(resolver, existing, parent)
                || reuse && LibraryFiles.contains(resolver, parent, existing))) {
            throw new IOException("Choose a different parent outside the current Vita Native folder.");
        }
        if (reuse && !same) {
            try (var row = resolver.query(parent, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (row == null || !row.moveToFirst() || row.isNull(0)
                        || !row.getString(0).matches("(?i)Vita Native( ?\\([0-9]+\\))?"))
                    throw new IOException("Select the existing Vita Native folder itself or create a new subfolder.");
            }
        }
        // The picker grants temporary access while we validate and copy. Persist it only for a usable destination.
        Uri folder = reuse ? parent : create(parent, DIRECTORY_MIME, "Vita Native");
        if (linkedRoot != null && LibraryFiles.overlaps(resolver, linkedRoot, folder)) {
            throw new IOException("Choose a separate folder outside your linked Vita3K storage.");
        }
        boolean configured = false;
        Path staged = null;
        try {
            syncAll(folder);
            if (!GameDataStorage.supportsDirectFiles(folder)) relocateGames(null);
            staged = Files.createTempFile(internal, ".managed-location-", ".tmp");
            Files.write(staged, folder.toString().getBytes(StandardCharsets.UTF_8));
            resolver.takePersistableUriPermission(tree, STORAGE_ACCESS);
            Files.move(staged, internal.resolve(CONFIG), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            configured = true;
            Path direct = GameDataStorage.directRoot(context, folder);
            if (direct != null) relocateGames(direct);
            Files.deleteIfExists(internal.resolve(ERROR));
        } finally {
            if (!configured && !reuse) discard(folder);
            if (staged != null) Files.deleteIfExists(staged);
        }
    }

    void useInternal() throws IOException {
        relocateGames(null, true);
        Files.deleteIfExists(internal.resolve(CONFIG));
        Files.deleteIfExists(internal.resolve(ERROR));
    }

    void sync() throws Exception {
        Uri folder = location();
        if (folder == null) throw new IOException("Choose a Vita Native folder first.");
        Path direct = GameDataStorage.directRoot(context, folder);
        if (direct != null) relocateGames(direct);
        syncAll(folder);
        Files.deleteIfExists(internal.resolve(ERROR));
    }

    void moveGameData() throws IOException {
        Path direct = GameDataStorage.directRoot(context, location());
        if (direct == null) throw new IOException("Choose a device folder and allow All files access first.");
        relocateGames(direct);
    }

    private static final String MIGRATION = "storage-migration.pending";

    boolean interrupted() { return Files.isRegularFile(internal.resolve(MIGRATION)); }

    String recover() throws IOException {
        if (AndroidBuildService.pendingCount() != 0) throw new IOException("Finish queued builds first.");
        Path games = internal.resolve("games");
        int checked = 0;
        if (Files.isDirectory(games)) try (var paths = Files.newDirectoryStream(games)) {
            for (Path dir : paths) {
                String id = dir.getFileName().toString();
                if (!HostedBuild.validTitle(id) || Files.isSymbolicLink(dir)
                        || !Files.isDirectory(dir.resolve("fs"))) continue;
                HostedBuild build = new HostedBuild(context,id);
                try (var session = new HostedSaves(context.getFilesDir(),id).openSession()) {
                    GameDataStorage.recoverMountsLocked(build);
                    GameDataStorage.requireAvailable(build);
                    checked++;
                }
            }
        }
        return "Checked " + checked + " game folders and restored missing mounts where a backup existed."
                + (interrupted() ? " Retry the interrupted move to finish migration." : "");
    }

    String resumeMove() throws IOException {
        if (AndroidBuildService.pendingCount() != 0) throw new IOException("Finish queued builds first.");
        String saved = new String(Files.readAllBytes(internal.resolve(MIGRATION)), StandardCharsets.UTF_8);
        if ("use-internal".equals(saved)) {
            useInternal();
            return "Game data migration finished. Using internal storage.";
        } else if ("internal".equals(saved)) {
            relocateGames(null);
        } else {
            Path direct = GameDataStorage.directRoot(context,location());
            if (direct == null || !direct.toString().equals(saved))
                throw new IOException("Reconnect the original destination and reselect it before resuming.");
            relocateGames(direct);
        }
        return "Game data migration finished. Your selected backup location is unchanged.";
    }

    private void relocateGames(Path direct) throws IOException {
        relocateGames(direct,false);
    }

    private void relocateGames(Path direct, boolean switching) throws IOException {
        Path games = internal.resolve("games");
        if (!Files.isDirectory(games)) return;
        Path journal = internal.resolve(MIGRATION);
        Path temp = Files.createTempFile(internal,".migration-",".tmp");
        try {
            Files.write(temp,(switching ? "use-internal" : direct == null ? "internal" : direct.toString()).getBytes(StandardCharsets.UTF_8));
            Files.move(temp,journal,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
        try (var directories = Files.newDirectoryStream(games)) {
            for (Path directory : directories) {
                String title = directory.getFileName().toString();
                if (!HostedBuild.validTitle(title) || Files.isSymbolicLink(directory) || !Files.isDirectory(directory.resolve("fs"))) continue;
                HostedBuild build = new HostedBuild(context, title);
                try (var session = new HostedSaves(context.getFilesDir(), title).openSession()) {
                    GameDataStorage.relocateLocked(build, direct);
                }
            }
        }
        if (switching) Files.deleteIfExists(internal.resolve(CONFIG));
        Files.deleteIfExists(journal);
    }

    private void syncAll(Uri folder) throws Exception {
        Path firmware = internal.resolve("firmware-3.74.zip");
        if (Files.isRegularFile(firmware)) copyFile(folder, "firmware-3.74.zip", firmware);
        Path games = internal.resolve("games");
        if (!Files.isDirectory(games)) return;
        try (var directories = Files.newDirectoryStream(games)) {
            for (Path path : directories) {
                String title = path.getFileName().toString();
                if (!HostedBuild.validTitle(title)) continue;
                HostedBuild build = new HostedBuild(context, title);
                HostedSaves saves = new HostedSaves(context.getFilesDir(), title);
                try (var session = saves.openSession()) {
                    copyBuild(folder, build);
                    copySaves(folder, title, saves);
                    copySaveBackups(folder, title, saves);
                    copyAddons(folder, build);
                }
            }
        }
    }

    @FunctionalInterface
    private interface Sync { void run(Uri folder) throws Exception; }

    private void automatic(Sync work) {
        Uri folder = location();
        if (folder == null) return;
        try {
            work.run(folder);
        } catch (Exception failure) {
            android.util.Log.w("VitaNativeStorage", "Could not sync the selected folder", failure);
            try { Files.write(internal.resolve(ERROR), new byte[]{1}); }
            catch (IOException ignored) { /* The private working files are still present. */ }
        }
    }

    void syncBuildLocked(HostedBuild build) { automatic(folder -> copyBuild(folder, build)); }

    void syncAddonsLocked(HostedBuild build) { automatic(folder -> copyAddons(folder, build)); }

    void syncFirmware(Path firmware) {
        automatic(folder -> copyFile(folder, "firmware-3.74.zip", firmware));
    }

    void syncSaveBackup(String title, HostedSaves saves, String name) {
        automatic(folder -> copyFile(titleFolder(folder, "Saves", title), name, saves.backupFile(name)));
    }

    static void syncSaves(Context context, String title, long waitForExitMillis) {
        if (!HostedBuild.validTitle(title)) return;
        VitaNativeStorage storage = new VitaNativeStorage(context);
        if (storage.location() == null) return;
        SAVE_SYNC.execute(() -> storage.automatic(folder -> {
            HostedSaves saves = new HostedSaves(storage.context.getFilesDir(), title);
            try (var session = saves.openSession(waitForExitMillis)) {
                storage.copySaves(folder, title, saves);
            }
        }));
    }

    private void copyBuild(Uri folder, HostedBuild build) throws Exception {
        if (!build.ready() || !build.completeModule(build.modules)) return;
        replace(titleFolder(folder, "Builds", build.titleId), build.titleId + "-vita-native-build.zip",
                output -> new HostedBuildStorage(context, build).writeArchive(output));
    }

    private void copySaves(Uri folder, String title, HostedSaves saves) throws Exception {
        var entries = saves.snapshotEntries();
        if (entries.isEmpty()) return; // Keep the last good backup even after deleting a local save.
        replace(titleFolder(folder, "Saves", title), title + "-latest-save.zip",
                output -> saves.writeSnapshot(output, entries));
    }

    private void copyAddons(Uri folder, HostedBuild build) throws Exception {
        Path direct = GameDataStorage.directRoot(context, folder);
        if (GameDataStorage.onSelectedDrive(build, "addcont0", direct)) return;
        Path installed = build.fs.resolve("addcont0");
        for (String name : new VitaAddons(context, build).installed()) {
            Path addon = installed.resolve(name);
            replace(titleFolder(folder, "DLC", build.titleId), name + ".zip", output -> {
                try (var zip = new ZipOutputStream(output); var paths = Files.walk(addon)) {
                    var files = paths.iterator();
                    while (files.hasNext()) {
                        Path file = files.next();
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                        zip.putNextEntry(new ZipEntry(addon.relativize(file).toString()));
                        Files.copy(file, zip);
                        zip.closeEntry();
                    }
                }
            });
        }
    }

    private void copySaveBackups(Uri folder, String title, HostedSaves saves) throws Exception {
        var backups = saves.backups();
        if (backups.isEmpty()) return;
        Uri destination = titleFolder(folder, "Saves", title);
        for (String name : backups) {
            if (find(destination, name, false) == null) copyFile(destination, name, saves.backupFile(name));
        }
    }

    private Uri titleFolder(Uri parent, String category, String title) throws IOException {
        return directory(directory(parent, category), title);
    }

    private Uri directory(Uri parent, String name) throws IOException {
        synchronized (WRITES) {
            try (var channel = storageLock(); var lock = channel.lock()) {
                Uri existing = find(parent, name, true);
                return existing == null ? create(parent, DIRECTORY_MIME, name) : existing;
            }
        }
    }

    private Uri create(Uri parent, String mime, String name) throws IOException {
        Uri made = DocumentsContract.createDocument(resolver, parent, mime, name);
        if (made == null) throw new IOException("Android could not create " + name + " in this folder.");
        return DocumentsContract.buildDocumentUriUsingTree(parent, DocumentsContract.getDocumentId(made));
    }

    private Uri find(Uri parent, String name, boolean directory) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent));
        try (var rows = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (rows == null) throw new IOException("The Vita Native folder is unavailable.");
            while (rows.moveToNext()) {
                if (name.equals(rows.getString(1)) && directory == DIRECTORY_MIME.equals(rows.getString(2))) {
                    return DocumentsContract.buildDocumentUriUsingTree(parent, rows.getString(0));
                }
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface Writer { void write(OutputStream output) throws Exception; }

    private void copyFile(Uri folder, String name, Path file) throws Exception {
        replace(folder, name, output -> Files.copy(file, output));
    }

    private void replace(Uri folder, String name, Writer writer) throws Exception {
        synchronized (WRITES) {
            try (var channel = storageLock(); var lock = channel.lock()) {
                replaceLocked(folder, name, writer);
            }
        }
    }

    private FileChannel storageLock() throws IOException {
        return FileChannel.open(internal.resolve("managed-storage.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE);
    }

    private void replaceLocked(Uri folder, String name, Writer writer) throws Exception {
        String transaction = UUID.randomUUID().toString();
        Uri temp = create(folder, "application/octet-stream", "copy-" + transaction + ".part");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = resolver.openOutputStream(temp, "wt")) {
                if (stream == null) throw new IOException("Android could not open the destination.");
                writer.write(new DigestOutputStream(stream, digest));
            }
            byte[] expected = digest.digest();
            try (var input = resolver.openInputStream(temp)) {
                if (input == null) throw new IOException("Android could not reopen the destination.");
                var verified = new DigestInputStream(input, digest);
                byte[] buffer = new byte[128 * 1024];
                while (verified.read(buffer) != -1) { /* Feed the digest. */ }
            }
            if (!MessageDigest.isEqual(expected, digest.digest())) throw new IOException("The storage copy did not verify.");
            Uri old = find(folder, name, false);
            Uri previous = old == null ? null : rename(old, "previous-" + transaction + ".zip");
            try {
                rename(temp, name);
                temp = null;
            } catch (IOException | RuntimeException failure) {
                if (previous != null) rename(previous, name);
                throw failure;
            }
            if (previous != null) discard(previous);
        } finally {
            if (temp != null) discard(temp);
        }
    }

    private Uri rename(Uri file, String name) throws IOException {
        Uri renamed = DocumentsContract.renameDocument(resolver, file, name);
        if (renamed == null) throw new IOException("The storage provider could not replace " + name + ".");
        return DocumentsContract.buildDocumentUriUsingTree(file, DocumentsContract.getDocumentId(renamed));
    }

    private void discard(Uri file) {
        try { DocumentsContract.deleteDocument(resolver, file); }
        catch (IOException | RuntimeException ignored) { /* A verified backup can remain if the provider refuses deletion. */ }
    }
}
