package dev.vitanative.library;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class FreeSpaceFilesTest {
    private static final String TITLE = "PCSE00240";
    private static final String OTHER = "PCSE99995";
    private static final String BEFORE = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String NOW = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("vn-free-space-");
        try {
            var previous = new FreeSpaceFiles.Boot(20, 1000, BEFORE);
            var now = new FreeSpaceFiles.Boot(21, 4000, NOW);
            assert !previous.precedes(new FreeSpaceFiles.Boot(21, 10, BEFORE)); // Framework restart.
            assert !previous.precedes(new FreeSpaceFiles.Boot(20, 5000, NOW));  // Invalid count.
            assert !new FreeSpaceFiles.Boot(20, 1000, "-").precedes(new FreeSpaceFiles.Boot(21, 4000, "-"));
            assert new FreeSpaceFiles.Boot(20, 1000, "-").precedes(new FreeSpaceFiles.Boot(21, 50, "-"));

            Path files = Files.createDirectory(root.resolve("files"));
            Path cache = Files.createDirectory(root.resolve("cache"));
            Path game = files.resolve("games/" + TITLE);
            Path stale = put(game.resolve(".build-123/partial.o")).getParent();
            FreeSpaceFiles.markWorkspace(stale, previous);
            Path active = put(game.resolve(".build-567/active.o")).getParent();
            FreeSpaceFiles.markWorkspace(active, now);
            Path legacy = put(game.resolve(".build-890/unknown.o")).getParent();
            Path outside = put(root.resolve("untouched/private.txt"));
            Path malformed = put(game.resolve(".build-901/item")).getParent();
            Files.writeString(malformed.resolve(".vita-native-work-boot-v1"), "20:1000:unknown");
            try {
                Files.createSymbolicLink(stale.resolve("preview-link"), outside.getParent());
                Files.createSymbolicLink(game.resolve(".build-992"), outside.getParent());
            } catch (java.io.IOException | UnsupportedOperationException | SecurityException unavailable) {
                // Android device QA and capable hosts exercise no-follow; unavailable host privilege isn't fatal.
            }
            Path patch = put(files.resolve("patch-artifacts/default/" + OTHER + "/.patch-build-42/tool.tmp")).getParent();
            FreeSpaceFiles.markWorkspace(patch, previous);
            List<Path> protectedFiles = List.of(
                    outside, put(game.resolve("fs/app0/eboot.bin")), put(game.resolve("fs/addcont0/addon")),
                    put(game.resolve("fs/savedata0/save")), put(game.resolve("save-backups/backup.zip")),
                    put(game.resolve("fs/trophy/trophy")), put(game.resolve("modules/libready.so")),
                    put(game.resolve(".update/journal")), put(files.resolve("firmware-3.74.zip")),
                    put(files.resolve("patch-sessions/default/" + OTHER + "/key/fs/savedata0/save")),
                    put(files.resolve("patch-artifacts/default/" + OTHER + "/" + "a".repeat(64) + "/manifest")),
                    put(files.resolve("patch-plans/default/" + OTHER + "/selected.txt")));
            Path gfx = put(cache.resolve("vita-shaders/" + TITLE + "/driver/cache.bin"));
            Path otherGfx = put(cache.resolve("vita-shaders/" + OTHER + "/shader.bin"));
            Path generation = put(cache.resolve("guest-generation/stock-v1.bin"));
            Path object = put(cache.resolve("guest-objects/" + "a".repeat(64) + ".o"));
            Path compilerLock = put(cache.resolve("guest-objects.access.lock"));
            Path compilerPending = put(cache.resolve("guest-objects/.object-active.tmp"));
            var model = new FreeSpaceFiles(files, cache, now);
            var preview = model.catalog();
            assert preview.items().size() == 6 : preview.items();
            assert preview.protectedScratch() == 3 : preview.protectedScratch();
            var muramasa = model.catalog(TITLE);
            assert muramasa.items().size() == 3 && muramasa.protectedScratch() == 3 : muramasa;
            assert muramasa.items().stream().allMatch(item -> TITLE.equals(item.title()));
            assert muramasa.items().stream().anyMatch(item -> item.kind() == FreeSpaceFiles.Kind.GENERATION);
            var other = model.catalog(OTHER);
            assert other.items().size() == 2 && other.protectedScratch() == 0 : other;
            assert other.items().stream().allMatch(item -> OTHER.equals(item.title()));
            assert other.items().stream().anyMatch(item -> item.kind() == FreeSpaceFiles.Kind.PATCH_TEMP);
            assert model.catalog("PCSE99996").items().isEmpty();
            assert model.catalog("PCSE99996").protectedScratch() == 0;
            try {
                model.catalog("../outside");
                throw new AssertionError("An invalid title must not broaden the scope");
            } catch (java.io.IOException expected) {}
            var single = muramasa.items().stream().filter(i -> i.kind() == FreeSpaceFiles.Kind.GRAPHICS)
                    .findFirst().orElseThrow();
            assert model.clear(single) > 0 && !Files.exists(gfx) && Files.exists(otherGfx);
            var pathsStillPresent = model.catalog();
            for (var item : pathsStillPresent.items()) model.clear(item);
            assert !Files.exists(stale) && !Files.exists(patch) && !Files.exists(otherGfx)
                    && !Files.exists(generation) && !Files.exists(object);
            assert Files.exists(active) && Files.exists(legacy) && Files.exists(malformed);
            assert Files.exists(compilerLock) && Files.exists(compilerPending);
            for (Path path : protectedFiles) assert Files.readString(path).equals("fixture") : path;
            try {
                model.clear(new FreeSpaceFiles.Item(FreeSpaceFiles.Kind.STOCK_TEMP, TITLE, "", "../fs", 1));
                throw new AssertionError("Unrecognized path accepted");
            } catch (java.io.IOException expected) {}
            try {
                model.clear(new FreeSpaceFiles.Item(FreeSpaceFiles.Kind.STOCK_TEMP, TITLE, "", ".build-567", 1));
                throw new AssertionError("Current-boot temp accepted");
            } catch (java.io.IOException expected) {}
        } finally {
            try (var walk = Files.walk(root)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("Free Space selection, reclaim boundaries, and protected files passed.");
    }

    private static Path put(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "fixture");
    }
}
