package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.stream.Collectors;

final class HostedBuild {
    static final String TITLE = "PCSE00240";
    static final String MODULE = "libvitanative_muramasa.so";
    private static final String MURAMASA_EBOOT_SHA256 =
            "0302e49c64eaf0cff6fe1e0e1c0b2e73dd839ac43c28751c5532dc513e36b05a";
    static final List<String> IMAGES = List.of("game.img", "libc.img", "libfios2.img", "libgpu_es4.img", "libgxm_es4.img");

    final String titleId;
    final String gameName;
    final String gameVersion;
    final String moduleName;
    final String expectedEbootSha256;
    final Path root;
    final Path fs;
    final Path modules;
    private final Context context;
    private final String dataId;
    private final long dataLimit;
    private final boolean hasBuilder;

    HostedBuild(Context context) {
        this(context, TITLE);
    }

    HostedBuild(Context context, String titleId) {
        this.context = context;
        this.titleId = (titleId == null || titleId.isBlank()) ? TITLE : titleId;
        Game game = Game.find(this.titleId);
        this.gameName = game != null ? game.name() : this.titleId;
        this.gameVersion = game != null ? game.version() : "";
        root = context.getFilesDir().toPath().resolve("games").resolve(this.titleId);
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
        String defaultModule = TITLE.equals(this.titleId)
                ? MODULE
                : "libvitanative_" + this.titleId.toLowerCase(Locale.ROOT) + ".so";
        String defaultEbootHash = TITLE.equals(this.titleId) ? MURAMASA_EBOOT_SHA256 : "";
        String module = defaultModule;
        String ebootHash = defaultEbootHash;
        Properties info = loadMetadata(context, this.titleId);
        if (info != null) {
            id = info.getProperty("id", "");
            try {
                limit = Long.parseLong(info.getProperty("bytes", "0"));
            } catch (NumberFormatException ignored) {
                limit = 0;
            }
            module = info.getProperty("module", defaultModule);
            ebootHash = info.getProperty("eboot_sha256", defaultEbootHash);
        }
        dataId = id;
        dataLimit = limit;
        moduleName = module;
        expectedEbootSha256 = ebootHash;
    }

    private static Properties loadMetadata(Context context, String titleId) {
        String[] candidates = TITLE.equals(titleId)
                ? new String[]{"nativ/" + titleId + ".txt", "nativ/data.txt"}
                : new String[]{"nativ/" + titleId + ".txt"};
        for (String asset : candidates) {
            try (InputStream stream = context.getAssets().open(asset)) {
                Properties info = new Properties();
                info.load(stream);
                return info;
            } catch (IOException ignored) {
                // Try next metadata location.
            }
        }
        return null;
    }

    Intent intent() {
        return new Intent(context, AndroidBuildActivity.class).putExtra("title_id", titleId);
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
        return hasData() && (!hasBuilder || completeModule(modules));
    }

    boolean completeModule(Path dir) {
        return Files.isRegularFile(dir.resolve(moduleName))
                && IMAGES.stream().allMatch(name -> Files.isRegularFile(dir.resolve(name)));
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
