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
    private Path direct;
    private int unavailable;

    StorageUsage(Context context) {
        this.context = context;
        games = context.getFilesDir().toPath().resolve("games");
        shaders = context.getCacheDir().toPath().resolve("vita-shaders");
        try {
            direct = GameDataStorage.directRoot(context, new VitaNativeStorage(context).location());
        } catch (IOException | SecurityException disconnected) {
            direct = null;
        }
    }

    private long size(Path root) {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return 0;
        long bytes = 0;
        try (var paths = Files.walk(root)) {
            var it = paths.iterator();
            while (it.hasNext()) {
                Path item = it.next();
                if (Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS)) bytes += Files.size(item);
            }
        } catch (IOException | java.io.UncheckedIOException | SecurityException problem) {
            unavailable++;
        }
        return bytes;
    }

    private long mount(String id, String name) {
        Path path = games.resolve(id).resolve("fs").resolve(name);
        if (!Files.isSymbolicLink(path)) return size(path);
        if (direct != null) {
            Path expected = direct.resolve(id).resolve(name);
            try {
                if (Files.readSymbolicLink(path).equals(expected) && expected.toRealPath().equals(expected))
                    return size(expected);
            } catch (IOException | SecurityException ignored) {}
        }
        unavailable++;
        return 0;
    }

    private String format(long bytes) { return Formatter.formatFileSize(context, bytes); }

    String report(String selected) throws IOException {
        var titles = new TreeSet<String>();
        if (selected != null) {
            if (!HostedBuild.validTitle(selected)) throw new IOException("Unknown hosted title.");
            titles.add(selected);
        } else {
            for (Path root : new Path[]{games, shaders}) {
                if (!Files.isDirectory(root)) continue;
                try (var dirs = Files.newDirectoryStream(root)) {
                    for (Path dir : dirs) {
                        String id = dir.getFileName().toString();
                        if (HostedBuild.validTitle(id) && Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
                            titles.add(id);
                    }
                }
            }
        }
        long data = 0, modules = 0, dlc = 0, saves = 0, backups = 0, cache = 0;
        for (String id : titles) {
            Path game = games.resolve(id);
            data += mount(id, "app0");
            dlc += mount(id, "addcont0");
            modules += size(game.resolve("modules"));
            backups += size(game.resolve("save-backups"));
            saves += size(game.resolve("fs/savedata0"));
            cache += size(shaders.resolve(id));
        }
        long objects = selected == null ? size(context.getCacheDir().toPath().resolve("guest-objects")) : 0;
        return "Game files     " + format(data) + "\nCompiled builds     " + format(modules)
                + "\nDLC     " + format(dlc) + "\nSaves     " + format(saves) + "\nSave backups     " + format(backups)
                + "\n\nShader caches     " + format(cache)
                + (selected == null ? "\nShared compiler cache     " + format(objects) : "")
                + "\nRebuildable caches     " + format(cache + objects)
                + "\n\nTotal counted     " + format(data + modules + dlc + saves + backups + cache + objects)
                + "\n\nHosted files only. Exported copies and standalone apps are excluded."
                + (unavailable == 0 ? "" : "\nSome files were unavailable. Reconnect storage and refresh.");
    }
}
