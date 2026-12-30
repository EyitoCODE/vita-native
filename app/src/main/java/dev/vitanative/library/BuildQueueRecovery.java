package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;

/** Redacted hints only. Nothing loaded here may start a build or reopen a document. */
final class BuildQueueRecovery {
    enum Kind { GAME, UPDATE, PATCH, PREPARED }
    enum Stage { WAITING, ACTIVE }
    // No URI, profile name, path or permission is persisted in the journal.
    record Plan(String id, String source, int workers, int shaders, boolean internal, boolean rebuild, String fallback,
                PlainStartupSelection.Selection startup) {
        Plan(String id, String source, int workers, int shaders, boolean internal, boolean rebuild, String fallback) {
            this(id, source, workers, shaders, internal, rebuild, fallback, null);
        }
        Plan(String id, String source, int workers, int shaders, boolean internal, boolean rebuild) {
            this(id, source, workers, shaders, internal, rebuild, null);
        }
        Plan {
            if (fallback != null && (fallback.equals(id) || !BuildAttempt.validToken(fallback)))
                throw new IllegalArgumentException("Invalid fallback checkpoint");
            if (!BuildAttempt.validToken(id) || !source.matches("[0-9a-f]{64}")
                    || workers < 1 || workers > PreparedBuildRequest.MAX_WORKERS || shaders < 1 || shaders > 3)
                throw new IllegalArgumentException("Invalid prepared plan");
        }
        String encode() { return id + "/" + source + "/" + workers + shaders + (internal ? "1" : "0") + (rebuild ? "1" : "0")
                + (fallback == null ? (startup == null ? "" : "/") : "/" + fallback)
                + (startup == null ? "" : "/" + java.util.Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(startup.encode().getBytes(StandardCharsets.US_ASCII))); }
        static Plan parse(String value) {
            if (value.length() > 1800) throw new IllegalArgumentException("Oversize prepared plan");
            String[] fields = value.split("/", -1);
            if (fields.length < 3 || fields.length > 5 || !fields[2].matches("[1-8][123][01][01]"))
                throw new IllegalArgumentException("Invalid prepared plan");
            var startup = fields.length == 5 ? PlainStartupSelection.Selection.decode(
                    new String(java.util.Base64.getUrlDecoder().decode(fields[4]), StandardCharsets.US_ASCII)) : null;
            var plan = new Plan(fields[0], fields[1], fields[2].charAt(0) - '0', fields[2].charAt(1) - '0',
                    fields[2].charAt(2) == '1', fields[2].endsWith("1"),
                    fields.length > 3 && !fields[3].isEmpty() ? fields[3] : null, startup);
            if (!plan.encode().equals(value)) throw new IllegalArgumentException("Noncanonical prepared plan");
            return plan;
        }
    }

    record Entry(String title, Kind kind, Stage stage, String attemptToken, String revision, Plan plan) {
        Entry(String title, Kind kind, Stage stage, String token, String revision) {
            this(title, kind, stage, token, revision, null);
        }
        Entry(String title, Kind kind, Stage stage) { this(title, kind, stage, null, null); }
        Entry(String title, Kind kind, Stage stage, String token) { this(title, kind, stage, token, null); }

        Entry {
            if (!title.matches("PCS[A-I][0-9]{5}") || kind == null || stage == null)
                throw new IllegalArgumentException("Invalid recovery hint");
            if (revision != null && (kind != Kind.PREPARED || !PreparedPlay.validVersion(revision)))
                throw new IllegalArgumentException("Invalid recovery edition");
            if (plan != null && (revision == null || stage == Stage.ACTIVE && attemptToken == null))
                throw new IllegalArgumentException("Incomplete prepared journal");
            if (attemptToken != null && (stage != Stage.ACTIVE || !BuildAttempt.validToken(attemptToken)))
                throw new IllegalArgumentException("Invalid recovery attempt");
        }

        String encode() {
            return title + ":" + kind + (revision == null ? "" : "/" + revision) + ":" + stage
                    + (attemptToken == null ? (plan == null ? "" : ":") : ":" + attemptToken)
                    + (plan == null ? "" : ":" + plan.encode());
        }

        static Entry parse(String line) {
            String[] fields = line.split(":", -1);
            if (fields.length < 3 || fields.length > 5) throw new IllegalArgumentException();
            String[] kind = fields[1].split("/", 2);
            var entry = new Entry(fields[0], Kind.valueOf(kind[0]), Stage.valueOf(fields[2]),
                    fields.length >= 4 && !fields[3].isEmpty() ? fields[3] : null,
                    kind.length == 2 ? kind[1] : null, fields.length == 5 ? Plan.parse(fields[4]) : null);
            if (!entry.encode().equals(line)) throw new IllegalArgumentException("Invalid review");
            return entry;
        }

