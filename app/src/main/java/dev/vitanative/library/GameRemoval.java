package dev.vitanative.library;

import android.content.Context;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Selective, symlink-safe per-game removal with size estimation (Decision 31). */
final class GameRemoval {
    enum Category {
        COMPILED_BUILD("Active compiled build", false),
        RETAINED_BUILD("Retained local rollback build", false),
        UNVERIFIED_ROLLBACK("Rollback copy (protected until the active build shows a game frame)", false),
        ORIGINAL_FILES("Original game files", false),
        DLC("DLC (enabled and disabled)", false),
        SHADER_CACHE("Shader cache", false),
        BUILD_CACHE("Compilation cache", false),
        PATCHES("Patches", false),
        SETTINGS("Quick-menu settings · this profile", false),
        SAVES("Current saves · this profile", false),
        BACKUPS("Save backups · this profile", false),
        TROPHIES("Trophies · this profile", false);

        final String label;
        final boolean defaultChecked;

        Category(String label, boolean defaultChecked) {
            this.label = label;
            this.defaultChecked = defaultChecked;
        }
    }

    record Item(Category category, long bytes, List<Path> targets, String fingerprint, String detail) {
        Item(Category category, long bytes, List<Path> targets) {
            this(category, bytes, List.copyOf(targets), identity(category, targets), "");
        }

        Item(Category category, long bytes, List<Path> targets, String fingerprint) {
            this(category, bytes, List.copyOf(targets), fingerprint, "");
        }

        String displayLabel() { return detail.isEmpty() ? category.label : category.label + "\n" + detail; }
        Item withEdition(PreparedPlay.Edition edition) {
            String text = edition == null ? "No recorded prepared edition" :
                    "Game v" + edition.version() + " · app updated "
                    + java.time.Instant.ofEpochMilli(edition.packageUpdated()).toString()
                    + " · runtime " + (edition.compatibility() == null ? "legacy" : edition.compatibility().substring(0, 12));
            if (category == Category.RETAINED_BUILD && fingerprint != null)
                text += "\nLocal slot ID " + fingerprint.substring(0, 12);
            if (category == Category.RETAINED_BUILD || category == Category.UNVERIFIED_ROLLBACK)
                text += "\nExternal backup not verified";
            return new Item(category, bytes, targets, fingerprint, text);
        }

        private static String identity(Category category, List<Path> targets) {
            if (category != Category.SAVES && category != Category.BACKUPS && category != Category.TROPHIES
                    && category != Category.RETAINED_BUILD) return "";
            if (targets.isEmpty() || category != Category.RETAINED_BUILD && targets.size() != 1) return null;
            try {
                var hashes = new ArrayList<String>();
                for (Path target : targets) hashes.add(java.util.Base64.getEncoder().encodeToString(
                        PreparedDataMatch.fingerprint(target, GameRemoval::checkInterrupted)));
                return String.join("|", hashes);
            } catch (IOException | SecurityException unavailable) {
                return null;
            }
        }

        boolean selectable() { return fingerprint != null && category != Category.UNVERIFIED_ROLLBACK; }
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Removal review interrupted.");
    }

    private static boolean activeIntact(Context context, String title, Path game) {
        if (!PreparedPlay.frameSeen(game) || new HostedBuild(context, title).exactPreparedEdition() == null) return false;
        try {
            PreparedPlay.verifyActiveForCleanup(game, title, GameRemoval::checkInterrupted);
            return true;
        } catch (IOException | SecurityException damaged) { return false; }
    }
    record Result(int removedItems, long freedBytes, int skippedLinks) {}

    private GameRemoval() {}

    record Review(List<Item> items, boolean protectedData) {}

    static Review review(Context context, String titleId, String profileId) {
        var items = inspect(context, titleId, profileId);
        return new Review(items, HostedBuild.validTitle(titleId)
                && PreparedPlay.needsInstalledData(context.getFilesDir().toPath().resolve("games").resolve(titleId)));
    }

