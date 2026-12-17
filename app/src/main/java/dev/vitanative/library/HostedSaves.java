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

/** One hosted title's save directory, shared by the library and the game process. */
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

    public HostedSaves(File files, String title) {
        if (!title.matches("PCS[A-I][0-9]{5}")) throw new IllegalArgumentException("Invalid title ID");
        this.title = title;
        root = files.toPath().resolve("games").resolve(title);
        saves = root.resolve("fs").resolve(SAVE_FOLDER);
        backups = root.resolve("save-backups");
        recovery = saves.resolveSibling(".savedata-recovery");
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

    /** Patch build/play use the same lock without running recovery or changing stock data. */
    FileChannel openPatchBuildSession() throws IOException {
        return acquireSession(0, false);
    }
    private FileChannel acquireSession(long waitMillis, boolean recover) throws IOException {
        return acquireSession(waitMillis, recover, false);
    }

    private FileChannel acquireSession(long waitMillis, boolean recover, boolean allowMissingSaveParent) throws IOException {
        if (recover) Files.createDirectories(saves.getParent());
        else if (!localDirectory(saves.getParent()) && !allowMissingSaveParent)
            throw new IOException("The installed title folder is unavailable.");
        FileChannel channel = FileChannel.open(root.resolve("save.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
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
            if (recover) {
                GameUpdate.recover(root);
                if (Files.exists(recovery)) {
                    if (Files.exists(saves)) deleteTree(recovery);
                    else move(recovery, saves);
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
        Path archive = backupFile(name);
        if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("The selected local backup is unavailable.");
        long size = Files.readAttributes(archive, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).size();
        try (InputStream source = Files.newInputStream(archive, LinkOption.NOFOLLOW_LINKS)) {
            VerifiedSaveExport.copy(source, size, destination);
        }
    }

    public void requestAutomaticBackup() throws IOException {
        Files.write(root.resolve(".auto-pending"), new byte[0]);
    }

    void finishAutomaticBackup() throws IOException {
        finishAutomaticBackup(Instant.now());
    }

    void finishAutomaticBackup(Instant now) throws IOException {
        Path pending = root.resolve(".auto-pending");
        if (!Files.isRegularFile(pending)) return;
        try (var session = openSession(3500)) {
            if (!Files.isRegularFile(pending)) return;
            snapshot("automatic", now);
            Files.deleteIfExists(pending);
        }
    }

    record AutomaticBackupStatus(Instant latest, boolean pending) {}

    AutomaticBackupStatus automaticBackupStatus() throws IOException {
        for (Path folder : List.of(root.getParent(), root)) {
            if (!localDirectory(folder)) return new AutomaticBackupStatus(null, false);
        }
        boolean pending;
        try {
            var attrs = Files.readAttributes(root.resolve(".auto-pending"), BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile()) throw new IOException("The automatic backup status is unavailable.");
            pending = true;
        } catch (NoSuchFileException missing) {
            pending = false;
        }
        Instant latest = localDirectory(backups) ? AutoSaveRetention.latest(backups, title) : null;
        return new AutomaticBackupStatus(latest, pending);
    }

    List<AutoSaveRetention.Item> reviewAutomaticBackups() throws IOException {
        return reviewAutomaticBackups(Instant.now());
    }

    List<AutoSaveRetention.Item> reviewAutomaticBackups(Instant now) throws IOException {
        if (!localBackupFolder()) return List.of();
        try (var session = acquireSession(0, false)) {
            return AutoSaveRetention.review(backups, title, now);
        }
    }

    AutoSaveRetention.Result removeReviewedAutomaticBackups(List<AutoSaveRetention.Item> approved,
                                                             Instant now) throws IOException {
        if (approved.isEmpty()) return new AutoSaveRetention.Result(0, 0, 0);
        if (!localBackupFolder()) return new AutoSaveRetention.Result(0, approved.size(), 0);
        try (var session = acquireSession(0, false)) {
            return AutoSaveRetention.remove(backups, title, now, List.copyOf(approved));
        }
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
        private final String title, name;
        private final java.util.Map<String, String> current, incoming;

        private RestorePreview(String title, String name, java.util.Map<String, String> current,
                               java.util.Map<String, String> incoming) {
            this.title = title;
            this.name = name;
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
        if (approved == null || !title.equals(approved.title)) throw new IOException("Choose a backup for this game.");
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
                var current = treeIdentity(saves, snapshotEntries());
                var incoming = treeIdentity(stage, checkedSaveTree(stage));
                if (incoming.isEmpty()) throw new IOException("The backup contains no save data.");
                if (approved != null) {
                    if (!current.equals(approved.current) || !incoming.equals(approved.incoming))
                        throw new IOException("The save or backup changed. Open Restore saves and review it again.");
                    Files.createDirectories(saves.getParent());
                    // Still under the same lock. Keep the existing mandatory safety snapshot.
                    install(stage, "before-restore");
                }
                return new RestorePreview(title, name, current, incoming);
            } finally {
                deleteTree(stage);
            }
        }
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
        try (var zip = new ZipOutputStream(new java.io.FilterOutputStream(output) {
            @Override public void close() throws IOException { flush(); }
        })) {
            if (comment != null) zip.setComment(comment);
            zip.putNextEntry(new ZipEntry(TITLE_MARKER));
            zip.write(title.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Path file : entries) {
                boolean directory = Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS);
                String nameInZip = saves.relativize(file).toString().replace(File.separatorChar, '/');
                validatePath(nameInZip);
                zip.putNextEntry(new ZipEntry(SAVE_FOLDER + "/" + nameInZip + (directory ? "/" : "")));
                if (!directory) Files.copy(file, zip);
                zip.closeEntry();
            }
        }
    }

    private String snapshot(String reason) throws IOException {
        return snapshot(reason, Instant.now());
    }

    private String snapshot(String reason, Instant now) throws IOException {
        List<Path> entries = snapshotEntries();
        if (entries.isEmpty()) return null;
        Files.createDirectories(backups);
        boolean automatic = "automatic".equals(reason);
        String suffix = automatic
                ? "v1-" + now.toEpochMilli() + "-" + UUID.randomUUID()
                : UUID.randomUUID().toString().substring(0, 8);
        String name = BACKUP_TIME.format(now) + "_" + title + "_" + reason + "_" + suffix + ".zip";
        Path temporary = Files.createTempFile(backups, ".backup-", ".part");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                writeSnapshot(output, entries, automatic ? AutoSaveRetention.marker(name) : null);
                output.getFD().sync();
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
        if (Files.exists(saves)) move(saves, recovery);
        try {
            move(stage, saves);
        } catch (IOException failed) {
            if (Files.exists(recovery)) move(recovery, saves);
            throw failed;
        }
        deleteTree(recovery);
    }

    // Resolve the source layout before extracting into staging. Use its title marker or wrapper to identify the save.
    private void unpack(Path archive, Path stage) throws IOException {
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
                }
            }
            if (files == 0) throw new IOException("The ZIP contains no save data.");
            String legacyFile = java.util.Map.of("PCSE00240", "NinPri_PSV.dat").get(title);
            if (marker == null && titlePrefix == null
                    && (legacyFile == null || !Files.isRegularFile(stage.resolve(legacyFile)))) {
                throw new IOException("Choose a Vita Native backup or a compatible save ZIP for " + title + ".");
            }
            if (marker == null) convertVita3kSlots(stage);
        }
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
