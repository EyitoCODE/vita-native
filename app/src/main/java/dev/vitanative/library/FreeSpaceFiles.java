package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

/** Scope is derived from app-owned roots and exact names, never from a UI-provided path. */
final class FreeSpaceFiles {
    static final String GENERATION_TITLE = "PCSE00240";
    static final String PREPARED_OBJECTS = "prepared-objects-v1";
    static final String OBJECT_LOCK = "guest-objects.access.lock";
    static final String BOOT_FILE = ".vita-native-work-boot-v1";
    private static final LinkOption[] NOFOLLOW = { LinkOption.NOFOLLOW_LINKS };
    private static final Pattern TITLE = Pattern.compile("PCS[A-I][0-9]{5}");
    private static final Pattern PROFILE = Pattern.compile("[a-z0-9-]{1,64}");
    private static final Pattern STOCK = Pattern.compile("\\.build-[0-9]{1,20}");
    private static final Pattern PATCH = Pattern.compile("\\.patch-build-[0-9]{1,20}");
    private static final Pattern PREPARED = Pattern.compile("\\.prepared-build-(PCS[A-I][0-9]{5})-[0-9]{1,20}");
    private static final Pattern OBJECT = Pattern.compile("[a-f0-9]{64}\\.o");
    private static final Pattern GENERATION = Pattern.compile("stock-v1\\.(?:bin|pending)");
    private static final int LIMIT = 100_000;
    private static final int DIRECT_LIMIT = 4096;

    enum Kind { STOCK_TEMP, PATCH_TEMP, PREPARED_TEMP, GRAPHICS, GENERATION, COMPILER }
    record Item(Kind kind, String title, String profile, String name, long bytes) {}
    record Catalog(List<Item> items, int protectedScratch, int unavailable) {
        long bytes() { return items.stream().mapToLong(Item::bytes).sum(); }
    }
    private record Tree(List<Path> deletionOrder, long bytes) {}

    private final Path files, cache;
    private final Boot boot;
    record Boot(int count, long elapsed, String id) {
        boolean valid() { return count > 0 && elapsed > 0 && (id.equals("-") || id.matches("[a-f0-9-]{36}")); }
        boolean precedes(Boot now) {
            if (!valid() || !now.valid() || count >= now.count) return false;
            // Settings can count framework restarts. Require an independent kernel reboot signal.
            return !id.equals("-") && !now.id.equals("-") ? !id.equals(now.id) : elapsed > now.elapsed;
        }
    }

    FreeSpaceFiles(Path files, Path cache, Boot boot) throws IOException {
        this.files = files.toRealPath();
        this.cache = cache.toRealPath();
        this.boot = boot;
    }