    static List<Item> inspect(Context context, String titleId, String profileId) {
        if (!HostedBuild.validTitle(titleId)) return List.of();
        Path files = context.getFilesDir().toPath();
        Path game = files.resolve("games").resolve(titleId);
        Path shaders = context.getCacheDir().toPath().resolve("vita-shaders").resolve(titleId);
        String user = new HostedSaves(context.getFilesDir(), titleId,
                profileId == null ? new UserProfiles(context).active().id() : profileId).profileId();
        String suffix = "default".equals(user) ? "" : "-" + user;

        Path cache = context.getCacheDir().toPath();
        List<Item> items = new ArrayList<>();
        if (PreparedPlay.ownsSlot(game) && !PreparedPlay.validSelector(game)) {
            // Pending/corrupt selection: no compiled removal from an ambiguous active path.
            var slots = PreparedPlay.physicalSlots(game);
            addRetained(files, items, Category.UNVERIFIED_ROLLBACK, game, titleId, slots);
        } else {
            addBuild(files, items, Category.COMPILED_BUILD, PreparedPlay.recordedEdition(game, titleId),
                    PreparedPlay.ownsSlot(game) ? PreparedPlay.modules(game) : game.resolve("modules"));
            if (PreparedPlay.ownsSlot(game)) {
                var slots = PreparedPlay.retainedSlots(game);
                if (!slots.isEmpty()) addRetained(files, items,
                        activeIntact(context, titleId, game) ? Category.RETAINED_BUILD : Category.UNVERIFIED_ROLLBACK,
                        game, titleId, slots);
            }
        }
        // This local tree can be the only data for both slots. Even a rebuild must
        // compare it with the source before publishing replacement code.
        if (!PreparedPlay.needsInstalledData(game))
            add(files, items, Category.ORIGINAL_FILES, game.resolve("fs/app0"));
        // .update is the transaction journal. Only GameUpdate recovery may retire it.
        add(files, items, Category.DLC, game.resolve("fs").resolve(GameDataStorage.ENABLED_ADDONS),
                game.resolve("fs").resolve(GameDataStorage.DISABLED_ADDONS));
        add(cache, items, Category.SHADER_CACHE, shaders);
        add(files, items, Category.BUILD_CACHE, game.resolve(".build-cache"));
        add(files, items, Category.PATCHES, files.resolve("patch-plans").resolve(user).resolve(titleId));
        Path settings = "default".equals(user)
                ? game.resolve("settings.ini")
                : files.resolve("nativ-menu").resolve(user).resolve(titleId + ".ini");
        add(files, items, Category.SETTINGS, settings);
        add(files, items, Category.SAVES, game.resolve("fs/savedata-" + user));
        add(files, items, Category.BACKUPS, game.resolve("save-backups" + suffix));
        add(files, items, Category.TROPHIES, game.resolve("fs").resolve(TrophyProgress.folder(user)));
        return items;
    }

    static Result remove(Context context, String titleId, String profileId,
                         List<Item> reviewed, Set<Category> selected)
            throws IOException {
        if (!HostedBuild.validTitle(titleId)) throw new IOException("Invalid title ID.");
        if (AndroidBuildService.building(titleId) || AndroidBuildService.queued(titleId)) {
            throw new IOException("Cannot remove files while " + titleId + " is building or queued.");
        }
        var saves = new HostedSaves(context.getFilesDir(), titleId, profileId);
        Path files = context.getFilesDir().toPath();
        if (!localPath(files, files.resolve("games").resolve(titleId).resolve("save.lock")))
            throw new IOException("Linked game storage cannot be removed here.");
        try (var lock = saves.openRemovalSession()) {
            if (!new UserProfiles(context).active().id().equals(profileId)
                    || AndroidBuildService.building(titleId) || AndroidBuildService.queued(titleId))
                throw new IOException("The profile or build changed. Review removal again.");
            var current = inspect(context, titleId, profileId);
            verifyReview(reviewed, current, selected);
            return removeSelected(files, context.getCacheDir().toPath(), current, selected);
        }
    }

    static void verifyReview(List<Item> reviewed, List<Item> current, Set<Category> selected) throws IOException {
        if (selected.contains(Category.UNVERIFIED_ROLLBACK))
            throw new IOException("The rollback copy requires a working active build with a confirmed game frame.");
        if (selected.contains(Category.ORIGINAL_FILES)) {
            for (var item : current) {
                if ((item.category() == Category.COMPILED_BUILD || item.category() == Category.RETAINED_BUILD
                        || item.category() == Category.UNVERIFIED_ROLLBACK) && !selected.contains(item.category()))
                    throw new IOException("Installed game files may still be needed by a compiled build. Keep the files or remove the builds too.");
            }
        }
        for (Category category : selected) {
            var item = current.stream().filter(i -> i.category() == category).findFirst().orElse(null);
            if (item == null || !item.selectable() || !reviewed.contains(item))
                throw new IOException("Game storage changed. Review removal again.");
        }
    }

