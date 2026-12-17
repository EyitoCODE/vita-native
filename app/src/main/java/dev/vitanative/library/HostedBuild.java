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
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Describes the files and metadata required to launch a title through the shared Android runtime. */
public final class HostedBuild {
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
    private final boolean experimental;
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
        this(context, titleId, null, null);
    }

    HostedBuild(Context context, String titleId, String label, String version) {
        this(context, titleId, label, version, false);
    }

    HostedBuild(Context context, String titleId, String label, String version, boolean updating) {
        this.context = context;
        this.titleId = validTitle(titleId) ? titleId : TITLE;
        Game known = Game.find(this.titleId);
        this.gameName = label != null ? label : known == null ? this.titleId : known.name();
        this.gameVersion = version != null ? version : known == null ? "" : known.version();
        root = context.getFilesDir().toPath().resolve("games").resolve(this.titleId);
        fs = root.resolve("fs");
        modules = root.resolve("modules");
        hasBuilder = builderAvailable(context);
        String id = "";
        long limit = 0;
        String defaultModule = TITLE.equals(this.titleId)
                ? MODULE
                : "libvitanative_" + this.titleId.toLowerCase(Locale.ROOT) + ".so";
        String defaultEbootHash = TITLE.equals(this.titleId) ? MURAMASA_EBOOT_SHA256 : "";
        String module = defaultModule;
        String ebootHash = defaultEbootHash;
        Properties info = loadMetadata(context, this.titleId);
        boolean generated = hasBuilder && (info == null || updating || matchesGeneratedStamp())
                && experimentalEnabled(context);
        if (generated) {
            info = null;
            module = "libvitanative_" + this.titleId.toLowerCase(Locale.ROOT) + ".so";
            ebootHash = "";
        }
        experimental = generated;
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

    private boolean matchesGeneratedStamp() {
        if (!Files.isRegularFile(fs.resolve("app0.id"))) return false;
        try (var input = Files.newInputStream(fs.resolve("app0.id"))) {
            return titleId.equals(new String(StreamReads.read(input, 80), StandardCharsets.UTF_8).trim());
        } catch (IOException absent) { return false; }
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
        return new Intent(context, AndroidBuildActivity.class).putExtra("title_id", titleId)
                .putExtra("game_name", gameName).putExtra("game_version", gameVersion);
    }

    static boolean builderAvailable(Context context) {
        try {
            context.getPackageManager().getActivityInfo(
                    new Intent(context, AndroidBuildActivity.class).getComponent(), 0);
            return true;
        } catch (PackageManager.NameNotFoundException absent) {
            return false;
        }
    }

    boolean canBuild() {
        return hasBuilder && (experimental || !dataId.isEmpty() && dataLimit > 0);
    }

    boolean experimental() { return experimental; }

    boolean usesStockGenerationCache() {
        return !experimental && TITLE.equals(titleId) && MURAMASA_EBOOT_SHA256.equals(expectedEbootSha256);
    }

    static boolean validTitle(String id) { return id != null && id.matches("PCS[A-I][0-9]{5}"); }

    static boolean experimentalEnabled(Context context) {
        try (InputStream marker = context.getAssets().open("experimental-builder.txt")) {
            return marker.read() != -1;
        } catch (IOException absent) {
            return false;
        }
    }

    // The import stamp identifies a packaged profile's expected data or ties experimental data to the title ID.
    boolean hasData() {
        return Files.isRegularFile(fs.resolve("app0/eboot.bin")) && hasImportStamp();
    }

    boolean hasImportStamp() {
        try {
            try (var stamp = Files.newInputStream(fs.resolve("app0.id"))) {
                String id = new String(StreamReads.read(stamp, 80), StandardCharsets.UTF_8).trim();
                return experimental ? id.equals(titleId) : !dataId.isEmpty() && dataId.equals(id);
            }
        } catch (IOException ignored) {
            return false;
        }
    }

    boolean ready() {
        return hasData() && (!hasBuilder || completeModule(modules));
    }

    // Packaged profiles have a fixed image set. An experimental build also provides its own launch description.
    boolean completeModule(Path dir) {
        if (!Files.isRegularFile(dir.resolve(moduleName))) return false;
        if (experimental) {
            return Files.isRegularFile(dir.resolve("game.img")) && Files.isRegularFile(dir.resolve("launch.txt"));
        }
        return IMAGES.stream().allMatch(name -> Files.isRegularFile(dir.resolve(name)));
    }

    long dataLimit(Path stage) {
        long reserve = stage.startsWith(context.getFilesDir().toPath()) ? 2L * 1024 * 1024 * 1024 : 0;
        return experimental ? Math.min(8L * 1024 * 1024 * 1024,
                Math.max(0L, stage.toFile().getUsableSpace() - reserve)) : dataLimit;
    }

    String dataId() {
        return experimental ? titleId : dataId;
    }

    public static boolean canLaunchExperimental(Context context, String titleId) {
        if (!validTitle(titleId)) return false;
        HostedBuild build = new HostedBuild(context, titleId);
        return build.experimental() && build.ready();
    }

    static boolean complete(Path dir) {
        return Files.isRegularFile(dir.resolve(MODULE))
                && IMAGES.stream().allMatch(name -> Files.isRegularFile(dir.resolve(name)));
    }

    @FunctionalInterface
    interface InstallData { void run() throws IOException; }

    /** Under the title lock, after rejecting Ready builds and checking staged modules. */
    static void publishUnreadyModules(Path staged, Path modules, Path previous, InstallData beforePublish, InstallData installData)
            throws IOException {
        beforePublish.run();
        // Withdraw stale modules before a new data stamp could make them appear launchable.
        if (Files.exists(modules, java.nio.file.LinkOption.NOFOLLOW_LINKS)) move(modules, previous);
        installData.run();
        move(staged, modules);
    }

    static void move(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }

    static void remove(Path tree) throws IOException {
        if (!Files.exists(tree, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(tree, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