    /** Best-effort ownership evidence only; missing markers must never make a workspace eligible. */
    static void markWorkspace(Path work, Boot boot) throws IOException {
        if (!boot.valid() || !Files.isDirectory(work, NOFOLLOW)
                || !(STOCK.matcher(name(work)).matches() || PATCH.matcher(name(work)).matches()
                        || PREPARED.matcher(name(work)).matches())) return;
        Files.write(work.resolve(BOOT_FILE), (boot.count() + ":" + boot.elapsed() + ":" + boot.id()).getBytes(StandardCharsets.US_ASCII),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    Catalog catalog() throws IOException { return catalog(null); }

    Catalog catalog(String selectedTitle) throws IOException {
        if (selectedTitle != null) checked(selectedTitle, TITLE);
        var items = new ArrayList<Item>();
        var status = new int[2];
        for (Path work : directories(files, PREPARED)) {
            String title = preparedOwner(name(work));
            if (selectedTitle != null && !selectedTitle.equals(title)) continue;
            if (!oldWorkspace(work)) status[0]++;
            else add(items, status, Kind.PREPARED_TEMP, title, "", name(work), work, null);
        }
        var stock = dir(files, "games");
        for (Path title : titleDirectories(stock, selectedTitle)) {
            collectWork(items, status, title, Kind.STOCK_TEMP, name(title), "", STOCK);
        }
        var patch = dir(files, "patch-artifacts");
        for (Path profile : directories(patch, PROFILE)) {
            for (Path title : titleDirectories(profile, selectedTitle)) {
                collectWork(items, status, title, Kind.PATCH_TEMP, name(title), name(profile), PATCH);
            }
        }
        for (Path title : titleDirectories(dir(cache, "vita-shaders"), selectedTitle)) {
            add(items, status, Kind.GRAPHICS, name(title), "", "", title, null);
        }
        if (selectedTitle == null || GENERATION_TITLE.equals(selectedTitle))
            add(items, status, Kind.GENERATION, GENERATION_TITLE, "", "", dir(cache, "guest-generation"), GENERATION);
        for (Path title : titleDirectories(dir(cache, PREPARED_OBJECTS), selectedTitle))
            add(items, status, Kind.COMPILER, name(title), "", "", title, OBJECT);
        if (selectedTitle == null)
            add(items, status, Kind.COMPILER, "", "", "", dir(cache, "guest-objects"), OBJECT);
        items.sort(Comparator.comparing(Item::title).thenComparing(Item::kind)
                .thenComparing(Item::profile).thenComparing(Item::name));
        return new Catalog(List.copyOf(items), status[0], status[1]);
    }

    private static String preparedOwner(String name) throws IOException {
        var match = PREPARED.matcher(name);
        if (!match.matches()) throw new IOException("Invalid prepared workspace.");
        return match.group(1);
    }

    private void collectWork(List<Item> out, int[] status, Path root, Kind kind, String title,
                             String profile, Pattern pattern) throws IOException {
        for (Path work : directories(root, pattern)) {
            if (!oldWorkspace(work)) status[0]++;
            else add(out, status, kind, title, profile, name(work), work, null);
        }
    }

    private boolean oldWorkspace(Path p) {
        if (!boot.valid()) return false;
        try {
            Path marker = p.resolve(BOOT_FILE);
            if (!Files.isRegularFile(marker, NOFOLLOW) || Files.size(marker) > 84) return false;
            try (var input = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
                String value = new String(StreamReads.read(input, 85), StandardCharsets.US_ASCII);
                String[] parts = value.split(":", -1);
                if (parts.length != 3 || !parts[0].matches("[0-9]{1,10}")
                        || !parts[1].matches("[0-9]{1,18}")) return false;
                return new Boot(Integer.parseInt(parts[0]), Long.parseLong(parts[1]), parts[2]).precedes(boot);
            }
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    private static void add(List<Item> items, int[] status, Kind kind, String title, String profile,
                            String name, Path root, Pattern only) {
        if (root == null) return;
        try {
            long bytes = tree(root, only).bytes();
            if (bytes > 0 && items.size() < DIRECT_LIMIT) items.add(new Item(kind, title, profile, name, bytes));
            else if (bytes > 0) status[1]++;
        } catch (IOException | SecurityException unmeasurable) {
            status[1]++;
        }
    }

    /** Caller holds the renderer, title, or compiler lock as appropriate. Re-check eligibility now. */
    long clear(Item item) throws IOException {
        Path path;
        Pattern filesOnly = null;
        switch (item.kind()) {
            case GRAPHICS -> path = dir(cache, "vita-shaders", checked(item.title(), TITLE));
            case GENERATION -> {
                if (!GENERATION_TITLE.equals(item.title())) throw new IOException("Unknown cache owner.");
                path = dir(cache, "guest-generation");
                filesOnly = GENERATION;
            }
            case COMPILER -> {
                path = item.title().isEmpty() ? dir(cache, "guest-objects")
                        : dir(cache, PREPARED_OBJECTS, checked(item.title(), TITLE));
                filesOnly = OBJECT;
            }
            case PREPARED_TEMP -> {
                if (!preparedOwner(item.name()).equals(item.title()) || !item.profile().isEmpty())
                    throw new IOException("Prepared workspace owner changed.");
                path = dir(files, item.name());
                if (path != null && !oldWorkspace(path)) throw new IOException("Protected prepared workspace.");
            }
            case STOCK_TEMP, PATCH_TEMP -> {
                String title = checked(item.title(), TITLE);
                path = item.kind() == Kind.STOCK_TEMP
                        ? dir(files, "games", title, checked(item.name(), STOCK))
                        : dir(files, "patch-artifacts", checked(item.profile(), PROFILE), title, checked(item.name(), PATCH));
                if (path != null && !oldWorkspace(path)) throw new IOException("The build workspace is not safe to remove.");
            }
            default -> throw new IOException("Unsupported Free Space item.");
        }
        if (path == null) return 0;
        return clearTree(path, filesOnly);
    }

    static long clearGraphics(Path path) throws IOException {
        if (Files.notExists(path, NOFOLLOW)) return 0;
        if (!Files.isDirectory(path, NOFOLLOW)) throw new IOException("Unexpected graphics cache directory.");
        return clearTree(path, null);
    }

    private static long clearTree(Path path, Pattern only) throws IOException {
        Tree plan = tree(path, only);
        // Keep workspace ownership evidence until every other child is gone.
        Path marker = path.resolve(BOOT_FILE);
        for (Path entry : plan.deletionOrder()) {
            if (entry.equals(marker)) continue;
            if (entry.equals(path) && plan.deletionOrder().contains(marker)) Files.deleteIfExists(marker);
            Files.deleteIfExists(entry);
        }
        return plan.bytes();
    }

    private static Tree tree(Path path, Pattern only) throws IOException {
        long[] bytes = {0};
        var order = new ArrayList<Path>();
        if (!Files.isDirectory(path, NOFOLLOW)) throw new IOException("Storage item is unavailable.");
        if (only != null) {
            try (var list = Files.newDirectoryStream(path)) {
                int seen = 0;
                for (Path child : list) {
                    if (++seen > LIMIT) throw new IOException("Cache listing exceeds the safety limit.");
                    if (!only.matcher(name(child)).matches() || !Files.isRegularFile(child, NOFOLLOW)) continue;
                    bytes[0] += Files.readAttributes(child, BasicFileAttributes.class, NOFOLLOW).size();
                    order.add(child);
                }
            }
        } else {
            Files.walkFileTree(path, EnumSet.noneOf(java.nio.file.FileVisitOption.class), 64,
                    new SimpleFileVisitor<Path>() {
                        private int seen;
                        private void count() throws IOException {
                            if (++seen > LIMIT) throw new IOException("Storage item exceeds the safety limit.");
                        }
                        @Override public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attrs)
                                throws IOException { count(); return FileVisitResult.CONTINUE; }
                        @Override public FileVisitResult postVisitDirectory(Path folder, IOException e) throws IOException {
                            if (e != null) throw e;
                            order.add(folder);
                            return FileVisitResult.CONTINUE;
                        }
                        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                            count();
                            if (!attrs.isRegularFile() && !attrs.isSymbolicLink())
                                throw new IOException("Unexpected file type or folder depth.");
                            if (attrs.isRegularFile()) bytes[0] += attrs.size();
                            // A symlink inside an owned workspace is unlinked, never traversed.
                            order.add(file);
                            return FileVisitResult.CONTINUE;
                        }
                    });
        }
        return new Tree(order, bytes[0]);
    }

    private static List<Path> titleDirectories(Path root, String selectedTitle) throws IOException {
        if (selectedTitle == null) return directories(root, TITLE);
        if (root == null) return List.of();
        Path title = dir(root, selectedTitle);
        return title == null ? List.of() : List.of(title);
    }

    private static List<Path> directories(Path root, Pattern pattern) throws IOException {
        var result = new ArrayList<Path>();
        if (root == null) return result;
        try (var list = Files.newDirectoryStream(root)) {
            int seen = 0;
            for (Path child : list) {
                if (++seen > DIRECT_LIMIT) throw new IOException("Storage folder exceeds the safety limit.");
                if (pattern.matcher(name(child)).matches() && Files.isDirectory(child, NOFOLLOW)) result.add(child);
            }
        }
        return result;
    }

    private static Path dir(Path root, String... parts) {
        for (String part : parts) {
            root = root.resolve(part);
            if (!Files.isDirectory(root, NOFOLLOW)) return null;
        }
        return root;
    }

    private static String name(Path path) { return path.getFileName().toString(); }

    private static String checked(String value, Pattern pattern) throws IOException {
        if (!pattern.matcher(value).matches()) throw new IOException("Invalid Free Space item.");
        return value;
    }
}
