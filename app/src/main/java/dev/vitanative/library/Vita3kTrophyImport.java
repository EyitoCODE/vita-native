package dev.vitanative.library;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;

/** Local SAF read and explicit per-title, per-set merge. Never modifies the linked provider. */
final class Vita3kTrophyImport {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    record Preview(String title, String profile, String set, String folder, byte[] source,
                   byte[] existing, long reviewedAt, Vita3kTrophyMerge.Merge result) {}

    static Preview preview(Context context, String title, UserProfiles.Profile profile, String set) throws IOException {
        Path fs = titleFolder(context, title, profile, set);
        try (var session = new HostedSaves(context.getFilesDir(), title).openTrophyImportSession()) {
            byte[] source = source(context, profile.vita3kFolder(), set);
            byte[] current = TrophyImportStore.read(destination(fs, profile, set));
            long now = java.time.Instant.now().getEpochSecond();
            var definitions = TrophyCatalog.importDefinitions(fs.resolve("app0/sce_sys/trophy"), set);
            var result = Vita3kTrophyMerge.preview(source, current, definitions, now);
            return new Preview(title, profile.id(), set, profile.vita3kFolder(), source, current, now, result);
        }
    }

    static Vita3kTrophyMerge.Merge commit(Context context, Preview reviewed, TrophyImportStore.Checkpoint checkpoint)
            throws IOException {
        var active = new UserProfiles(context).active();
        if (!active.id().equals(reviewed.profile()) || !reviewed.folder().equals(active.vita3kFolder()))
            throw new IOException("The active Vita3K-linked profile changed. Review the import again.");
        Path fs = titleFolder(context, reviewed.title(), active, reviewed.set());
        try (var session = new HostedSaves(context.getFilesDir(), reviewed.title()).openTrophyImportSession()) {
            checkpoint.check();
            byte[] source = source(context, reviewed.folder(), reviewed.set());
            if (!Arrays.equals(reviewed.source(), source)) throw new IOException("Vita3K trophies changed. Review the import again.");
            var definitions = TrophyCatalog.importDefinitions(fs.resolve("app0/sce_sys/trophy"), reviewed.set());
            var merged = Vita3kTrophyMerge.preview(source, reviewed.existing(), definitions, reviewed.reviewedAt());
            if (!Arrays.equals(merged.nativeBytes(), reviewed.result().nativeBytes()))
                throw new IOException("The trophy set changed. Review the import again.");
            TrophyImportStore.commit(destination(fs, active, reviewed.set()), reviewed.existing(), merged, () -> {
                if (!new UserProfiles(context).active().id().equals(reviewed.profile()))
                    throw new IOException("The active profile changed. No trophies were imported.");
                checkpoint.check();
            });
            return merged;
        }
    }

    private static Path titleFolder(Context context, String title, UserProfiles.Profile profile, String set)
            throws IOException {
        if (!HostedBuild.validTitle(title) || !set.matches(Vita3kTrophyMerge.SET) ||
                !profile.id().matches("default|[0-9a-f-]{36}") || profile.vita3kFolder() == null ||
                !new UserProfiles(context).active().id().equals(profile.id())) {
            throw new IOException("Choose an installed title from an active Vita3K-linked profile.");
        }
        Path games = context.getFilesDir().toPath().resolve("games");
        Path root = games.resolve(title), fs = root.resolve("fs");
        if (!Files.isDirectory(games, LOCAL) || !Files.isDirectory(root, LOCAL) ||
                !Files.isDirectory(fs, LOCAL) || Files.isSymbolicLink(root.resolve("save.lock")))
            throw new IOException("The installed title folder is unavailable.");
        return fs;
    }

    private static Path destination(Path fs, UserProfiles.Profile profile, String set) throws IOException {
        Path folder = fs.resolve(TrophyProgress.folder(profile.id()));
        // Legacy unprofiled data is the default profile, never copy it into a linked profile.
        if ("default".equals(profile.id())) throw new IOException("Link a Vita3K user to a local profile first.");
        if (Files.exists(folder, LOCAL) && !Files.isDirectory(folder, LOCAL))
            throw new IOException("The local trophy folder is unavailable.");
        return folder.resolve(set + ".dat");
    }

    static byte[] source(Context context, String folder, String set) throws IOException {
        try {
            Uri root = LibraryFiles.treeDocument(Uri.parse(folder));
            Uri trophy = child(context, root, "trophy", true);
            Uri data = child(context, trophy, "data", true);
            Uri selected = child(context, data, set, true);
            Uri file = child(context, selected, "TROPUSR.DAT", false);
            try (var read = context.getContentResolver().openInputStream(file)) {
                if (read == null) throw new IOException("Could not read the linked trophy file.");
                return StreamReads.read(read, Vita3kTrophyMerge.SOURCE_BYTES + 1);
            }
        } catch (IllegalArgumentException | SecurityException inaccessible) {
            throw new IOException("Vita3K trophy files are unavailable. Check the linked folder's Android read access.");
        }
    }

    static Uri child(Context context, Uri parent, String name, boolean directory) throws IOException {
        String id = DocumentsContract.getDocumentId(parent);
        Uri list = DocumentsContract.buildChildDocumentsUriUsingTree(parent, id);
        Uri match = null;
        var d = new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (var cursor = context.getContentResolver().query(list, d, null, null, null)) {
            if (cursor == null) throw new IOException("The linked trophy folder is unavailable.");
            int count = 0;
            while (cursor.moveToNext()) {
                if (++count > 1024) throw new IOException("The linked trophy folder contains too many entries.");
                if (!name.equals(cursor.getString(1))) continue;
                if (match != null || directory != DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2)))
                    throw new IOException("The linked trophy folder is ambiguous.");
                String childId = cursor.getString(0);
                if (childId == null || childId.isEmpty()) throw new IOException("The linked trophy document is unavailable.");
                match = DocumentsContract.buildDocumentUriUsingTree(parent, childId);
            }
            requireCompleteListing(cursor);
        }
        if (match == null) throw new SetupTrophyDiscovery.MissingFolder();
        return match;
    }

    static void requireCompleteListing(Cursor cursor) throws IOException {
        var extras = cursor.getExtras();
        if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                || extras.containsKey(DocumentsContract.EXTRA_ERROR))) {
            throw new IOException("The linked trophy folder did not return a complete list.");
        }
    }
}
