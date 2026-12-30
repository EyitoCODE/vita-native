package dev.vitanative.library;

import android.content.Context;
import android.text.format.Formatter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.TreeSet;

/** On-demand logical sizes. Never traverse arbitrary links inside imported trees. */
final class StorageUsage {
    private final Context context;
    private final Path games, shaders;
    private final VitaNativeStorage storage;
    private int unavailable;

    StorageUsage(Context context) {
        this.context = context;
        games = context.getFilesDir().toPath().resolve("games");
        shaders = context.getCacheDir().toPath().resolve("vita-shaders");
        storage = new VitaNativeStorage(context);
    }

    private long size(Path root) {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return 0;
        long bytes = 0;
        try (var paths = Files.walk(root)) {
            var it = paths.iterator();
            while (it.hasNext()) {
                Path item = it.next();
                var attrs = Files.readAttributes(item, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attrs.isRegularFile()) bytes += attrs.size();
            }
        } catch (IOException | java.io.UncheckedIOException | SecurityException problem) {
            unavailable++;
        }
        return bytes;
    }

    private long mount(String id, String name) {
        Path parent = games.resolve(id).resolve("fs");
        if (Files.isSymbolicLink(games) || Files.isSymbolicLink(games.resolve(id)) || Files.isSymbolicLink(parent)) {
            unavailable++; return 0;
        }
        Path path = parent.resolve(name);
        if (!Files.isSymbolicLink(path)) return size(path);
        try {
            Path direct = storage.gameRoot(id);
            Path target = Files.readSymbolicLink(path);
            if (direct != null && direct.resolve(id).equals(target.getParent())
                    && target.getFileName().toString().matches(name + "(-[a-f0-9-]{36})?")
                    && target.toRealPath().equals(target)) return size(target);
        } catch (IOException | SecurityException ignored) {}
        unavailable++;
        return 0;
    }

    private String format(long bytes) { return Formatter.formatFileSize(context, bytes); }

    String report(String selected) throws IOException {
        return report(selected, new UserProfiles(context).active().id());
    }

    // The details worker captures the initiating profile; never read a newly
    // selected profile's saves just because the previous page is still loading.
    String report(String selected, String user) throws IOException {
        if (user == null || !user.matches("default|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw new IOException("Invalid storage profile.");
        Path preparedObjects = context.getCacheDir().toPath().resolve(FreeSpaceFiles.PREPARED_OBJECTS);
        var titles = new TreeSet<String>();
        if (selected != null) {
            if (!HostedBuild.validTitle(selected)) throw new IOException("Unknown hosted title.");
            titles.add(selected);
        } else {
            for (Path root : new Path[]{games, shaders, preparedObjects}) {
                if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { if (Files.isSymbolicLink(root)) unavailable++; continue; }
                try (var dirs = Files.newDirectoryStream(root)) {
                    for (Path dir : dirs) {
                        String id = dir.getFileName().toString();
                        if (HostedBuild.validTitle(id) && Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
                            titles.add(id);
                    }
                }
            }
        }
        long data = 0, modules = 0, dlc = 0, disabledDlc = 0, saves = 0, backups = 0, cache = 0;
        for (String id : titles) {
            Path game = games.resolve(id);
            if (Files.isSymbolicLink(games) || Files.isSymbolicLink(game)
                    || Files.isSymbolicLink(game.resolve("fs")) || Files.isSymbolicLink(game.resolve("prepared-play"))
                    || Files.isSymbolicLink(game.resolve("prepared-alternate")) || Files.isSymbolicLink(game.resolve("prepared-upgrade"))) {
                unavailable++; continue;
            }
            data += mount(id, "app0");
            dlc += mount(id, GameDataStorage.ENABLED_ADDONS);
            disabledDlc += mount(id, GameDataStorage.DISABLED_ADDONS);
            if (PreparedPlay.ownsSlot(game)) {
                if (!PreparedPlay.validSelector(game)) unavailable++;
                for (Path slot : PreparedPlay.physicalSlots(game)) modules += size(slot);
            } else modules += size(game.resolve("modules"));
            backups += size(game.resolve("default".equals(user) ? "save-backups" : "save-backups-" + user));
            Path userSave = game.resolve("fs/savedata-" + user);
            saves += size("default".equals(user) && Files.notExists(userSave, LinkOption.NOFOLLOW_LINKS)
                    ? game.resolve("fs/savedata0") : userSave);
            if (Files.isSymbolicLink(shaders)) unavailable++;
            else cache += size(shaders.resolve(id));
        }
        long preparedCache = Files.isSymbolicLink(preparedObjects) ? 0
                : size(selected == null ? preparedObjects : preparedObjects.resolve(selected));
        long objects = selected == null ? size(context.getCacheDir().toPath().resolve("guest-objects")) : 0;
        return "Game files     " + format(data) + "\nCompiled builds     " + format(modules)
                + "\nEnabled DLC     " + format(dlc) + "\nDisabled DLC     " + format(disabledDlc)
                + "\nSaves     " + format(saves) + "\nSave backups     " + format(backups)
                + "\n\nShader caches     " + format(cache)
                + (selected == null ? "\nShared compiler cache     " + format(objects) : "")
                + "\nPrepared compiler cache     " + format(preparedCache)
                + "\nRebuildable caches     " + format(cache + objects + preparedCache)
                + "\n\nTotal counted     " + format(data + modules + dlc + disabledDlc + saves + backups + cache + objects + preparedCache)
                + "\n\nHosted files only. Exported copies and standalone apps are excluded."
                + (unavailable == 0 ? "" : "\nSome files were unavailable. Reconnect storage and refresh.");
    }
}
