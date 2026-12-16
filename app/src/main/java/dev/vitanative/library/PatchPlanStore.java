package dev.vitanative.library;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Private, profile-and-title scoped copies. Never persists a provider URI or input executable. */
final class PatchPlanStore {
    private static final Object LOCK = new Object();
    private static final String DIGEST = "[a-f0-9]{64}";
    private static final String KEY = DIGEST + ":[a-z0-9][a-z0-9.-]{0,59}";
    private static final int MAX_SELECTION_BYTES = 4096;
    private final Path directory;
    private final String title;

    record Snapshot(List<PatchPlans.Pack> packs, Set<String> selected) {}

    PatchPlanStore(Path appFiles, String profile, String title) {
        if (!profile.matches("[a-z0-9-]{1,64}") || !PatchPlans.TITLE.matcher(title).matches()) {
            throw new IllegalArgumentException("Invalid private patch plan scope.");
        }
        this.title = title;
        directory = appFiles.resolve("patch-plans").resolve(profile).resolve(title);
    }

    Snapshot load() throws IOException {
        synchronized (LOCK) {
            var packs = new ArrayList<PatchPlans.Pack>();
            if (Files.exists(directory)) {
                try (var files = Files.newDirectoryStream(directory, "*.pack")) {
                    for (Path file : files) {
                        if (packs.size() >= PatchPlans.MAX_PACKS || !Files.isRegularFile(file) || Files.isSymbolicLink(file)) {
                            throw new IOException("Invalid local patch library.");
                        }
                        try (var input = Files.newInputStream(file)) {
                            var pack = PatchPlans.decode(read(input, PatchPlans.MAX_PACK));
                            requireTitle(pack);
                            if (!file.getFileName().toString().equals(pack.id() + ".pack")) {
                                throw new IOException("A stored patch file has changed.");
                            }
                            packs.add(pack);
                        }
                    }
                }
            }
            packs.sort(java.util.Comparator.comparing(PatchPlans.Pack::name).thenComparing(PatchPlans.Pack::id));
            Set<String> selected = readSelection();
            PatchPlans.selected(packs, selected);
            return new Snapshot(List.copyOf(packs), selected);
        }
    }

    private Set<String> readSelection() throws IOException {
        Path selection = directory.resolve("selected.txt");
        if (!Files.exists(selection)) return Set.of();
        if (!Files.isRegularFile(selection) || Files.isSymbolicLink(selection)) {
            throw new IOException("Invalid local patch selection.");
        }
        var result = new HashSet<String>();
        try (var input = Files.newInputStream(selection)) {
            String data = new String(read(input, MAX_SELECTION_BYTES), StandardCharsets.US_ASCII);
            for (String key : data.split("\n")) {
                if (key.isEmpty()) continue;
                if (!key.matches(KEY) || !result.add(key) || result.size() > PatchPlans.MAX_SELECTED) {
                    throw new IOException("Invalid local patch selection.");
                }
            }
        }
        return Set.copyOf(result);
    }

    Snapshot add(InputStream input) throws IOException {
        byte[] bytes = read(input, PatchPlans.MAX_PACK);
        var pack = PatchPlans.decode(bytes);
        requireTitle(pack);
        synchronized (LOCK) {
            Snapshot before = load();
            if (before.packs().stream().anyMatch(p -> p.id().equals(pack.id()))) return before;
            if (before.packs().size() >= PatchPlans.MAX_PACKS) throw new IOException("Remove a file before importing another.");
            save(directory.resolve(pack.id() + ".pack"), bytes);
            return load();
        }
    }

    Snapshot remove(String id) throws IOException {
        if (!id.matches(DIGEST)) throw new IOException("Invalid patch file.");
        synchronized (LOCK) {
            Snapshot before = load();
            var keys = new HashSet<>(before.selected());
            keys.removeIf(k -> k.startsWith(id + ":"));
            writeSelection(keys);
            Files.deleteIfExists(directory.resolve(id + ".pack"));
            return load();
        }
    }

    PatchPlans.Plan verifyAndSave(Set<String> keys, String revision, String appVersion, Path elf) throws IOException {
        synchronized (LOCK) {
            List<PatchPlans.Choice> selected = PatchPlans.selected(load().packs(), keys);
            PatchPlans.Plan plan = selected.isEmpty() ? null : PatchPlans.verify(selected, title, revision, appVersion, elf);
            writeSelection(keys);
            return plan;
        }
    }

    @FunctionalInterface
    interface Publication { void run() throws IOException; }

    void withSelection(String expected, Publication work) throws IOException {
        synchronized (LOCK) {
            Snapshot snapshot = load();
            List<PatchPlans.Choice> selected = PatchPlans.selected(snapshot.packs(), snapshot.selected());
            if (selected.isEmpty() || !PatchPlans.selectionKey(selected).equals(expected)) {
                throw new IOException("The saved patch selection changed. Verify it and build again.");
            }
            work.run();
        }
    }

    private void requireTitle(PatchPlans.Pack pack) throws IOException {
        if (!pack.entries().get(0).target().title().equals(title)) throw new IOException("Patch file is for a different title or region.");
    }

    private void writeSelection(Set<String> keys) throws IOException {
        String text = String.join("\n", new java.util.TreeSet<>(keys));
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        if (bytes.length > MAX_SELECTION_BYTES) throw new IOException("Patch selection is too large.");
        save(directory.resolve("selected.txt"), bytes);
    }

    private void save(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".patch-", ".tmp");
        try {
            Files.write(temp, bytes);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("Could not read patch file.");
        var bytes = new ByteArrayOutputStream(Math.min(limit, 32768));
        byte[] buffer = new byte[8192];
        while (bytes.size() <= limit) {
            int count = input.read(buffer, 0, Math.min(buffer.length, limit + 1 - bytes.size()));
            if (count < 0) return bytes.toByteArray();
            if (count == 0) {
                int next = input.read();
                if (next < 0) return bytes.toByteArray();
                bytes.write(next);
            } else bytes.write(buffer, 0, count);
        }
        throw new IOException("Patch file exceeds the size limit.");
    }
}
