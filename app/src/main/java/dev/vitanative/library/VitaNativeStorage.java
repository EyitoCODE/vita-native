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

    private android.content.SharedPreferences destinations() {
        return context.getSharedPreferences("game-storage-overrides", Context.MODE_PRIVATE);
    }

    boolean hasOverride(String title) { return destinations().contains(title); }

    Uri gameLocation(String title) {
        String override = destinations().getString(title, null);
        return override == null ? location() : override.isEmpty() ? null : Uri.parse(override);
    }

    Path gameRoot(String title) throws IOException {
        Uri folder = gameLocation(title);
        Path direct = GameDataStorage.directRoot(context, folder);
        if (direct == null && folder != null && hasOverride(title))
            throw new IOException("Reconnect this game's drive and restore direct file access.");
        return direct;
    }

    // The title lock also prevents moves during a running game. Never change the
    // global folder when moving a single title. Only publish a choice after copying.
    void changeGameLocation(String title, Uri tree, boolean inherit) throws Exception {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid game ID.");
        if (AndroidBuildService.building(title) || AndroidBuildService.queued(title))
            throw new IOException("Finish or cancel this game's build before moving it.");
        Uri folder = inherit ? location() : null;
        if (!inherit && tree != null) {
            if (!LibraryFiles.isTreeSelection(tree)) throw new IOException("Choose a device folder.");
            folder = LibraryFiles.treeDocument(tree);
            if (new LibraryFiles(context).overlapsVita3k(folder))
                throw new IOException("Choose a folder separate from Vita3K.");
            if (GameDataStorage.directRoot(context, folder) == null)
                throw new IOException("Select a device folder and enable direct file access.");
            resolver.takePersistableUriPermission(tree, STORAGE_ACCESS);
        }
        Path direct = GameDataStorage.directRoot(context, folder);
        HostedBuild build = new HostedBuild(context, title);
        if (Files.isSymbolicLink(build.root) || !Files.isDirectory(build.fs, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Install the game first.");
        try (var lock = new HostedSaves(context.getFilesDir(), title).openSession()) {
            GameDataStorage.relocateLocked(build, direct);
            var changes = destinations().edit();
            if (inherit) changes.remove(title);
            else changes.putString(title, folder == null ? "" : folder.toString());
            if (!changes.commit()) throw new IOException("Storage moved. Recheck the game location before continuing.");
            syncBuildLocked(build);
        }
    }

    /** The caller holds the title lock and has already committed the active slot. */
    void syncPreparedSelectionLocked(String title) {
        try { syncBuildLocked(new HostedBuild(context, title)); }
        catch (RuntimeException unavailable) { markSyncError(); }
    }

    void placePreparedBuild(PreparedBuildRequest request) {
        String title = request.title();
        HostedBuild build = new HostedBuild(context, title);
        try (var session = new HostedSaves(context.getFilesDir(), title).openSession()) {
            if (!request.current(context)) throw new IOException("The reviewed storage location changed.");
            if (request.internal()) {
                if (!destinations().edit().putString(title, "").commit())
                    throw new IOException("Could not save the internal location.");
                return; // A fresh installation was already published on internal storage.
            }
            GameDataStorage.relocateLocked(build, gameRoot(title));
            syncBuildLocked(build);
        } catch (IOException | RuntimeException error) {
            // Publication has already succeeded. Do not report a compilation failure
            // or remove the last working copy if the selected volume disappears.
            markSyncError();
        }
    }

    private void markSyncError() {
        try { Files.write(internal.resolve(ERROR), new byte[]{1}); }
        catch (IOException ignored) { /* Internal storage may also be full. */ }
    }

    boolean hasSyncError() { return Files.isRegularFile(internal.resolve(ERROR)); }

    void configure(Uri tree, boolean reuse) throws Exception {
        if (!LibraryFiles.isTreeSelection(tree)) throw new IOException("Choose a folder for Vita Native.");
        Uri parent = LibraryFiles.treeDocument(tree);
        var library=new LibraryFiles(context);
        if (library.insideLinkedVita3k(parent)) {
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
        if (library.overlapsVita3k(folder)) {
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
                if (hasOverride(title)) continue;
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
                for (var profile : new UserProfiles(context).all()) {
                    HostedSaves saves = new HostedSaves(context.getFilesDir(), title, profile.id());
                    try (var session = saves.openSession()) {
                        if ("default".equals(profile.id())) {
                            Uri target = hasOverride(title) ? gameLocation(title) : folder;
                            if (target != null) {
                                copyBuild(target, build);
                                copyAddons(target, build);
                            }
                        }
                        copySaveBackups(folder,title,saves);
                        saves.mirrorExistingAutomatic((name,previous)->mirrorAutomatic(folder,title,saves,name,previous));
                    }
                }
            }
        }
    }

    @FunctionalInterface
    private interface Sync { void run(Uri folder) throws Exception; }

    private void automatic(Sync work) {
        automatic(location(), work);
    }

    private void automatic(Uri folder, Sync work) {
        if (folder == null) return;
        try {
            work.run(folder);
        } catch (Exception failure) {
            android.util.Log.w("VitaNativeStorage", "Could not sync the selected folder", failure);
            markSyncError();
        }
    }

    void syncBuildLocked(HostedBuild build) { automatic(gameLocation(build.titleId), folder -> copyBuild(folder, build)); }

    void syncAddonsLocked(HostedBuild build) { automatic(gameLocation(build.titleId), folder -> copyAddons(folder, build)); }

    void syncFirmware(Path firmware) {
        automatic(folder -> copyFile(folder, "firmware-3.74.zip", firmware));
    }

    void syncSaveBackup(String title, HostedSaves saves, String name) {
        automatic(folder -> copyBackup(saveFolder(folder, title, saves), name, saves.backupFile(name)));
    }

    static void syncSaves(Context context, String title, long waitForExitMillis) {
        syncSaves(context, title, waitForExitMillis, new UserProfiles(context).active().id());
    }

    static void syncSaves(Context context, String title, long waitForExitMillis, String profile) {
        if (!HostedBuild.validTitle(title)) return;
        VitaNativeStorage storage = new VitaNativeStorage(context);
        SAVE_SYNC.execute(()->{
            HostedSaves saves=new HostedSaves(storage.context.getFilesDir(),title,profile);
            try{
                var prefs=storage.context.getSharedPreferences("automatic-backups",Context.MODE_PRIVATE);
                if(prefs.getBoolean(title+"."+profile,prefs.getBoolean(title,false)))saves.requestAutomaticBackup();
                storage.finishAutomaticBackup(title,saves,waitForExitMillis);
                Uri folder=storage.location();
                if(folder!=null)try(var session=saves.openSession(waitForExitMillis)){
                    storage.copySaveBackups(folder,title,saves);
                }
            }catch(Exception unavailable){
                android.util.Log.w("VitaNativeStorage","Save backup deferred",unavailable);
                storage.markSyncError();
            }
        });
    }

    private void copyBuild(Uri folder, HostedBuild build) throws Exception {
        if (!build.ready()) return;
        if (PreparedPlay.ownsSlot(build.root)) {
            // Prepared modules have a different identity and layout from legacy archives.
            // Keep their private executable copy and mirror the verified payload separately.
            Path slot = build.modules.getParent();
            replace(titleFolder(folder, "Builds", build.titleId), build.titleId + "-prepared.zip", output -> {
                try (var zip = new ZipOutputStream(output); var files = Files.list(build.modules)) {
                    for (Path file : files.toArray(Path[]::new))
                        writePreparedFile(zip, file, "modules/" + file.getFileName());
                    writePreparedFile(zip, slot.resolve("edition"), "edition");
                    if (Files.exists(slot.resolve("requires-app0"), LinkOption.NOFOLLOW_LINKS))
                        writePreparedFile(zip, slot.resolve("requires-app0"), "requires-app0");
                }
            });
            return;
        }
        if (!build.completeModule(build.modules)) return;
        replace(titleFolder(folder, "Builds", build.titleId), build.titleId + "-vita-native-build.zip",
                output -> new HostedBuildStorage(context, build).writeArchive(output));
    }

    private static void writePreparedFile(ZipOutputStream zip, Path file, String name) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unexpected prepared build file.");
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private Uri saveFolder(Uri folder, String title, HostedSaves saves) throws IOException {
        Uri parent = "default".equals(saves.profileId()) ? folder
                : directory(directory(folder, "Profiles"), saves.profileId());
        return titleFolder(parent, "Saves", title);
    }

    void finishAutomaticBackup(String title,HostedSaves saves,long waitMillis) throws IOException{
        saves.finishAutomaticBackup(java.time.Instant.now(),waitMillis,
                (name,previous)->{
                    Uri folder=location();
                    if(folder!=null)mirrorAutomatic(folder,title,saves,name,previous);
                });
    }

    private void mirrorAutomatic(Uri folder,String title,HostedSaves saves,String name,
                                 java.util.List<String> previous) throws IOException{
        try{
            Uri destination=saveFolder(folder,title,saves);
            var paths=new java.util.ArrayList<Path>();
            for(String item:previous)paths.add(saves.backupFile(item));
            synchronized(WRITES){
                try(var channel=storageLock();var lock=channel.lock()){
                    StorageCopy.replaceAutomatic(destination(destination),title+"-automatic-v2.zip",
                            saves.backupFile(name),paths);
                }
            }
        }catch(IOException failed){markSyncError();throw failed;}
        catch(Exception failed){markSyncError();throw new IOException("Selected save backup folder unavailable.",failed);}
    }

    private void copyAddons(Uri folder, HostedBuild build) throws Exception {
        Path direct = GameDataStorage.directRoot(context, folder);
        for (AddonState.Slot slot : new VitaAddons(context, build).inventory()) {
            if (!slot.usable()) continue; // Never guess between conflicting copies.
            String mount = slot.state() == AddonState.State.ENABLED
                    ? GameDataStorage.ENABLED_ADDONS : GameDataStorage.DISABLED_ADDONS;
            if (GameDataStorage.onSelectedDrive(build, mount, direct)) continue;
            Path addon = slot.directory();
            // Exported copies are independent backups, not runtime state. Never
            // delete an existing export simply because an add-on was disabled.
            replace(titleFolder(folder, "DLC", build.titleId), slot.id() + ".zip", output -> {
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
        Uri destination = saveFolder(folder, title, saves);
        for (String name : backups) {
            if(!saves.markedAutomatic(name))copyBackup(destination,name,saves.backupFile(name));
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
            Uri match = null;
            while (rows.moveToNext()) {
                if (name.equals(rows.getString(1)) && directory == DIRECTORY_MIME.equals(rows.getString(2))) {
                    if (match != null) throw new IOException("Ambiguous storage name: " + name);
                    match = DocumentsContract.buildDocumentUriUsingTree(parent, rows.getString(0));
                }
            }
            return match;
        }
    }

    private void copyFile(Uri folder, String name, Path file) throws Exception {
        replace(folder, name, output -> Files.copy(file, output));
    }

    private void replace(Uri folder, String name, StorageCopy.Writer writer) throws Exception {
        synchronized (WRITES) {
            try (var channel = storageLock(); var lock = channel.lock()) {
                StorageCopy.replace(destination(folder), name, writer);
            }
        }
    }

    private FileChannel storageLock() throws IOException {
        return FileChannel.open(internal.resolve("managed-storage.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE);
    }

    private void copyBackup(Uri folder, String name, Path file) throws Exception {
        synchronized (WRITES) {
            try (var channel = storageLock(); var lock = channel.lock()) {
                StorageCopy.copyBackup(destination(folder), name, file);
            }
        }
    }

    private StorageCopy.Destination<Uri> destination(Uri folder) {
        return new StorageCopy.Destination<Uri>() {
            public Uri create(String label) throws IOException {
                return VitaNativeStorage.this.create(folder, "application/octet-stream", label);
            }
            public OutputStream openWrite(Uri file) throws IOException { return resolver.openOutputStream(file, "wt"); }
            public java.io.InputStream openRead(Uri file) throws IOException { return resolver.openInputStream(file); }
            public Uri find(String label) throws IOException { return VitaNativeStorage.this.find(folder, label, false); }
            public Uri rename(Uri file, String label) throws IOException { return VitaNativeStorage.this.rename(file, label); }
            public void discard(Uri file) { VitaNativeStorage.this.discard(file); }
        };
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
