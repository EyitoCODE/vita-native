package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;

/** Moves only generated files. The app-private game data and saves stay in place. */
final class HostedBuildStorage {
    enum Action { IMPORT, EXPORT, MOVE, DELETE }

    private static final String KEY = "vita-native-build-archive-v1";
    private final Context context;
    private final HostedBuild build;

    HostedBuildStorage(Context context, HostedBuild build) {
        this.context = context;
        this.build = build;
    }

    void prepared(Uri uri, boolean restore, String profile, String review) throws Exception {
        String title = build.titleId;
        if (!"content".equals(uri.getScheme()) || !GameRemoval.localPath(context.getFilesDir().toPath(),
                build.root.resolve("save.lock"))) throw new IOException("Select a document and reconnect game storage.");
        try (var lock = new HostedSaves(context.getFilesDir(), title, profile).openPatchBuildSession()) {
            var edition = PreparedPlay.recordedEdition(build.root, title);
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            if (edition == null || !PreparedPlay.matchesInstall(edition, updated, PreparedBuildRequest.launchCompatibility(context))
                    || !review.equals(PreparedBuildBackup.review(build.root, edition, restore)))
                throw new IOException("The reviewed build changed or is incompatible with this installation.");
            PreparedBuildRequest.Checkpoint current = () -> {
                if (!profile.equals(UserProfiles.activeId(context)) || AndroidBuildService.building(title)
                        || AndroidBuildService.queued(title) || GameDataStorage.unavailable(build)
                        || !build.modules.equals(PreparedPlay.modules(build.root)) || Thread.currentThread().isInterrupted())
                    throw new IOException("The title, profile or storage changed. Review the transfer again.");
            };
            current.check();
            String identity = PreparedBuildBackup.identity(build.root, edition, restore);
            current.check();
            var resolver = context.getContentResolver();
            if (restore) {
                try (var input = resolver.openInputStream(uri)) {
                    if (input == null) throw new IOException("Could not read the prepared backup.");
                    PreparedBuildBackup.restore(input, build.root, edition, identity, mac(false), current);
                }
                new VitaNativeStorage(context).syncPreparedSelectionLocked(title);
            } else {
                var key = mac(true);
                try (var output = resolver.openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("Could not open the backup destination.");
                    HostedBuildArchive.write(output, build.modules, identity, key);
                }
                try (var input = resolver.openInputStream(uri)) {
                    if (input == null) throw new IOException("Could not verify the exported copy. Keep the local build.");
                    HostedBuildArchive.readPrepared(input, null, identity, mac(false), 2L << 30);
                }
            }
        }
    }

    void perform(Action action, Uri uri) throws Exception {
        // Gameplay, the builder and file management share the same title lock.
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            if (PreparedPlay.ownsSlot(build.root) || !build.modules.equals(build.root.resolve("modules")))
                throw new IOException("Use the prepared build transfer for this title.");
            if (action == Action.IMPORT) {
                restore(uri);
                new VitaNativeStorage(context).syncBuildLocked(build);
                return;
            }
            if (!build.ready()) throw new IOException("There is no complete local build.");
            if (action != Action.DELETE) {
                String identity = exportIdentity();
                try (var output = context.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("Couldn't open the build ZIP destination.");
                    HostedBuildArchive.write(output, build.modules, identity, mac(true));
                }
                if (action == Action.MOVE) {
                    try (var input = context.getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Couldn't verify the saved ZIP. The local build was kept.");
                        HostedBuildArchive.read(input, null, identity, mac(false));
                    }
                }
            }
            if (action == Action.MOVE || action == Action.DELETE) {
                Path work = Files.createTempDirectory(build.root, ".build-remove-");
                try {
                    HostedBuild.move(build.modules, work.resolve("modules"));
                } finally {
                    HostedBuild.remove(work);
                }
            }
        }
    }

    private void restore(Uri uri) throws Exception {
        if (!build.hasData()) throw new IOException("Import this game's matching data before restoring a build.");
        if (build.ready()) throw new IOException("Move or delete the local build before importing.");
        Path stage = Files.createTempDirectory(build.root, ".build-import-");
        try {
            try (var input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("Couldn't open the build ZIP.");
                Path app = build.fs.resolve("app0");
                // A legacy backup can still match without a readable build-time ELF or runtime.
                String current;
                try { current = currentIdentity(app); }
                catch (IOException unavailable) { current = null; }
                String matched = HostedBuildArchive.read(input, stage, current,
                        BuildArchiveIdentity.legacy(app, build.titleId), mac(false));
                if (matched.equals(current)) BuildArchiveIdentity.checkMarker(stage, current);
            }
            if (!build.completeModule(stage)) throw new IOException("The ZIP is missing files required to play.");
            // An incomplete modules directory cannot launch and can be discarded after authentication.
            HostedBuild.remove(build.modules);
            HostedBuild.move(stage, build.modules);
        } finally {
            HostedBuild.remove(stage);
        }
    }

    // The caller holds the per-title session lock while reading the module files.
    void writeArchive(java.io.OutputStream output) throws Exception {
        HostedBuildArchive.write(output, build.modules, exportIdentity(), mac(true));
    }

    private String exportIdentity() throws IOException {
        Path app = build.fs.resolve("app0");
        // Keep existing local builds and v1 backups usable, without claiming they record provenance.
        if (Files.notExists(build.modules.resolve(BuildArchiveIdentity.MARKER), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            return BuildArchiveIdentity.legacy(app, build.titleId);
        String current = currentIdentity(app);
        BuildArchiveIdentity.checkMarker(build.modules, current);
        return current;
    }

    private String currentIdentity(Path app) throws IOException {
        return BuildArchiveIdentity.current(app, VitaExecutable.requireElf(context, app),
                java.nio.file.Paths.get(context.getApplicationInfo().nativeLibraryDir).resolve("libmain.so"), build.titleId);
    }

    private static synchronized Mac mac(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key key = store.getKey(KEY, null);
        if (key == null) {
            if (!create) throw new IOException("This installation has no build export key.");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY).build());
            key = generator.generateKey();
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return mac;
    }
}
