package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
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

    void perform(Action action, Uri uri) throws Exception {
        // Gameplay, the builder and file management share the same title lock.
        try (var session = new HostedSaves(context.getFilesDir(), build.titleId).openSession()) {
            if (action == Action.IMPORT) {
                restore(uri);
                new VitaNativeStorage(context).syncBuildLocked(build);
                return;
            }
            if (!build.ready()) throw new IOException("There is no complete local build.");
            if (action != Action.DELETE) {
                String identity = identity();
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
                HostedBuildArchive.read(input, stage, identity(), mac(false));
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
        HostedBuildArchive.write(output, build.modules, identity(), mac(true));
    }

    private String identity() throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[64 * 1024];
        Path app = build.fs.resolve("app0");
        try (var input = Files.newInputStream(app.resolve("eboot.bin"))) {
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        // Asset-only updates can leave the base executable unchanged.
        Path metadata = app.resolve("sce_sys/param.sfo");
        if (Files.isRegularFile(metadata)) {
            try (var input = Files.newInputStream(metadata)) {
                byte[] sfo = StreamReads.read(input, 128 * 1024);
                if ("gp".equals(LibraryFiles.readSfoString(sfo, "CATEGORY"))) digest.update(sfo);
            }
        }
        return build.titleId + "/" + android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP);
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