    static boolean localPath(Path root, Path path) {
        if (!path.startsWith(root) || path.equals(root) || !path.normalize().equals(path)) return false;
        for (Path p = path; !p.equals(root); p = p.getParent())
            if (Files.isSymbolicLink(p)) return false;
        return !Files.isSymbolicLink(root);
    }

    private static Result removeSelected(Path files, Path cache, List<Item> current, Set<Category> selected) throws IOException {
        int removed = 0;
        long freed = 0;
        int skipped = 0;
        for (Item item : current) {
            if (!selected.contains(item.category())) continue;
            for (Path target : item.targets()) {
                if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!localPath(item.category() == Category.SHADER_CACHE ? cache : files, target)) {
                    // Never follow symlinks into external user storage.
                    skipped++;
                    continue;
                }
                freed += deleteTree(target);
                removed++;
            }
        }
        return new Result(removed, freed, skipped);
    }

    private static void addRetained(Path root, List<Item> out, Category category, Path game, String title, List<Path> slots) {
        if (slots.isEmpty()) return;
        // A linked/unreadable/unknown retained tree stays protected, never omitted
        // from a selectable review which purports to cover both old copies.
        boolean known = slots.stream().allMatch(p -> localPath(root, p) && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                && PreparedPlay.recordedSlot(game, title, p) != null);
        if (!known) category = Category.UNVERIFIED_ROLLBACK;
        long bytes = 0;
        for (Path p : slots) if (localPath(root, p)) bytes += size(p);
        Item item = new Item(category, bytes, List.copyOf(slots));
        StringBuilder label = new StringBuilder(slots.size() == 1 ? "Retained local copy" : slots.size() + " protected local copies (reviewed together)");
        String[] ids = category == Category.RETAINED_BUILD && item.fingerprint() != null ? item.fingerprint().split("\\|", -1) : new String[0];
        for (int i = 0; i < slots.size(); i++) {
            Path path = slots.get(i); {
                PreparedPlay.Edition e = PreparedPlay.recordedSlot(game, title, path);
                label.append("\n").append(path.getFileName()).append(" · ").append(localPath(root, path) ? size(path) : 0).append(" bytes");
                if (e != null) label.append(" · Game v").append(e.version()).append(" · app updated ")
                        .append(java.time.Instant.ofEpochMilli(e.packageUpdated())).append(" · runtime ")
                        .append(e.compatibility() == null ? "legacy" : e.compatibility().substring(0, 12));
                else label.append(" · Unavailable metadata");
                if (ids.length == slots.size()) label.append("\nLocal slot ID ").append(ids[i].substring(0, 12));
            }
        }
        label.append("\nExternal backup not verified");
        out.add(new Item(category, bytes, item.targets(), item.fingerprint(), label.toString()));
    }

    private static void addBuild(Path root, List<Item> out, Category category,
                                 PreparedPlay.Edition edition, Path path) {
        int before = out.size();
        add(root, out, category, path);
        if (out.size() != before) out.set(before, out.get(before).withEdition(edition));
    }

    private static void add(Path root, List<Item> out, Category category, Path... paths) {
        List<Path> existing = new ArrayList<>();
        long total = 0;
        for (Path p : paths) {
            if (!localPath(root, p) || Files.notExists(p, LinkOption.NOFOLLOW_LINKS)) continue;
            existing.add(p);
            total += size(p);
        }
        if (!existing.isEmpty()) out.add(new Item(category, total, existing));
    }

    private static long size(Path root) {
        long[] bytes = {0};
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return attrs.isSymbolicLink() ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile() && !attrs.isSymbolicLink()) bytes[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | SecurityException ignored) {}
        return bytes[0];
    }

    private static long deleteTree(Path root) throws IOException {
        long[] freed = {0};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return attrs.isSymbolicLink() ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isSymbolicLink()) return FileVisitResult.CONTINUE;
                if (attrs.isRegularFile()) freed[0] += attrs.size();
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (exc != null) throw exc;
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
        return freed[0];
    }
}
