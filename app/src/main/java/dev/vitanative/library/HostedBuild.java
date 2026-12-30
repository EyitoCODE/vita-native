package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.io.File;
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
    private final boolean preparedOnly;
    private final boolean packagedProfile;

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
        modules = PreparedPlay.ownsSlot(root) ? PreparedPlay.modules(root) : root.resolve("modules");
        hasBuilder = builderAvailable(context);
        preparedOnly = PreparedBuildRequest.preparedOnly(context);
        String id = "";
        long limit = 0;
        String defaultModule = TITLE.equals(this.titleId)
                ? MODULE
                : "libvitanative_" + this.titleId.toLowerCase(Locale.ROOT) + ".so";
        String defaultEbootHash = TITLE.equals(this.titleId) ? MURAMASA_EBOOT_SHA256 : "";
        String module = defaultModule;
        String ebootHash = defaultEbootHash;
        Properties info = loadMetadata(context, this.titleId);
        packagedProfile = info != null;
        boolean generated = !preparedOnly && !PreparedPlay.ownsSlot(root) && hasBuilder && (info == null || updating || matchesGeneratedStamp())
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
        return !preparedOnly && !PreparedPlay.ownsSlot(root) && hasBuilder && (experimental || !dataId.isEmpty() && dataLimit > 0);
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
        return hasData(fs, dataId());
    }

    private static boolean hasData(Path fs, String expectedId) {
        return Files.isRegularFile(fs.resolve("app0/eboot.bin")) && hasImportStamp(fs, expectedId);
    }

    boolean hasImportStamp() {
        return hasImportStamp(fs, dataId());
    }

    private static boolean hasImportStamp(Path fs, String expectedId) {
        if (expectedId.isEmpty()) return false;
        try (var stamp = Files.newInputStream(fs.resolve("app0.id"))) {
            String id = new String(StreamReads.read(stamp, 80), StandardCharsets.UTF_8).trim();
            return expectedId.equals(id);
        } catch (IOException ignored) {
            return false;
        }
    }

    boolean ready() {
        if (PreparedPlay.ownsSlot(root)) return preparedEdition() != null;
        // A generic classic module has no prepared ABI provenance, even if the old files are complete.
        // A packaged data stamp alone is also not a qualified classic guest ABI.
        if (!classicLaunchProfileAllowed(preparedOnly)) return false;
        // This candidate supplies no bundled per-game modules. Imported data alone is not a runnable build.
        return ready(fs, modules, dataId(), moduleName, experimental,
                hasBuilder || PreparedBuildRequest.preparedOnly(context));
    }

    static boolean classicLaunchProfileAllowed(boolean preparedOnly) {
        return !preparedOnly;
    }

    LegacyClassic.Recognition classicInPreparedOnly() {
        if (!preparedOnly) return new LegacyClassic.Recognition(false, false, false);
        if (packagedProfile) {
            var stock = LegacyClassic.inspectStock(root, titleId, dataId, moduleName);
            if (stock.present()) return stock;
        }
        return LegacyClassic.inspect(root, titleId);
    }

    Game classicMetadata() { return LegacyClassic.metadata(root, titleId, classicInPreparedOnly()); }

    public static boolean requiresPreparedLaunch(Context context) {
        return PreparedBuildRequest.preparedOnly(context);
    }

    /** Direct Activity/shortcut entry cannot substitute a legacy stock launch. */
    public static boolean canEnterHosted(Context context, String requestedTitle) {
        return requiresPreparedLaunch(context) ? canLaunchPrepared(context, requestedTitle)
                : requestedTitle == null || canLaunchGenerated(context, requestedTitle);
    }

    boolean missingCompiledFilesInPreparedOnly() {
        return PreparedBuildRequest.preparedOnly(context) && !PreparedPlay.ownsSlot(root)
                && hasData() && !completeModule(modules);
    }

    boolean hasRecordedPreparedBuild() {
        return PreparedPlay.recordedEdition(root, titleId) != null;
    }

    boolean recordedPreparedBuildIsOlder() {
        var record = PreparedPlay.recordedEdition(root, titleId);
        if (record == null) return false;
        try {
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return updated > record.packageUpdated()
                    && !PreparedPlay.matchesInstall(record, updated, PreparedBuildRequest.launchCompatibility(context));
        } catch (PackageManager.NameNotFoundException unavailable) {
            return false;
        }
    }

    PreparedPlay.Edition exactPreparedEdition() {
        if (!PreparedPlay.ownsSlot(root)) return null;
        try {
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return PreparedPlay.open(root, titleId, updated, PreparedBuildRequest.launchCompatibility(context));
        } catch (PackageManager.NameNotFoundException unavailable) { return null; }
    }

    PreparedPlay.Edition preparedEdition() {
        if (!PreparedPlay.ownsSlot(root)) return null;
        try {
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            return PreparedPlay.openForLaunch(root, titleId, updated, PreparedLaunchCompatibility.read(context));
        } catch (PackageManager.NameNotFoundException unavailable) { return null; }
    }

    private static String activeProfile(Context context, String requested) {
        String active = UserProfiles.activeId(context);
        return requested == null ? active : requested.equals(active) ? active : null;
    }

    String olderPreparedWarningKey(String profile) {
        if (profile == null || !profile.matches("default|[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) return null;
        try {
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            var policy = PreparedLaunchCompatibility.read(context);
            var edition = PreparedPlay.openForLaunch(root, titleId, updated, policy);
            if (edition == null || edition.compatibility() == null || policy.current() == null) return null;
            boolean prior = policy.permitsPrior(edition.compatibility());
            if (!prior && (updated <= edition.packageUpdated() || !policy.current().equals(edition.compatibility()))) return null;
            String generation = PreparedPlay.warningFingerprint(root, edition, prior);
            if (generation == null) return null;
            return PreparedCheckpoint.digest("older-prepared-warning-v2", profile, edition.title(), edition.version(),
                    Long.toString(edition.packageUpdated()), Long.toString(updated), edition.compatibility(),
                    policy.current(), generation);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { return null; }
    }

    /** Non-exported Activity entry also enforces the reviewed old-build acknowledgement.
     * Current-token launches and existing non-prepared paths retain their original behavior. */
    public static boolean canLaunchPreparedAcknowledged(Context context, String title, String profile) {
        if (!validTitle(title)) return false;
        var build = new HostedBuild(context, title);
        var edition = build.preparedEdition();
        if (edition == null) return false;
        var policy = PreparedLaunchCompatibility.read(context);
        if (!policy.permitsPrior(edition.compatibility())) return true;
        String key = build.olderPreparedWarningKey(activeProfile(context, profile));
        return key != null && build.hasAcknowledgedOlderPreparedBuild(key);
    }

    boolean hasAcknowledgedOlderPreparedBuild(String key) {
        return PreparedWarningAcknowledgements.contains(context.getFilesDir().toPath(), key);
    }

    /** Main library confirmation calls this after the user reviews the exact warning.
     * The private atomic record is read afresh by the separate game process. */
    boolean acknowledgeOlderPreparedBuild(String profile, String key) {
        String selected = activeProfile(context, profile);
        if (key == null || selected == null || !key.equals(olderPreparedWarningKey(selected))) return false;
        return PreparedWarningAcknowledgements.record(context.getFilesDir().toPath(), key)
                && key.equals(olderPreparedWarningKey(selected));
    }

    public static boolean canEnterHostedAcknowledged(Context context, String title, String profile) {
        return requiresPreparedLaunch(context) ? canLaunchPreparedAcknowledged(context, title, profile)
                : canEnterHosted(context, title);
    }

    /** Caller holds title/save lock. Prior acceptance never authorizes changed native module bytes. */
    public static void verifyPriorPreparedLaunchLocked(Context context, String title, String profile) throws IOException {
        if (!validTitle(title)) throw new IOException("Prepared title is unavailable.");
        var build = new HostedBuild(context, title);
        var edition = build.preparedEdition();
        if (edition == null) throw new IOException("Prepared build is unavailable.");
        if (!PreparedLaunchCompatibility.read(context).permitsPrior(edition.compatibility())) return;
        String key = build.olderPreparedWarningKey(activeProfile(context, profile));
        if (key == null || !canLaunchPreparedAcknowledged(context, title, profile)
                || !PreparedDataMatch.verifyModules(PreparedPlay.slot(build.root, false), () -> {}))
            throw new IOException("The earlier prepared build requires verification.");
        if (!key.equals(build.olderPreparedWarningKey(activeProfile(context, profile)))
                || !canLaunchPreparedAcknowledged(context, title, profile))
            throw new IOException("The reviewed earlier prepared build changed.");
    }

    boolean usesGeneratedLaunch() { return preparedEdition() != null || experimental && ready(); }

    boolean hasPackagedProfile() { return packagedProfile; }

    boolean exactStockMigrationProfile() {
        return preparedOnly && packagedProfile && TITLE.equals(titleId) && MODULE.equals(moduleName)
                && LegacyStockMigration.DATA_ID.equals(dataId) && dataLimit == LegacyStockMigration.DATA_BYTES
                && LegacyStockMigration.MAIN.equals(expectedEbootSha256);
    }

    public static boolean canLaunchPrepared(Context context, String titleId) {
        return validTitle(titleId) && new HostedBuild(context, titleId).preparedEdition() != null;
    }

    public static boolean canLaunchGenerated(Context context, String titleId) {
        return validTitle(titleId) && new HostedBuild(context, titleId).usesGeneratedLaunch();
    }

    public static File generatedModules(Context context, String titleId) throws IOException {
        if (!validTitle(titleId)) throw new IOException("Invalid generated launch title.");
        var build = new HostedBuild(context, titleId);
        if (!build.usesGeneratedLaunch()) throw new IOException("The generated build is unavailable.");
        return build.modules.toFile();
    }

    /** The on-disk readiness gate used by the launcher, independent of Android context. */
    static boolean ready(Path fs, Path modules, String expectedId, String moduleName,
                         boolean experimental, boolean requireModule) {
        return hasData(fs, expectedId) && (!requireModule || completeModule(modules, moduleName, experimental));
    }

    // Packaged profiles have a fixed image set. An experimental build also provides its own launch description.
    boolean completeModule(Path dir) {
        return completeModule(dir, moduleName, experimental);
    }

    private static boolean completeModule(Path dir, String moduleName, boolean experimental) {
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
        BuildWorkspaceFiles.remove(tree);
    }
}
