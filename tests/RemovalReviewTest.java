package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

/** Synthetic temp paths only; retained-only deletion is tested on a disposable fixture. */
public final class RemovalReviewTest {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("vn-removal-");
        try {
            String title = "PCSE99999";
            var game = Files.createDirectories(root.resolve("games").resolve(title));
            var fs = Files.createDirectory(game.resolve("fs"));
            var path = Files.createDirectory(fs.resolve("savedata-default"));
            var saves = new HostedSaves(root.toFile(), title);
            var save = Files.write(path.resolve("progress"), new byte[]{1});
            var item = new GameRemoval.Item(GameRemoval.Category.SAVES, 1, List.of(path));
            var selected = Set.of(item.category());
            GameRemoval.verifyReview(List.of(item), List.of(item), selected);
            if (!item.selectable() || GameRemoval.Category.BACKUPS.defaultChecked
                    || item.category().defaultChecked) throw new AssertionError("Unsafe save selection");
            Files.write(save, new byte[]{2});
            try {
                GameRemoval.verifyReview(List.of(item), List.of(new GameRemoval.Item(item.category(), 1, List.of(path))), selected);
                throw new AssertionError("Accepted a different save of identical size");
            } catch (IOException expected) {}
            var backups = Files.createDirectory(game.resolve("save-backups"));
            var backup = new GameRemoval.Item(GameRemoval.Category.BACKUPS, 0, List.of(backups));
            GameRemoval.verifyReview(List.of(backup), List.of(backup), Set.of(backup.category()));
            var data = new GameRemoval.Item(GameRemoval.Category.ORIGINAL_FILES, 10, List.of(fs.resolve("app0")));
            for (var category : List.of(GameRemoval.Category.COMPILED_BUILD, GameRemoval.Category.RETAINED_BUILD,
                    GameRemoval.Category.UNVERIFIED_ROLLBACK)) {
                var slot = Files.createDirectories(game.resolve("modules"));
                var code = new GameRemoval.Item(category, 7, List.of(slot));
                var both = List.of(code, data);
                if (category == GameRemoval.Category.UNVERIFIED_ROLLBACK) {
                    for (var choice : List.of(Set.of(category), Set.of(category, data.category()))) {
                        try {
                            GameRemoval.verifyReview(both, both, choice);
                            throw new AssertionError("Removed rollback before a confirmed guest frame");
                        } catch (IOException expected) {}
                    }
                } else GameRemoval.verifyReview(both, both, Set.of(category, data.category()));
                try {
                    GameRemoval.verifyReview(both, both, Set.of(data.category()));
                    throw new AssertionError("Allowed removal under a dependent build");
                } catch (IOException expected) {}
            }
            Files.createFile(Files.createDirectory(PreparedPlay.slot(game, false)).resolve("requires-app0"));
            if (!PreparedPlay.needsInstalledData(game)) throw new AssertionError("Active game data exposed");
            try {
                GameRemoval.verifyReview(List.of(data), List.of(), Set.of(data.category()));
                throw new AssertionError("Stale original-file selection accepted");
            } catch (IOException expected) {}
            for (var changed : List.of(new GameRemoval.Item(item.category(), 2, item.targets()),
                    new GameRemoval.Item(item.category(), 1, List.of(fs)))) {
                try {
                    GameRemoval.verifyReview(List.of(item), List.of(changed), selected);
                    throw new AssertionError("Stale selection accepted");
                } catch (IOException expected) {}
            }
            var retained = Files.createDirectories(game.resolve("prepared-alternate/modules"));
            var bytes = Files.write(retained.resolve("compiled"), new byte[]{1,2,3});
            var edition = new PreparedPlay.Edition(title, "01.02", 1700000000000L, "a".repeat(64));
            var old = new GameRemoval.Item(GameRemoval.Category.RETAINED_BUILD, 3, List.of(retained.getParent())).withEdition(edition);
            if (!old.selectable() || !old.displayLabel().contains("01.02") ||
                    !old.displayLabel().contains("External backup not verified") ||
                    !old.displayLabel().contains("aaaaaaaaaaaa") || old.fingerprint().isEmpty())
                throw new AssertionError("Retained identity not displayed");
            GameRemoval.verifyReview(List.of(old), List.of(old), Set.of(old.category()));
            Files.write(bytes, new byte[]{3,2,1});
            var changedRetained = new GameRemoval.Item(old.category(), 3, old.targets()).withEdition(edition);
            try {
                GameRemoval.verifyReview(List.of(old), List.of(changedRetained), Set.of(old.category()));
                throw new AssertionError("Accepted same-size changed retained build");
            } catch (IOException expected) {}
            if (!System.getProperty("os.name").startsWith("Windows")) {
                Files.createSymbolicLink(retained.resolve("linked"), path);
                var linkedRetained = new GameRemoval.Item(old.category(), 3, old.targets()).withEdition(edition);
                if (linkedRetained.selectable()) throw new AssertionError("Linked retained content accepted");
            }
            Files.deleteIfExists(retained.resolve("linked")); // synthetic link only, never followed
            var reviewedRetained = new GameRemoval.Item(old.category(), 3, old.targets()).withEdition(edition);
            var activeFile = Files.write(Files.createDirectories(game.resolve("prepared-play/modules")).resolve("active"), new byte[]{4});
            var originalFile = Files.write(Files.createDirectories(fs.resolve("app0")).resolve("original"), new byte[]{5});
            var dlcFile = Files.write(Files.createDirectories(fs.resolve("addcont")).resolve("dlc"), new byte[]{6});
            var settingsFile = Files.write(game.resolve("settings.ini"), new byte[]{7});
            var activeItem = new GameRemoval.Item(GameRemoval.Category.COMPILED_BUILD, 1, List.of(activeFile.getParent()));
            var originalItem = new GameRemoval.Item(GameRemoval.Category.ORIGINAL_FILES, 1, List.of(originalFile.getParent()));
            var dlcItem = new GameRemoval.Item(GameRemoval.Category.DLC, 1, List.of(dlcFile.getParent()));
            var settingsItem = new GameRemoval.Item(GameRemoval.Category.SETTINGS, 1, List.of(settingsFile));
            var all = List.of(activeItem, reviewedRetained, originalItem, dlcItem, settingsItem, item, backup);
            var onlyRetained = Set.of(reviewedRetained.category());
            GameRemoval.verifyReview(all, all, onlyRetained);
            var remove = GameRemoval.class.getDeclaredMethod("removeSelected", java.nio.file.Path.class,
                    java.nio.file.Path.class, List.class, Set.class);
            remove.setAccessible(true);
            var result = (GameRemoval.Result)remove.invoke(null, root, root, all, onlyRetained);
            if (result.removedItems() != 1 || result.freedBytes() != 3 || Files.exists(retained.getParent()))
                throw new AssertionError("Retained-only removal did not remove exact slot");
            for (var kept : List.of(activeFile, originalFile, dlcFile, settingsFile, save, backups))
                if (!Files.exists(kept)) throw new AssertionError("Retained-only removal affected " + kept);
            if (!GameRemoval.localPath(root, path) || GameRemoval.localPath(root, root)
                    || GameRemoval.localPath(root, root.resolve("../outside"))) throw new AssertionError();
            if (!System.getProperty("os.name").startsWith("Windows")) {
                var link = Files.createSymbolicLink(fs.resolve("link"), path);
                if (GameRemoval.localPath(root, link.resolve("file"))) throw new AssertionError("Linked ancestor");
            }
            try (var session = saves.openSession()) {
                try (var ignored = saves.openRemovalSession()) {
                    throw new AssertionError("Busy title accepted");
                } catch (IOException expected) {}
            }
            var journal = Files.createDirectory(game.resolve(".update"));
            try (var ignored = saves.openRemovalSession()) {
                throw new AssertionError("Unfinished recovery accepted");
            } catch (IOException expected) {}
            if (!Files.isDirectory(journal)) throw new AssertionError("Journal lost");
            System.out.println("Removal review, path and recovery safeguards passed.");
        } finally {
            HostedBuild.remove(root);
        }
    }
}
