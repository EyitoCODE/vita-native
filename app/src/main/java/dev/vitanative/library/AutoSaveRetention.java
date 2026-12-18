package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Retention for app-created play backups only. All callers hold the installed title's save lock. */
final class AutoSaveRetention {
    static final int KEEP = 5;
    static final int MIN_DAYS = 30;
    private static final int MAX_SCANNED = 4096;
    private static final long MAX_ARCHIVE = 260L * 1024 * 1024;
    private static final String PREFIX = "Vita Native automatic save snapshot v1: ";
    private static final String TITLE_MARKER = "vita-native-title.txt";

    record Item(String name, long createdMillis, long bytes, FileTime modified, FileTime created, Object key) {}
    record Result(int removed, int skipped, long bytes) {}

    static String marker(String name) {
        return PREFIX + name;
    }

    static List<Item> review(Path backups, String title, Instant now) throws IOException {
        var dated = new ArrayList<Item>();
        for (Candidate candidate : candidates(backups, title)) {
            Item item = inspect(backups, title, candidate);
            if (item != null) dated.add(item);
        }
        if (dated.size() <= KEEP) return List.of();
        dated.sort(Comparator.comparingLong(Item::createdMillis).reversed().thenComparing(Item::name));
        long boundary = dated.get(KEEP - 1).createdMillis();
        long cutoff = now.minus(MIN_DAYS, ChronoUnit.DAYS).toEpochMilli();
        // Keep ties at the retention boundary and anything with conflicting/recent filesystem times.
        return dated.stream().filter(item -> item.createdMillis() < boundary
                        && item.createdMillis() < cutoff && item.modified().toMillis() < cutoff).toList();
    }

    private record Candidate(String name, long createdMillis) {}

    /** Read the newest recognized published archive, without touching the save or the retention lock. */
    static Instant latest(Path backups, String title) throws IOException {
        List<Candidate> candidates = candidates(backups, title);
        candidates.sort(Comparator.comparingLong(Candidate::createdMillis).reversed());
        for (Candidate candidate : candidates) {
            if (inspect(backups, title, candidate) != null) return Instant.ofEpochMilli(candidate.createdMillis());
        }
        return null;
    }

    private static List<Candidate> candidates(Path backups, String title) throws IOException {
        if (!Files.isDirectory(backups, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("The local backup folder is unavailable.");
        var names = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}_"
                + Pattern.quote(title) + "_automatic_v1-([0-9]{13})-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.zip");
        var candidates = new ArrayList<Candidate>();
        int scanned = 0;
        try (var files = Files.newDirectoryStream(backups)) {
            for (Path file : files) {
                if (++scanned > MAX_SCANNED)
                    throw new IOException("Too many local backup entries to review safely. No backups were removed.");
                String name = file.getFileName().toString();
                var parsed = names.matcher(name);
                if (parsed.matches()) candidates.add(new Candidate(name, Long.parseLong(parsed.group(1))));
            }
        } catch (java.nio.file.DirectoryIteratorException unreadable) {
            throw unreadable.getCause();
        }
        return candidates;
    }

    private static Item inspect(Path backups, String title, Candidate candidate) {
        var file = backups.resolve(candidate.name());
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isRegularFile() && attrs.size() > 0 && attrs.size() <= MAX_ARCHIVE
                    && recognized(file, candidate.name(), title))
                return new Item(candidate.name(), candidate.createdMillis(), attrs.size(), attrs.lastModifiedTime(),
                        attrs.creationTime(), attrs.fileKey());
        } catch (IOException unavailable) {
            // Do not report or remove a candidate we cannot identify.
        }
        return null;
    }

    private static boolean recognized(Path file, String name, String title) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            if (!marker(name).equals(zip.getComment()) || zip.size() < 2 || zip.size() > 4097) return false;
            var entry = zip.getEntry(TITLE_MARKER);
            if (entry == null || entry.isDirectory() || entry.getSize() != title.length()) return false;
            try (var input = zip.getInputStream(entry)) {
                return title.equals(new String(StreamReads.read(input, title.length() + 1), StandardCharsets.UTF_8));
            }
        }
    }

    static Result remove(Path backups, String title, Instant now, List<Item> approved) throws IOException {
        var allowed = new HashMap<String, Item>();
        for (Item item : review(backups, title, now)) allowed.put(item.name(), item);
        int removed = 0;
        long bytes = 0;
        var visited = new HashSet<String>();
        for (Item item : approved) {
            if (!item.equals(allowed.get(item.name())) || !visited.add(item.name())) continue;
            try {
                if (Files.deleteIfExists(backups.resolve(item.name()))) {
                    removed++;
                    bytes += item.bytes();
                }
            } catch (IOException unavailable) {
                // Other approved items can still be removed; return the skipped count to the user.
            }
        }
        return new Result(removed, approved.size() - removed, bytes);
    }
}
