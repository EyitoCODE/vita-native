package dev.vitanative.library;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** One hosted title's save directory, scoped to a local profile under the shared title lock. */
public final class HostedSaves {
    private static final String SAVE_FOLDER = "savedata0";
    private static final String TITLE_MARKER = "vita-native-title.txt";
    private static final java.util.regex.Pattern VITA3K_SLOT = java.util.regex.Pattern.compile(
            "SlotParam_(0|[1-9][0-9]{0,9})\\.bin");
    private static final int SLOT_PARAM_BYTES = 0x34c;
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final int MAX_FILES = 4096;
    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss")
            .withZone(ZoneId.systemDefault());
    private final String title;
    private final Path root;
    private final Path saves;
    private final Path backups;
    private final Path recovery;

    private final String profile;
    private final Path pendingBackup;
    // Set only for this instance's synchronous passive launcher maintenance.
    private HostedBuild resumeBuild;

    public HostedSaves(File files, String title) {
        this(files, title, "default");
    }

    public HostedSaves(File files, String title, String profile) {
        if (profile == null) profile = "default";
        if (!"default".equals(profile) && !profile.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw new IllegalArgumentException("Invalid save profile");
        this.profile = profile;
        if (!title.matches("PCS[A-I][0-9]{5}")) throw new IllegalArgumentException("Invalid title ID");
        this.title = title;
        root = files.toPath().resolve("games").resolve(title);
        String suffix = "default".equals(profile) ? "" : "-" + profile;
        saves = root.resolve("fs").resolve("savedata-" + profile);
        backups = root.resolve("save-backups" + suffix);
        recovery = saves.resolveSibling(".savedata-recovery" + suffix);
        pendingBackup = root.resolve(".auto-pending" + suffix);
    }

    String profileId() { return profile; }

    // The runtime expects savedata0. Change its private mount only under the
    // exclusive title lock, before SDL starts. A legacy directory belongs to Default.
    private void migrateLegacyLocked() throws IOException {
        Path legacy = saves.resolveSibling(SAVE_FOLDER);
        Path original = saves.resolveSibling("savedata-default");
        if (Files.isDirectory(legacy, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(original, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Two default save folders found. Both were preserved.");
            Files.move(legacy, original, StandardCopyOption.ATOMIC_MOVE);
        } else if (!Files.isSymbolicLink(legacy) && Files.exists(legacy, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unexpected save file. Check game storage.");
        }
        if (Files.isSymbolicLink(saves) || Files.isSymbolicLink(recovery) || Files.isSymbolicLink(backups))
            throw new IOException("Invalid profile save location.");
    }

    public void mountForPlay() throws IOException {
        Path link = saves.resolveSibling(SAVE_FOLDER);
        try{Files.createDirectories(saves);treeIdentity(saves,snapshotEntries());}
        catch(IOException invalid){throw new IOException("Save integrity check failed. Original preserved; use Manage Saves / Check or recover save.",invalid);}
        if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(saves)) return;
        if (Files.exists(link, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(link))
            throw new IOException("Save mount is occupied.");
        Path staged = link.resolveSibling(".save-link");
        if (Files.isSymbolicLink(staged)) Files.delete(staged);
        Files.createSymbolicLink(staged, saves);
        Files.move(staged, link, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    Path location() {
        return saves;
    }

    /** The game retains this channel until SDL has stopped its native thread. */
    public FileChannel openSession() throws IOException {
        return openSession(0);
    }

    FileChannel openSession(long waitMillis) throws IOException {
        return acquireSession(waitMillis, true);
    }

    /** Import only trophies; never run game or save recovery as an incidental side effect. */
    FileChannel openTrophyImportSession() throws IOException {
        return acquireSession(0, false);
    }

    /** Refuse removal during a session or pending recovery. Never recover as a removal side effect. */
    FileChannel openRemovalSession() throws IOException {
        return acquireSession(0, false);
    }

    /** Shader preparation reads only installed program data, before the game ever starts. */
    FileChannel openShaderPreparationSession() throws IOException {
        return acquireSession(0, false, true);
    }

    /** Patch build/play use the same lock without running recovery or changing stock data. */
    FileChannel openPatchBuildSession() throws IOException {
        return acquireSession(0, false);
    }
    private FileChannel acquireSession(long waitMillis, boolean recover) throws IOException {
        return acquireSession(waitMillis, recover, false);
    }

    /** A user retry of a PKG rebuild can recover its journal under the title lock
     * without running unrelated save/profile migration. */
    FileChannel openLegacyPkgRecoverySession() throws IOException {
        return acquireSession(0, false, true, true, null);
    }

    private FileChannel acquireSession(long waitMillis, boolean recover, boolean allowMissingSaveParent) throws IOException {
        return acquireSession(waitMillis, recover, allowMissingSaveParent, false, null);
    }

    FileChannel openReviewedPlainRecoverySession(String reviewed) throws IOException {
        if (reviewed == null) throw new IOException("Review the interrupted migration first.");
        return acquireSession(0, false, true, true, reviewed);
    }

    private FileChannel acquireSession(long waitMillis, boolean recover, boolean allowMissingSaveParent,
                                       boolean recoverLegacyPkg, String reviewedPlain) throws IOException {
        if (recover && resumeBuild != null && deferResumeMaintenance(resumeBuild))
            throw new IOException("Earlier-title recovery and backup need explicit review.");
        if (recover) Files.createDirectories(saves.getParent());
        else if (!localDirectory(saves.getParent()) && !allowMissingSaveParent)
            throw new IOException("The installed title folder is unavailable.");
        FileChannel channel = FileChannel.open(root.resolve("save.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        boolean acquired = false;
        try {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(waitMillis);
            while (!trySessionLock(channel)) {
                if (waitMillis == 0 || System.nanoTime() >= deadline) throw busy();
                try {
                    Thread.sleep(100);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Save operation interrupted.", cancelled);
                }
            }
            if (recover && resumeBuild != null && deferResumeMaintenance(resumeBuild))
                throw new IOException("Earlier-title recovery and backup need explicit review.");
            if (reviewedPlain != null) {
                if (!reviewedPlain.equals(LegacyPkgPublication.pendingPlainReview(root)))
                    throw new IOException("The reviewed migration changed.");
                GameUpdate.recover(root);
            } else if (recoverLegacyPkg && LegacyPkgPublication.pending(root)) {
                if (LegacyPkgPublication.pendingPlain(root))
                    throw new IOException("Review the interrupted plain migration first.");
                GameUpdate.recover(root);
            }
            if (recover) {
                GameUpdate.recover(root);
                migrateLegacyLocked();
                if (Files.exists(recovery)) {
                    if (Files.exists(saves,LinkOption.NOFOLLOW_LINKS)) {
                        // An interrupted swap is ambiguous; keep the old tree rather
                        // than discarding it without proving its safety copy exists.
                        move(recovery,recovery.resolveSibling(".savedata-preserved-"+profile+"-"+UUID.randomUUID()));
                    } else move(recovery, saves);
                }
            } else if (Files.exists(root.resolve(".update"), LinkOption.NOFOLLOW_LINKS)
                    || Files.exists(recovery, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Finish the pending title recovery, then try again.");
            }
            acquired = true;
            return channel;
        } finally {
            if (!acquired) channel.close();
        }
    }

    private static boolean trySessionLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock() != null;
        } catch (OverlappingFileLockException alreadyLocked) {
            return false;
        }
    }

    private IOException busy() {
        return new IOException("Quit the game or wait for the current save operation, then try again.");
    }

    @FunctionalInterface interface ResumeStep { void run() throws IOException; }

    private boolean deferResumeMaintenance(HostedBuild build) {
        return build == null || !title.equals(build.titleId) || !root.equals(build.root)
                || LegacyPkgPublication.pendingPlain(root) || build.classicInPreparedOnly().present();
    }

    /** The launcher must neither recover an earlier title nor rotate its old backup
     * implicitly, including a plain journal whose slot has appeared. Recheck before
     * each callback and after acquisition of the shared lock by this instance. */
    void resumeMaintenance(HostedBuild build, ResumeStep recover, ResumeStep automatic) throws IOException {
        if (deferResumeMaintenance(build)) return;
        if (resumeBuild != null) throw new IOException("Save maintenance is already running.");
        resumeBuild = build;
        try {
            recover.run();
            if (!deferResumeMaintenance(build)) automatic.run();
        } finally { resumeBuild = null; }
    }

    /** Recognized earlier hosted games have save-only access, not launch authority.
     * No recovery, remount, restore, delete or mirror; the shared title lock protects reads. */
    private void requireEarlierClassic(HostedBuild build) throws IOException {
        if (build == null || !title.equals(build.titleId) || !root.equals(build.root)
                || !localDirectory(root.getParent()) || !localDirectory(root)
                || !build.classicInPreparedOnly().present())
            throw new IOException("The earlier title changed. Open Manage Saves again.");
        if (!Files.notExists(root.resolve(".update"), LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(recovery, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Finish the pending recovery before exporting saves.");
    }

    private FileChannel earlierClassicSession(HostedBuild build) throws IOException {
        requireEarlierClassic(build);
        FileChannel session = acquireSession(0, false, true);
        try {
            requireEarlierClassic(build);
            return session;
        } catch (IOException | RuntimeException failure) {
            session.close();
            throw failure;
        }
    }

    String backupEarlierClassic(HostedBuild build) throws IOException {
        try (var session = earlierClassicSession(build)) {
            String name = backupVerifiedLocked("classic-save");
            if (name == null) throw new IOException("There is no save data for this profile. Older shared saves belong to Default.");
            return name;
        }
    }

    List<String> earlierClassicBackups(HostedBuild build) throws IOException {
        try (var session = earlierClassicSession(build)) {
            if (!localDirectory(backups)) return List.of();
            return backups().stream().filter(name -> name.matches("[a-zA-Z0-9_-]+\\.zip")).collect(Collectors.toList());
        }
    }

    void exportEarlierClassicBackup(HostedBuild build, String name, VerifiedSaveExport.Destination destination) throws IOException {
        try (var session = earlierClassicSession(build)) {
            if (!localBackupFolder()) throw new IOException("The local backup folder is unavailable.");
            Path archive = backupFile(name);
            if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("The selected local backup is unavailable.");
            // Earlier-title export requires an exact title marker, not a guessed archive name.
            try (var zip = new ZipFile(archive.toFile())) {
                ZipEntry marker = zip.getEntry(TITLE_MARKER);
                if (marker == null || marker.isDirectory()) throw new IOException("This backup lacks a verified title marker; it was kept.");
                try (var input = zip.getInputStream(marker)) {
                    byte[] expected = title.getBytes(StandardCharsets.UTF_8);
                    if (!java.util.Arrays.equals(expected, StreamReads.read(input, expected.length + 1)))
                        throw new IOException("This backup is for a different game.");
                }
            }
            exportBackupLocked(name, destination);
        }
    }

    List<String> backups() throws IOException {
        if (!Files.isDirectory(backups)) return List.of();
        try (var files = Files.list(backups)) {
            return files.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    .map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".zip"))
                    .sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
    }

    Path backupFile(String name) throws IOException {
        if (name == null || !name.matches("[a-zA-Z0-9_-]+\\.zip")) throw new IOException("Invalid backup name.");
        return backups.resolve(name);
    }

    void exportBackup(String name, VerifiedSaveExport.Destination destination) throws IOException {
        if (!localBackupFolder()) throw new IOException("The local backup folder is unavailable.");
        try(var session=acquireSession(0,false,true)){
            exportBackupLocked(name, destination);
        }
    }

    private void exportBackupLocked(String name, VerifiedSaveExport.Destination destination) throws IOException {
        if (!localBackupFolder()) throw new IOException("The local backup folder is unavailable.");
        Path archive = backupFile(name);
        if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("The selected local backup is unavailable.");
        verifyArchive(archive);
        long size=Files.readAttributes(archive,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).size();
        try(InputStream source=Files.newInputStream(archive,LinkOption.NOFOLLOW_LINKS)){
            VerifiedSaveExport.copy(source,size,destination);
        }
    }

    public void requestAutomaticBackup() throws IOException {
        Files.write(pendingBackup,new byte[0],StandardOpenOption.CREATE,StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS);
    }

    void finishAutomaticBackup() throws IOException {
        finishAutomaticBackup(Instant.now());
    }

    void finishAutomaticBackup(Instant now) throws IOException {
        finishAutomaticBackup(now,3500,(name,previous)->{});
    }

    @FunctionalInterface
    interface AutomaticMirror { void publish(String name,List<String> previous) throws IOException; }
    private record VerifiedAutomatic(AutoSaveRetention.Item item,String fingerprint){}

    private java.util.Map<String,String> verifyArchive(Path archive) throws IOException{
        if(!Files.isRegularFile(archive,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Backup is not a regular file.");
        Path stage=Files.createTempDirectory(root,".save-verify-");
        try{
            unpack(archive,stage);
            var entries=checkedSaveTree(stage);
            if(entries.isEmpty())throw new IOException("Backup contains no save files.");
            return treeIdentity(stage,entries);
        }finally{deleteTree(stage);}
    }

    /** Verify before trusting an archive as a restore point. Damaged/unreadable
     * archives remain untouched, never become the rotation authority. */
    private List<VerifiedAutomatic> verifiedAutomatic() throws IOException{
        if(!localBackupFolder())return List.of();
        var result=new ArrayList<VerifiedAutomatic>();
        for(var item:AutoSaveRetention.marked(backups,title)){
            try{result.add(new VerifiedAutomatic(item,fingerprint(verifyArchive(backupFile(item.name())))));}
            catch(IOException damaged){/* Preserve unreadable/damaged copies. */}
        }
        return List.copyOf(result);
    }

    void finishAutomaticBackup(Instant now,long waitMillis,AutomaticMirror mirror) throws IOException{
        Path pending=pendingBackup;
        if(!Files.isRegularFile(pending,LinkOption.NOFOLLOW_LINKS))return;
        try(var session=openSession(waitMillis)){
            if(!Files.isRegularFile(pending,LinkOption.NOFOLLOW_LINKS))return;
            List<Path> entries=snapshotEntries();
            var previous=verifiedAutomatic();
            if(entries.isEmpty()){
                // No native save data; never rotate the last good snapshot away.
                if(!previous.isEmpty()){
                    var retained=previous.get(0).item();
                    mirror.publish(retained.name(),previous.stream().map(v->v.item().name()).collect(StreamLists.immutable()));
                    AutoSaveRetention.rotateVerified(backups,title,retained,
                            previous.stream().map(VerifiedAutomatic::item).collect(StreamLists.immutable()));
                }
                Files.deleteIfExists(pending);return;
            }
            String current=fingerprint(treeIdentity(saves,entries));
            var matching=previous.stream().filter(v->current.equals(v.fingerprint())).findFirst();
            String name;
            if(matching.isPresent()){
                name=matching.get().item().name(); // identical bytes and relative paths, even across clock changes
            }else{
                name=snapshotFrom(saves,entries,"automatic",now,true);
                if(name==null)throw new IOException("No automatic snapshot was published.");
            }
            var retained=AutoSaveRetention.marked(backups,title).stream()
                    .filter(item->name.equals(item.name())).findFirst().orElseThrow(
                            ()->new IOException("Could not identify the verified automatic snapshot."));
            // External SAF replacement is read-back verified. If unavailable,
            // keep pending and all local restore points for retry.
            mirror.publish(name,previous.stream().map(v->v.item().name()).collect(StreamLists.immutable()));
            AutoSaveRetention.rotateVerified(backups,title,retained,
                    previous.stream().map(VerifiedAutomatic::item).collect(StreamLists.immutable()));
            Files.deleteIfExists(pending);
        }
    }

    /** Selected-folder sync may mirror an existing verified snapshot without
     * creating a new automatic backup or exposing private live files. */
    void mirrorExistingAutomatic(AutomaticMirror mirror) throws IOException{
        var previous=verifiedAutomatic();
        if(!previous.isEmpty())mirror.publish(previous.get(0).item().name(),
                previous.stream().map(v->v.item().name()).collect(StreamLists.immutable()));
    }

    boolean markedAutomatic(String name) throws IOException{
        if(!localBackupFolder())return false;
        return AutoSaveRetention.marked(backups,title).stream().anyMatch(i->name.equals(i.name()));
    }

    record AutomaticBackupStatus(Instant latest, boolean pending) {}

    AutomaticBackupStatus automaticBackupStatus() throws IOException {
        for (Path folder : List.of(root.getParent(), root)) {
            if (!localDirectory(folder)) return new AutomaticBackupStatus(null, false);
        }
        boolean pending;
        try {
            var attrs = Files.readAttributes(pendingBackup, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile()) throw new IOException("The automatic backup status is unavailable.");
            pending = true;
        } catch (NoSuchFileException missing) {
            pending = false;
        }
        Instant latest=null;
        if(localDirectory(backups)){
            try(var session=acquireSession(0,false,true)){
                var verified=verifiedAutomatic();
                if(!verified.isEmpty())latest=Instant.ofEpochMilli(verified.get(0).item().createdMillis());
            }
        }
        return new AutomaticBackupStatus(latest, pending);
    }

    // Only inspect the app-private backup directory: never follow a redirected title or backup folder.
    private boolean localBackupFolder() throws IOException {
        for (Path folder : List.of(root.getParent(), root, backups)) {
            if (!localDirectory(folder)) return false;
        }
        return true;
    }

    private static boolean localDirectory(Path folder) throws IOException {
        try {
            var attrs = Files.readAttributes(folder, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory()) throw new IOException("The local backup folder is unavailable.");
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    // Metadata-only advisory allowance for the archive and a verification tree.
    // A missing/empty save is zero; any uncertainty is reported by the caller.
    long buildBackupPlanningBytes() throws IOException {
        Path folder = buildSaveFolder();
        if (folder == null) return 0;
        var entries = checkedSaveTree(folder);
        if (entries.isEmpty()) return 0;
        long bytes = 0;
        for (Path path : entries) {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isRegularFile()) {
                if (attrs.size() > MAX_BYTES - bytes) throw new IOException("Save data exceeds backup limits.");
                bytes += attrs.size();
            } else if (!attrs.isDirectory()) throw new IOException("Invalid save entry.");
        }
        return 2 * bytes + (4L << 20); // advisory ZIP overhead; actual bytes can differ
    }

    private Path buildSaveFolder() throws IOException {
        if (!localDirectory(root.getParent()) || !localDirectory(root)) return null;
        if (!Files.notExists(recovery, LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(root.resolve(".update"), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Finish pending title/save recovery before rebuilding.");
        if (!localDirectory(saves.getParent())) return null;
        Path folder = currentSaveForReview();
        return localDirectory(folder) ? folder : null;
    }

    /** Caller holds the existing shared title/session lock; never reacquires it.
     * A manual-style private restore point, independent of play-exit rotation or
     * external mirroring. A repeated identical save verifies one exact archive,
     * without scanning, replacing or deleting any previous backup. */
    String backupBeforeBuildLocked() throws IOException {
        return backupVerifiedLocked("before-build");
    }

    private String backupVerifiedLocked(String reason) throws IOException {
        Path folder = buildSaveFolder();
        if (folder == null) return null;
        var entries = checkedSaveTree(folder);
        if (entries.isEmpty()) return null;
        var expected = treeIdentity(folder, entries);
        String content = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                java.util.Base64.getDecoder().decode(fingerprint(expected)));
        String name = title + "_" + reason + "_" + content + ".zip";
        if (!localDirectory(backups)) Files.createDirectory(backups);
        Path destination = backupFile(name);
        if (!Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
            if (!expected.equals(verifyArchive(destination))
                    || !expected.equals(treeIdentity(folder, checkedSaveTree(folder))))
                throw new IOException("The existing build safety backup cannot be verified; saves and backup were kept.");
            return name;
        }
        Path temporary = Files.createTempFile(backups, ".build-safety-", ".part");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                writeSnapshotFrom(folder, output, entries, null);
                output.getFD().sync();
            }
            if (!expected.equals(verifyArchive(temporary))
                    || !expected.equals(treeIdentity(folder, checkedSaveTree(folder))))
                throw new IOException("The build safety backup could not be verified; saves were kept.");
            // No replace option; the same title lock serializes backup publication.
            Files.move(temporary, destination);
            return name;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    String backup() throws IOException {
        try (FileChannel session = openSession()) {
            String name = snapshot("backup");
            if (name == null) throw new IOException("There is no save data to back up yet.");
            return name;
        }
    }

    void restore(String name) throws IOException {
        try (FileChannel session = openSession()) {
            replaceFrom(backupFile(name), "before-restore");
        }
    }

    /** A summary and an immutable comparison of the exact two trees shown to the player. */
    static final class RestorePreview {
        private final String title, name, profile;
        private final java.util.Map<String, String> current, incoming;

        private RestorePreview(String profile, String title, String name, java.util.Map<String, String> current,
                               java.util.Map<String, String> incoming) {
            this.title = title;
            this.name = name;
            this.profile = profile;
            this.current = current;
            this.incoming = incoming;
        }

        int added() { return incoming.entrySet().stream().mapToInt(e ->
                !e.getValue().isEmpty() && current.getOrDefault(e.getKey(), "").isEmpty() ? 1 : 0).sum(); }
        int replaced() { return incoming.entrySet().stream().mapToInt(e -> {
            String before = current.getOrDefault(e.getKey(), "");
            return !e.getValue().isEmpty() && !before.isEmpty() && !before.equals(e.getValue()) ? 1 : 0;
        }).sum(); }
        int removed() { return current.entrySet().stream().mapToInt(e ->
                !e.getValue().isEmpty() && incoming.getOrDefault(e.getKey(), "").isEmpty() ? 1 : 0).sum(); }
        int unchanged() { return incoming.entrySet().stream().mapToInt(e ->
                !e.getValue().isEmpty() && e.getValue().equals(current.get(e.getKey())) ? 1 : 0).sum(); }
    }

    RestorePreview previewRestore(String name) throws IOException {
        return compareRestore(name, null);
    }

    void restoreReviewed(RestorePreview approved) throws IOException {
        if (approved == null || !title.equals(approved.title) || !profile.equals(approved.profile)) throw new IOException("Choose a backup for this game.");
        compareRestore(approved.name, approved);
    }

    private RestorePreview compareRestore(String name, RestorePreview approved) throws IOException {
        if (!localBackupFolder()) throw new IOException("The local backup folder is unavailable.");
        // Read-only preview must neither run recovery nor create an empty live save folder.
        try (var session = acquireSession(0, false, true)) {
            Path archive = backupFile(name);
            if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("The selected backup is unavailable.");
            Path stage = Files.createTempDirectory(root, ".save-restore-preview-");
            try {
                unpack(archive, stage);
                Path legacy = saves.resolveSibling(SAVE_FOLDER);
                boolean legacyDefault = profile.equals("default") && Files.isDirectory(legacy, LinkOption.NOFOLLOW_LINKS);
                if (legacyDefault && Files.exists(saves, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Two default save folders found. Both were preserved.");
                var current = legacyDefault ? treeIdentity(legacy, checkedSaveTree(legacy))
                        : treeIdentity(saves, snapshotEntries());
                var incoming = treeIdentity(stage, checkedSaveTree(stage));
                if (incoming.isEmpty()) throw new IOException("The backup contains no save data.");
                if (approved != null) {
                    if (!current.equals(approved.current) || !incoming.equals(approved.incoming))
                        throw new IOException("The save or backup changed. Open Restore saves and review it again.");
                    Files.createDirectories(saves.getParent());
                    migrateLegacyLocked();
                    // Still under the same lock. Keep the existing mandatory safety snapshot.
                    install(stage, "before-restore");
                }
                return new RestorePreview(profile, title, name, current, incoming);
            } finally {
                deleteTree(stage);
            }
        }
    }

    record SaveHealth(boolean readable,String detail){}
    SaveHealth inspectHealth() throws IOException{
        try(var session=acquireSession(0,false,true)){
            var stamp=recoveryStamp(currentSaveForReview());
            return new SaveHealth(stamp.readable(),stamp.readable()
                    ? "The save files are structurally readable. Game-specific data corruption cannot be ruled out."
                    : "The current save cannot be read or validated. Its original files are preserved. A verified backup or compatible external save can be used to recover.");
        }
    }

    private record RecoveryStamp(boolean readable,java.util.Map<String,String> identity,
                                 String rootIdentity){}
    private RecoveryStamp recoveryStamp(Path folder) throws IOException{
        BasicFileAttributes attrs;
        try{attrs=Files.readAttributes(folder,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
        catch(NoSuchFileException missing){return new RecoveryStamp(true,java.util.Map.of(),"missing");}
        String rootIdentity=folder.getFileName()+":"+attrs.fileKey()+":"+attrs.size()+":"
                +attrs.creationTime()+":"+attrs.lastModifiedTime();
        try{
            if(!attrs.isDirectory())throw new IOException("Save root is not a directory.");
            return new RecoveryStamp(true,treeIdentity(folder,checkedSaveTree(folder)),rootIdentity);
        }catch(IOException damaged){
            // A full hash cannot be claimed for an unreadable tree. Root identity
            // is only a stale-review guard; the original is never overwritten.
            return new RecoveryStamp(false,java.util.Map.of(),rootIdentity);
        }
    }
    record RecoveryPreview(String title,String profile,RecoveryStamp current,
                            java.util.Map<String,String> incoming,int fileCount){}
    ReviewedSource recoveryBackup(String name){
        return (stage,bytes,entries)->{
            if(!localBackupFolder()||!Files.isRegularFile(backupFile(name),LinkOption.NOFOLLOW_LINKS))
                throw new IOException("The recovery backup is unavailable.");
            return unpack(backupFile(name),stage);
        };
    }
    RecoveryPreview previewRecovery(ReviewedSource source) throws IOException{
        return recoverReviewed(source,null,false);
    }
    void applyRecovery(ReviewedSource source,RecoveryPreview preview,boolean confirmed) throws IOException{
        if(!confirmed||preview==null||!title.equals(preview.title())||!profile.equals(preview.profile()))
            throw new IOException("Review and confirm the recovery for this game and profile.");
        recoverReviewed(source,preview,true);
    }
    private RecoveryPreview recoverReviewed(ReviewedSource source,RecoveryPreview approved,boolean apply) throws IOException{
        if(!localDirectory(root.getParent())||!localDirectory(root))throw new IOException("The title save folder is unavailable.");
        try(var session=acquireSession(0,false,true)){
            Path current=currentSaveForReview();
            var stamp=recoveryStamp(current);
            Path stage=Files.createTempDirectory(root,".save-recovery-review-");
            try{
                source.copyTo(stage,MAX_BYTES,MAX_FILES);
                List<Path> entries=checkedSaveTree(stage);
                if(entries.isEmpty())throw new IOException("The recovery source contains no save data.");
                var incoming=treeIdentity(stage,entries);
                var preview=new RecoveryPreview(title,profile,stamp,incoming,
                        (int)entries.stream().filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).count());
                if(!apply)return preview;
                if(!preview.equals(approved))throw new IOException("The current save or recovery source changed. Review again.");
                Files.createDirectories(saves.getParent());
                migrateLegacyLocked();
                // Never delete the damaged tree, even if a byte-for-byte ZIP
                // is impossible. Keep it under a uniquely named private sibling.
                Path preserved=saves.resolveSibling(".savedata-preserved-"+profile+"-"+UUID.randomUUID());
                boolean had=Files.exists(saves,LinkOption.NOFOLLOW_LINKS);
                if(had&&stamp.readable()){
                    var original=snapshotEntries();
                    if(!original.isEmpty())snapshotFrom(saves,original,"before-recovery",Instant.now(),true);
                }
                if(had)move(saves,preserved);
                try{move(stage,saves);}
                catch(IOException failure){
                    if(had&&!Files.exists(saves,LinkOption.NOFOLLOW_LINKS))try{move(preserved,saves);}
                    catch(IOException rollback){failure.addSuppressed(rollback);}
                    throw failure;
                }
                return preview;
            }finally{deleteTree(stage);}
        }
    }

    private static String fingerprint(java.util.Map<String,String> tree){
        try{
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            new java.util.TreeMap<>(tree).forEach((path,hash)->{
                digest.update(path.getBytes(StandardCharsets.UTF_8));digest.update((byte)0);
                digest.update(hash.getBytes(StandardCharsets.US_ASCII));digest.update((byte)0);
            });
            return java.util.Base64.getEncoder().encodeToString(digest.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static java.util.Map<String, String> treeIdentity(Path folder, List<Path> entries) throws IOException {
        var hashes = new java.util.HashMap<String, String>();
        java.security.MessageDigest digest;
        try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] buffer = new byte[64 * 1024];
        long read = 0;
        for (Path path : entries) {
            String key = folder.relativize(path).toString().replace(File.separatorChar, '/');
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                hashes.put(key, "");
                continue;
            }
            digest.reset();
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                for (int n; (n = input.read(buffer)) != -1; ) {
                    read += n;
                    if (read > MAX_BYTES) throw new IOException("The save data is too large.");
                    digest.update(buffer, 0, n);
                }
            }
            hashes.put(key, java.util.Base64.getEncoder().encodeToString(digest.digest()));
        }
        return java.util.Map.copyOf(hashes);
    }

    /** An external source fills private staging and may report its latest file modification time. */
    @FunctionalInterface
    interface ReviewedSource {
        Instant copyTo(Path destination, long byteLimit, int entryLimit) throws IOException;
    }

    @FunctionalInterface
    interface OpenSaveZip { InputStream open() throws IOException; }

    ReviewedSource zipImportSource(OpenSaveZip source) {
        return (stage, bytes, entries) -> {
            Path archive = Files.createTempFile(root, ".save-import-preview-", ".zip");
            try {
                try (var input = source.open(); var output = Files.newOutputStream(archive)) {
                    if (input == null) throw new IOException("Couldn't open the save ZIP.");
                    copyLimited(input, output, bytes + 4 * 1024 * 1024);
                }
                return unpack(archive, stage);
            } finally {
                Files.deleteIfExists(archive);
            }
        };
    }

    ReviewedSource folderImportSource(ReviewedSource source) {
        return (stage, bytes, entries) -> {
            Instant date = source.copyTo(stage, bytes, entries);
            convertVita3kSlots(stage);
            return date;
        };
    }

    enum ImportChoice { KEEP_EXISTING, REPLACE, KEEP_BOTH }

    private record SaveTree(java.util.Map<String, String> identity, long bytes, Instant latest, String version) {}
    record ImportResult(ImportChoice choice, boolean changed, String backupName, boolean recoveryCleanupPending) {}

    /** Immutable, title/profile-bound comparison. No private file paths or content exposed to the UI. */
    static final class ImportPreview {
        private final String title, profile;
        private final SaveTree current, incoming;
        private final RestorePreview diff;

        private ImportPreview(String title, String profile, SaveTree current, SaveTree incoming) {
            this.title = title;
            this.profile = profile;
            this.current = current;
            this.incoming = incoming;
            diff = new RestorePreview(profile, title, "import", current.identity(), incoming.identity());
        }

        boolean hasExisting() { return !current.identity().isEmpty(); }
        boolean identical() { return current.identity().equals(incoming.identity()); }
        boolean hasConflict() { return hasExisting() && !identical(); }
        int added() { return diff.added(); }
        int replaced() { return diff.replaced(); }
        int removed() { return diff.removed(); }
        int unchanged() { return diff.unchanged(); }
        long currentBytes() { return current.bytes(); }
        long incomingBytes() { return incoming.bytes(); }
        Instant currentDate() { return current.latest(); }
        Instant incomingDate() { return incoming.latest(); }
        String currentVersion() { return current.version(); }
        String incomingVersion() { return incoming.version(); }
    }

    ImportPreview previewImport(ReviewedSource source) throws IOException {
        return reviewOrApplyImport(source, null, null, false).preview();
    }

    ImportResult applyImport(ReviewedSource source, ImportPreview approved, ImportChoice choice,
                             boolean overwriteConfirmed) throws IOException {
        if (approved == null || choice == null || !title.equals(approved.title)
                || !profile.equals(approved.profile)) throw new IOException("Review the save for this game and profile again.");
        if (choice == ImportChoice.KEEP_EXISTING) return new ImportResult(choice, false, null, false);
        if (choice == ImportChoice.REPLACE && approved.hasConflict() && !overwriteConfirmed)
            throw new IOException("Confirm overwriting the current save separately.");
        return reviewOrApplyImport(source, approved, choice, overwriteConfirmed).result();
    }

    private record ReviewedImport(ImportPreview preview, ImportResult result) {}

    private Path currentSaveForReview() throws IOException {
        Path legacy = saves.resolveSibling(SAVE_FOLDER);
        Path defaultSave = saves.resolveSibling("savedata-default");
        boolean legacyDefault = Files.isDirectory(legacy, LinkOption.NOFOLLOW_LINKS);
        if (legacyDefault && Files.exists(defaultSave, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Two default save folders found. Both were preserved.");
        if (!legacyDefault && !Files.isSymbolicLink(legacy) && Files.exists(legacy, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unexpected save file. Check game storage.");
        if (Files.isSymbolicLink(saves) || Files.isSymbolicLink(recovery) || Files.isSymbolicLink(backups))
            throw new IOException("Invalid profile save location.");
        return profile.equals("default") && legacyDefault ? legacy : saves;
    }

    private SaveTree summarize(Path folder, List<Path> entries, boolean current, Instant reported) throws IOException {
        long bytes = 0;
        Instant latest = reported;
        for (Path path : entries) {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            bytes += attrs.size();
            if (bytes > MAX_BYTES) throw new IOException("The save data is too large.");
            if (current) {
                Instant modified = attrs.lastModifiedTime().toInstant();
                if (modified.isAfter(Instant.EPOCH) && (latest == null || modified.isAfter(latest))) latest = modified;
            }
        }
        String version = "";
        for (String name : List.of("sce_sys/param.sfo", "param.sfo")) {
            Path metadata = folder.resolve(name);
            if (!Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS) || Files.size(metadata) > 128 * 1024) continue;
            byte[] sfo;
            try (var input = Files.newInputStream(metadata, LinkOption.NOFOLLOW_LINKS)) {
                sfo = StreamReads.read(input, 128 * 1024 + 1);
            }
            if (sfo.length > 128 * 1024) continue;
            String foundTitle = LibraryFiles.readSfoTitleId(sfo);
            if (!current && foundTitle.matches("PCS[A-I][0-9]{5}") && !title.equals(foundTitle))
                throw new IOException("The selected save metadata is for a different game.");
            String candidate = LibraryFiles.readSfoString(sfo, "APP_VER");
            if (candidate.matches("[0-9]{1,4}[.][0-9]{1,2}")) { version = candidate; break; }
        }
        return new SaveTree(treeIdentity(folder, entries), bytes, latest, version);
    }

    private ReviewedImport reviewOrApplyImport(ReviewedSource source, ImportPreview approved,
                                                ImportChoice choice, boolean confirmed) throws IOException {
        if (!localDirectory(root.getParent()) || !localDirectory(root))
            throw new IOException("The title save folder is unavailable.");
        // Preview never recovers/migrates the live save. Re-open the source and
        // compare the exact trees under the same lock again before any change.
        try (var session = acquireSession(0, false, true)) {
            if (!localDirectory(saves.getParent()) && Files.exists(saves.getParent(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid save directory.");
            Path currentFolder = currentSaveForReview();
            List<Path> existing = localDirectory(currentFolder) ? checkedSaveTree(currentFolder) : List.of();
            SaveTree current = summarize(currentFolder, existing, true, null);
            Path stage = Files.createTempDirectory(root, ".save-import-preview-");
            try {
                Instant date = source.copyTo(stage, MAX_BYTES, MAX_FILES);
                // Each source normalizes its own layout; native ZIPs retain exact filenames.
                List<Path> entries = checkedSaveTree(stage);
                if (entries.isEmpty()) throw new IOException("The selected source contains no save data.");
                SaveTree incoming = summarize(stage, entries, false, date);
                ImportPreview preview = new ImportPreview(title, profile, current, incoming);
                if (approved == null) return new ReviewedImport(preview, null);
                if (!current.equals(approved.current) || !incoming.equals(approved.incoming))
                    throw new IOException("The save or selected source changed. Review the import again.");
                if (preview.identical()) return new ReviewedImport(preview, new ImportResult(choice, false, null, false));
                if (choice == ImportChoice.KEEP_BOTH) {
                    // Keep the whole incoming save as a manually restorable ZIP; never
                    // merge files or alter the active save, including legacy mounts.
                    String name = snapshotFrom(stage, entries, "imported-copy", Instant.now(), true);
                    return new ReviewedImport(preview, new ImportResult(choice, false, name, false));
                }
                if (choice != ImportChoice.REPLACE || preview.hasConflict() && !confirmed)
                    throw new IOException("Confirm overwriting the current save separately.");
                Files.createDirectories(saves.getParent());
                migrateLegacyLocked();
                String name = snapshotFrom(saves, snapshotEntries(), "before-import", Instant.now(), true);
                boolean cleanupPending = !publishStagedSave(stage);
                return new ReviewedImport(preview, new ImportResult(choice, true, name, cleanupPending));
            } finally {
                deleteTree(stage);
            }
        }
    }

    void importSaves(InputStream input) throws IOException {
        try (FileChannel session = openSession()) {
            Path archive = Files.createTempFile(root, ".save-import-", ".zip");
            try {
                try (var output = Files.newOutputStream(archive)) {
                    copyLimited(input, output, MAX_BYTES + 4 * 1024 * 1024);
                }
                replaceFrom(archive, "before-import");
            } finally {
                Files.deleteIfExists(archive);
            }
        }
    }

    interface SaveFolder {
        void copyTo(Path destination, long byteLimit, int entryLimit) throws IOException;
    }

    void importFolder(SaveFolder source) throws IOException {
        importFolder(source, false);
    }

    boolean importFolderIfMissing(SaveFolder source) throws IOException {
        return importFolder(source, true);
    }

    private boolean importFolder(SaveFolder source, boolean onlyIfMissing) throws IOException {
        try (FileChannel session = openSession()) {
            if (onlyIfMissing && Files.exists(saves, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(saves, LinkOption.NOFOLLOW_LINKS)) return false;
                try (var existing = Files.list(saves)) {
                    if (existing.findAny().isPresent()) return false;
                }
            }
            Path stage = Files.createTempDirectory(saves.getParent(), ".savedata-import-");
            try {
                source.copyTo(stage, MAX_BYTES, MAX_FILES);
                convertVita3kSlots(stage);
                install(stage, "before-import");
                return true;
            } finally {
                deleteTree(stage);
            }
        }
    }

    // Convert Vita3K slot metadata to the slot-file layout expected by the hosted runtime.
    private static void convertVita3kSlots(Path stage) throws IOException {
        // The formats store the same SceAppUtilSaveDataSlotParam with different filenames.
        try (var files = Files.newDirectoryStream(stage, "SlotParam_*.bin")) {
            for (Path source : files) {
                var slot = VITA3K_SLOT.matcher(source.getFileName().toString());
                if (!slot.matches() || Long.parseLong(slot.group(1)) > 0xffffffffL
                        || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(source) != SLOT_PARAM_BYTES) continue;
                Path marker = stage.resolve(".slot" + slot.group(1));
                if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) move(source, marker);
            }
        }
    }

    void delete() throws IOException {
        try (FileChannel session = openSession()) {
            if (snapshot("before-delete") == null) throw new IOException("There is no save data to delete.");
            Path discarded = saves.resolveSibling(".savedata-deleted-" + UUID.randomUUID());
            move(saves, discarded);
            deleteTree(discarded);
        }
    }

    List<Path> snapshotEntries() throws IOException {
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(saves, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return List.of();
        }
        if (!attrs.isDirectory()) throw new IOException("Invalid save folder.");
        return checkedSaveTree(saves);
    }

    // Count actual descendants, including empty and implicit directories. Only a
    // completed traversal can establish that a tree contains no save files.
    private static List<Path> checkedSaveTree(Path folder) throws IOException {
        var entries = new ArrayList<Path>();
        class SaveVisitor extends SimpleFileVisitor<Path> {
            long bytes;
            boolean hasFiles;

            private void add(Path path) throws IOException {
                if (entries.size() == MAX_FILES) throw new IOException("The save data has too many entries.");
                validatePath(folder.relativize(path).toString().replace(File.separatorChar, '/'));
                entries.add(path);
            }

            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs)
                    throws IOException {
                if (!folder.equals(path)) add(path);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) throw new IOException("Invalid save file.");
                add(path);
                if (attrs.size() > MAX_BYTES - bytes) throw new IOException("The save data is too large.");
                bytes += attrs.size();
                hasFiles = true;
                return FileVisitResult.CONTINUE;
            }
        }
        var visitor = new SaveVisitor();
        Files.walkFileTree(folder, visitor); // No links followed; traversal errors propagate.
        return visitor.hasFiles ? entries : List.of();
    }

    // The caller holds the session lock so a title cannot change these files during export.
    void writeSnapshot(java.io.OutputStream output, List<Path> entries) throws IOException {
        writeSnapshot(output, entries, null);
    }

    private void writeSnapshot(java.io.OutputStream output, List<Path> entries, String comment) throws IOException {
        writeSnapshotFrom(saves, output, entries, comment);
    }

    private void writeSnapshotFrom(Path folder, java.io.OutputStream output, List<Path> entries, String comment) throws IOException {
        try (var zip = new ZipOutputStream(new java.io.FilterOutputStream(output) {
            @Override public void close() throws IOException { flush(); }
        })) {
            if (comment != null) zip.setComment(comment);
            zip.putNextEntry(new ZipEntry(TITLE_MARKER));
            zip.write(title.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Path file : entries) {
                boolean directory = Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS);
                String nameInZip = folder.relativize(file).toString().replace(File.separatorChar, '/');
                validatePath(nameInZip);
                ZipEntry item = new ZipEntry(SAVE_FOLDER + "/" + nameInZip + (directory ? "/" : ""));
                var modified = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS);
                if (modified.toMillis() > 0) item.setLastModifiedTime(modified);
                zip.putNextEntry(item);
                if (!directory) Files.copy(file, zip);
                zip.closeEntry();
            }
        }
    }

    /** Profile transfer holds the shared title lock. Keep the incoming whole
     * save as a verified manual restore point without altering active progress. */
    String copyAsManualRestorePointLocked(Path source)throws IOException{
        var entries=checkedSaveTree(source);
        if(entries.isEmpty())throw new IOException("Incoming profile save contains no files.");
        return snapshotFrom(source,entries,"profile-transfer",Instant.now(),true);
    }

    private String snapshot(String reason) throws IOException {
        return snapshot(reason, Instant.now());
    }

    private String snapshot(String reason, Instant now) throws IOException {
        return snapshotFrom(saves, snapshotEntries(), reason, now, true);
    }

    private String snapshotFrom(Path folder, List<Path> entries, String reason, Instant now,
                                boolean verify) throws IOException {
        if (entries.isEmpty()) return null;
        if (!localDirectory(backups)) Files.createDirectories(backups);
        boolean automatic = "automatic".equals(reason);
        String suffix = automatic
                ? "v1-" + now.toEpochMilli() + "-" + UUID.randomUUID()
                : UUID.randomUUID().toString().substring(0, 8);
        String name = BACKUP_TIME.format(now) + "_" + title + "_" + reason + "_" + suffix + ".zip";
        Path temporary = Files.createTempFile(backups, ".backup-", ".part");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                writeSnapshotFrom(folder, output, entries, automatic ? AutoSaveRetention.marker(name) : null);
                output.getFD().sync();
            }
            if (verify) {
                Path checked = Files.createTempDirectory(root, ".save-backup-verify-");
                try {
                    unpack(temporary, checked);
                    if (!treeIdentity(folder, entries).equals(treeIdentity(checked, checkedSaveTree(checked))))
                        throw new IOException("The safety backup could not be verified; the current save was preserved.");
                } finally {
                    deleteTree(checked);
                }
            }
            move(temporary, backupFile(name));
            return name;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void replaceFrom(Path archive, String reason) throws IOException {
        Path stage = Files.createTempDirectory(saves.getParent(), ".savedata-import-");
        try {
            unpack(archive, stage);
            install(stage, reason);
        } finally {
            deleteTree(stage);
        }
    }

    // Snapshot before replacement. Keep the previous directory in recovery until the staged save is in place.
    private void install(Path stage, String reason) throws IOException {
        // Check the final staged tree after extracting implicit parents and converting slots.
        if (checkedSaveTree(stage).isEmpty()) throw new IOException("The selected source contains no save data.");
        snapshot(reason);
        publishStagedSave(stage);
    }

    private boolean publishStagedSave(Path stage) throws IOException {
        if (Files.exists(recovery, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Finish the pending save recovery, then try again.");
        if (Files.exists(saves, LinkOption.NOFOLLOW_LINKS)) move(saves, recovery);
        try {
            move(stage, saves);
        } catch (IOException failed) {
            if (Files.exists(recovery)) move(recovery, saves);
            throw failed;
        }
        // The atomic publication has succeeded. A failure cleaning the previous
        // directory must not be misreported as an unmodified active save. The
        // verified safety ZIP exists for reviewed replacements and recovery can
        // finish under the normal title lock on the next openSession.
        try {
            deleteTree(recovery);
            return true;
        } catch (IOException cleanupPending) {
            return false;
        }
    }

    // Resolve the source layout before extracting into staging. Use its title marker or wrapper to identify the save.
    private Instant unpack(Path archive, Path stage) throws IOException {
        Instant latest = null;
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            if (zip.size() > MAX_FILES + 3) throw new IOException("The backup has too many files.");
            ZipEntry marker = zip.getEntry(TITLE_MARKER);
            if (marker != null) {
                try (InputStream input = zip.getInputStream(marker)) {
                    byte[] expected = title.getBytes(StandardCharsets.UTF_8);
                    if (!java.util.Arrays.equals(expected, StreamReads.read(input, expected.length + 1))) {
                        throw new IOException("This backup is for a different game.");
                    }
                }
            }
            String nestedTitle = "savedata/" + title + "/";
            String topLevelTitle = title + "/";
            String titlePrefix = null;
            if (marker == null) {
                if (containsPrefix(zip, nestedTitle)) titlePrefix = nestedTitle;
                else if (containsPrefix(zip, topLevelTitle)) titlePrefix = topLevelTitle;
            }
            boolean fsWrapped = marker == null && titlePrefix == null && containsPrefix(zip, "fs/");
            boolean wrapped = titlePrefix != null || fsWrapped || marker != null
                    || containsPrefix(zip, SAVE_FOLDER + "/");
            String prefix = titlePrefix != null ? titlePrefix : fsWrapped ? "fs/" + SAVE_FOLDER + "/" : SAVE_FOLDER + "/";
            long bytes = 0;
            int files = 0;
            var seen = new HashSet<String>();
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry item = entries.nextElement();
                String name = item.getName();
                if (!seen.add(name)) throw new IOException("The backup contains a duplicate entry.");
                if (name.equals(TITLE_MARKER) || (fsWrapped && name.equals("fs/"))
                        || (nestedTitle.equals(titlePrefix) && name.equals("savedata/")) || name.equals(prefix)) continue;
                if (wrapped && !name.startsWith(prefix)) throw new IOException("The ZIP must contain only one save.");
                String relative = wrapped ? name.substring(prefix.length()) : name;
                if (item.isDirectory()) relative = relative.substring(0, relative.length() - 1);
                validatePath(relative);
                Path output = stage.resolve(relative);
                if (item.isDirectory()) {
                    Files.createDirectories(output);
                } else {
                    Files.createDirectories(output.getParent());
                    try (var input = new CheckedInputStream(zip.getInputStream(item), new CRC32());
                            var out = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                        long count = copyLimited(input, out, MAX_BYTES - bytes);
                        if (count != item.getSize() || input.getChecksum().getValue() != item.getCrc()) {
                            throw new IOException("A file in the backup is damaged.");
                        }
                        bytes += count;
                        files++;
                    }
                    var modified = item.getLastModifiedTime();
                    if (modified != null && modified.toMillis() > 0) {
                        Files.setLastModifiedTime(output, modified);
                        Instant time = modified.toInstant();
                        if (latest == null || time.isAfter(latest)) latest = time;
                    }
                }
            }
            if (files == 0) throw new IOException("The ZIP contains no save data.");
            assertCompatibleSaveFolder(stage,title,marker!=null||titlePrefix!=null);
            if (marker == null) convertVita3kSlots(stage);
        }
        return latest;
    }

    /** Title evidence is mandatory for unwrapped user ZIPs/folders: a verified
     * title marker, title-specific directory, compatible SFO, or known native
     * legacy filename. No guessing or encrypted save conversion. */
    static void assertCompatibleSaveFolder(Path folder,String title,boolean matchedLayout) throws IOException{
        boolean identified=matchedLayout;
        for(String name:List.of("sce_sys/param.sfo","param.sfo")){
            Path metadata=folder.resolve(name);
            if(!Files.isRegularFile(metadata,LinkOption.NOFOLLOW_LINKS)||Files.size(metadata)>128*1024)continue;
            byte[] bytes;
            try(var input=Files.newInputStream(metadata,LinkOption.NOFOLLOW_LINKS)){bytes=StreamReads.read(input,128*1024+1);}
            if(bytes.length>128*1024)throw new IOException("Save metadata exceeds the supported size.");
            String found=LibraryFiles.readSfoTitleId(bytes);
            if(found.matches("PCS[A-I][0-9]{5}")){
                if(!title.equals(found))throw new IOException("Save metadata belongs to "+found+", not "+title+".");
                identified=true;
            }
        }
        String legacy=java.util.Map.of("PCSE00240","NinPri_PSV.dat").get(title);
        if(!identified&&legacy!=null&&Files.isRegularFile(folder.resolve(legacy),LinkOption.NOFOLLOW_LINKS))identified=true;
        if(!identified)throw new IOException("Could not identify this save for "+title+". Choose a title folder, Vita Native backup, or decrypted save with matching metadata.");
    }

    private static boolean containsPrefix(ZipFile zip, String prefix) {
        return zip.stream().anyMatch(entry -> entry.getName().startsWith(prefix));
    }

    private static void validatePath(String path) throws IOException {
        if (path.contains("\\") || path.contains(":") || path.indexOf(0) >= 0) {
            throw new IOException("The backup contains an invalid file path.");
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                throw new IOException("The backup contains an invalid file path.");
            }
        }
    }

    private static long copyLimited(InputStream input, java.io.OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long copied = 0;
        for (int count; (count = input.read(buffer)) != -1; ) {
            copied += count;
            if (copied > limit) throw new IOException("The backup is too large.");
            output.write(buffer, 0, count);
        }
        return copied;
    }

    private static void move(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void deleteTree(Path root) throws IOException {
        HostedBuild.remove(root);
    }
}