        String interruptedStage(BuildAttempt attempt) {
            if (attempt == null || attemptToken == null || !attemptToken.equals(attempt.token())
                    || attempt.outcome() != BuildAttempt.Outcome.INTERRUPTED || attempt.step() == 0) return "";
            return BuildFeedback.stageName(attempt.step());
        }

        /** Re-select a licensed PKG only under the original pending edition.
         * This is read-only admission to a picker, not permission to install;
         * request.matchesReview and checkpoint verification still bind the
         * actual package/license documents, input bytes and compiler identity. */
        boolean packageTarget(String selectedTitle, String selectedRevision, PreparedPlay.Edition expected,
                              PreparedPlay.Edition current, boolean destinationAbsent, boolean retained,
                              boolean linked, boolean pendingPublication) {
            if (kind != Kind.PREPARED || plan == null || plan.startup() != null
                    || !title.equals(selectedTitle) || !java.util.Objects.equals(revision, selectedRevision)
                    || plan.rebuild() != (expected != null) || retained || linked || pendingPublication) return false;
            if (expected == null) return destinationAbsent && current == null;
            return !destinationAbsent && title.equals(expected.title()) && revision.equals(expected.version())
                    && expected.equals(current);
        }

        boolean completedBy(BuildQueueHistory.Entry result) {
            return attemptToken != null && attemptToken.equals(result.attemptToken())
                    && title.equals(result.id()) && kind.name().equals(result.kind().name());
        }
    }

    private static final int LIMIT = 64;
    private static final int MAX_BYTES = 2 + LIMIT * 1900;
    static Path file(Path directory) { return directory.resolve("build-queue-review-v1"); }
    private final Path file;

    BuildQueueRecovery(Path directory) { file = file(directory); }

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
                var entry = Entry.parse(lines[i]);
                if (result.putIfAbsent(entry.title(), entry) != null) throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException corrupt) { result.clear(); }
        return result;
    }

    List<Entry> entries() throws IOException { return List.copyOf(load().values()); }

    /** Drops only inactive hints already represented by a durable terminal result. */
    List<Entry> reviewEntries(List<BuildQueueHistory.Entry> completed, Predicate<Entry> inactive) throws IOException {
        var records = load();
        var review = new java.util.ArrayList<Entry>();
        boolean changed = false;
        for (var iterator = records.values().iterator(); iterator.hasNext();) {
            Entry entry = iterator.next();
            if (!inactive.test(entry)) continue;
            if (completed.stream().anyMatch(entry::completedBy)) {
                iterator.remove();
                changed = true;
            } else review.add(entry);
        }
        if (changed) write(records);
        return List.copyOf(review);
    }

    void put(Entry entry) throws IOException { putAll(List.of(entry)); }

    void putAll(List<Entry> entries) throws IOException {
        if (entries.isEmpty()) return;
        var records = load();
        for (Entry entry : entries) {
            // A newly queued job belongs at the tail, even if an older reminder used this ID.
            if (entry.stage() == Stage.WAITING) records.remove(entry.title());
            records.put(entry.title(), entry);
        }
        while (records.size() > LIMIT) {
            // A module review is required to recover the executable set. A later stock
            // batch must not silently discard it, even if compilation has not begun.
            Entry discard = null;
            for (Entry row : records.values()) {
                if (row.plan() != null && row.plan().startup() != null) continue;
                if (discard == null || row.stage() == Stage.WAITING) discard = row;
                if (row.stage() == Stage.WAITING) break;
            }
            if (discard == null) throw new IOException("Startup review journal is full.");
            records.remove(discard.title());
        }
        write(records);
    }

    void waitingOrder(List<String> order) throws IOException {
        var records = load();
        var reordered = new LinkedHashMap<String, Entry>();
        for (String id : order) {
            var entry = records.get(id);
            if (entry != null && entry.stage() == Stage.WAITING) reordered.put(id, entry);
        }
        // Leave unrelated reminders and the running attempt in their original positions.
        var iterator = reordered.values().iterator();
        var result = new LinkedHashMap<String, Entry>();
        for (var entry : records.values()) {
            var next = reordered.containsKey(entry.title()) ? iterator.next() : entry;
            result.put(next.title(), next);
        }
        if (!List.copyOf(records.keySet()).equals(List.copyOf(result.keySet()))) write(result);
    }

    void remove(String title) throws IOException {
        var records = load();
        if (records.remove(title) != null) write(records);
    }

    void remove(Entry expected) throws IOException {
        var records = load();
        if (records.remove(expected.title(), expected)) write(records);
    }

    private void write(LinkedHashMap<String, Entry> records) throws IOException {
        var content = new StringBuilder("1\n");
        for (Entry e : records.values()) content.append(e.encode()).append('\n');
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
