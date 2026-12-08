package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

final class HostedBuild {
    static final String TITLE = "PCSE00240";
    static final String MODULE = "libvitanative_muramasa.so";
    static final List<String> IMAGES = List.of("game.img", "libc.img", "libfios2.img", "libgpu_es4.img", "libgxm_es4.img");

    final Path root;
    final Path fs;
    final Path modules;
    private final Context context;
    private final String dataId;
    private final long dataLimit;
    private final boolean hasBuilder;

    HostedBuild(Context context) {
        this.context = context;
        root = context.getFilesDir().toPath().resolve("games").resolve(TITLE);
        fs = root.resolve("fs");
        modules = root.resolve("modules");
        boolean registered;
        try {
            context.getPackageManager().getActivityInfo(intent().getComponent(), 0);
            registered = true;
        } catch (PackageManager.NameNotFoundException absent) {
            registered = false;
        }
        hasBuilder = registered;
        String id = "";
        long limit = 0;
        try (var stream = context.getAssets().open("nativ/data.txt")) {
            Properties info = new Properties();
            info.load(stream);
            id = info.getProperty("id", "");
            limit = Long.parseLong(info.getProperty("bytes", "0"));
        } catch (IOException | NumberFormatException ignored) {
            // This launcher variant does not include hosted game data.
        }
        dataId = id;
        dataLimit = limit;
    }

    Intent intent() {
        return new Intent(context, AndroidBuildActivity.class);
    }

    boolean canBuild() {
        return hasBuilder && !dataId.isEmpty() && dataLimit > 0;
    }

    boolean hasData() {
        if (dataId.isEmpty() || !Files.isRegularFile(fs.resolve("app0/eboot.bin"))) return false;
        try {
            try (var stamp = Files.newInputStream(fs.resolve("app0.id"))) {
                return dataId.equals(new String(stamp.readNBytes(80), StandardCharsets.UTF_8).trim());
            }
        } catch (IOException ignored) {
            return false;
        }
    }

    boolean ready() {
        return hasData() && (!hasBuilder || complete(modules));
    }

    long dataLimit() {
        return dataLimit;
    }

    String dataId() {
        return dataId;
    }

    static boolean complete(Path dir) {
        return Files.isRegularFile(dir.resolve(MODULE))
                && IMAGES.stream().allMatch(name -> Files.isRegularFile(dir.resolve(name)));
    }

    static void move(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }

    static void remove(Path tree) throws IOException {
        if (!Files.exists(tree)) return;
        try (var paths = Files.walk(tree)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.delete(path);
        }
    }
}
