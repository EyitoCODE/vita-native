package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.LinkedHashMap;
import java.util.List;

/** Redacted hints only. Nothing loaded here may start a build or reopen a document. */
final class BuildQueueRecovery {
    enum Kind { GAME, UPDATE, PATCH }
    enum Stage { WAITING, ACTIVE }
    record Entry(String title, Kind kind, Stage stage) {
        Entry {
            if (!title.matches("PCS[A-I][0-9]{5}") || kind == null || stage == null)
                throw new IllegalArgumentException("Invalid recovery hint");
        }
    }

    private static final int LIMIT = 64, MAX_BYTES = 2048;
    private final Path file;

    BuildQueueRecovery(Path directory) { file = directory.resolve("build-queue-review-v1"); }

    private LinkedHashMap<String, Entry> load() throws IOException {
        var result = new LinkedHashMap<String, Entry>();
        ByteBuffer data = ByteBuffer.allocate(MAX_BYTES + 1);
        try (var channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            while (data.hasRemaining() && channel.read(data) != -1) {}
        } catch (NoSuchFileException missing) { return result; }
        if (data.position() > MAX_BYTES) return result;
        String[] lines = new String(data.array(), 0, data.position(), StandardCharsets.US_ASCII).split("\n", -1);
        if (lines.length < 2 || lines.length > LIMIT + 2 || !lines[0].equals("1") || !lines[lines.length - 1].isEmpty())
            return result;
        try {
            for (int i = 1; i < lines.length - 1; i++) {
                String[] fields = lines[i].split(":", -1);
                if (fields.length != 3) throw new IllegalArgumentException();
                var entry = new Entry(fields[0], Kind.valueOf(fields[1]), Stage.valueOf(fields[2]));
                if (result.putIfAbsent(entry.title(), entry) != null) throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException corrupt) { result.clear(); }
        return result;
    }

    List<Entry> entries() throws IOException { return List.copyOf(load().values()); }

    void put(Entry entry) throws IOException { putAll(List.of(entry)); }

    void putAll(List<Entry> entries) throws IOException {
        if (entries.isEmpty()) return;
        var records = load();
        for (Entry entry : entries) records.put(entry.title(), entry);
        while (records.size() > LIMIT) {
            String oldestWaiting = records.values().stream().filter(e -> e.stage() == Stage.WAITING)
                    .map(Entry::title).findFirst().orElseGet(() -> records.keySet().iterator().next());
            records.remove(oldestWaiting);
        }
        write(records);
    }

    void remove(String title) throws IOException {
        var records = load();
        if (records.remove(title) != null) write(records);
    }

    private void write(LinkedHashMap<String, Entry> records) throws IOException {
        var content = new StringBuilder("1\n");
        for (Entry e : records.values()) content.append(e.title()).append(':').append(e.kind())
                .append(':').append(e.stage()).append('\n');
        var bytes = ByteBuffer.wrap(content.toString().getBytes(StandardCharsets.US_ASCII));
        var staged = file.resolveSibling("build-queue-review-v1.pending");
        try {
            try (var channel = FileChannel.open(staged, StandardOpenOption.WRITE, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(staged); }
    }
}
