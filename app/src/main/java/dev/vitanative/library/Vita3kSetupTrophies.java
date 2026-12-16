package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Durable setup-only queue. Each exact set is independently retriable after an interrupted run. */
final class Vita3kSetupTrophies {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final Object PLAN_LOCK = new Object();
    record Summary(int handled, int newUnlocks, int duplicates, int deferred, int rejected) {
        String display() {
            return "Trophies: " + newUnlocks + " imported, " + duplicates + " already unlocked, "
                    + handled + " sets checked, " + deferred + " pending a local match or access, " + rejected + " not imported.";
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("setup-vita3k-trophies", Context.MODE_PRIVATE);
    }

    static void plan(Context context, LibraryFiles.Vita3kSource source, LibraryFiles.Vita3kSaveUser user)
            throws IOException {
        synchronized (PLAN_LOCK) {
            var state = prefs(context);
            String profile = new UserProfiles(context).active().id();
            String root = source.root().toString(), folder = user.userDirectory().toString();
            if (root.equals(state.getString("root", "")) && folder.equals(state.getString("user", ""))
                    && profile.equals(state.getString("profile", ""))) return;
            if (!state.edit().clear().putString("generation", java.util.UUID.randomUUID().toString())
                    .putString("root", root).putString("user", folder).putString("profile", profile)
                    .putString("status", "Trophies will be checked in the background.").commit())
                throw new IOException("Could not save the trophy import request.");
        }
    }

    static void disconnect(Context context) {
        synchronized (PLAN_LOCK) { prefs(context).edit().clear().apply(); }
    }

    static String status(Context context) {
        var state = prefs(context);
        return current(context, state, state.getString("generation", ""))
                ? SetupTrophyStatus.display(state.getString("status", "")) : "";
    }

    static void resume(Context context, Consumer<String> updated) {
        Context app = context.getApplicationContext();
        var state = prefs(app);
        if (!state.contains("generation") || state.getBoolean("complete", false) || !RUNNING.compareAndSet(false, true)) return;
        new Thread(() -> {
            String generation = state.getString("generation", "");
            try {
                run(app, state, generation);
            } catch (IOException | RuntimeException failed) {
                synchronized (PLAN_LOCK) {
                    if (current(app, state, generation)) state.edit()
                            .putString("status", "Trophy import is pending. The selected Vita3K user or trophy folders could not be read.")
                            .apply();
                }
            } finally {
                RUNNING.set(false);
                updated.accept(status(app));
            }
        }, "vita-setup-trophies").start();
    }

    private static boolean current(Context context, SharedPreferences state, String generation) {
        var source = new LibraryFiles(context).vita3kSource();
        return !generation.isEmpty() && generation.equals(state.getString("generation", ""))
                && source != null && source.root().toString().equals(state.getString("root", ""))
                && new UserProfiles(context).active().id().equals(state.getString("profile", ""));
    }

    private static void run(Context context, SharedPreferences state, String generation) throws IOException {
        if (!current(context, state, generation)) return;
        Uri user = Uri.parse(state.getString("user", ""));
        Set<String> sets = sets(context, user);
        var finished = new TreeSet<>(state.getStringSet("finished", Set.of()));
        var counts = new int[]{state.getInt("added", 0), state.getInt("duplicates", 0)};
        int deferred = 0, rejected = 0;
        SetupLinkedTrophyDefinitions links = null;
        boolean linksUnavailable = false;
        for (String set : sets) {
            if (!current(context, state, generation)) return;
            if (finished.contains(set)) continue;
            Path root;
            try { root = installedMatch(context, set); }
            catch (IOException unavailable) { deferred++; continue; }
            SetupLinkedTrophyDefinitions.Entry candidate = null;
            SetupLinkedTrophyDefinitions linked = null;
            if (root == null) {
                try {
                    if (links == null && !linksUnavailable) {
                        var selected = new LibraryFiles(context).vita3kSource();
                        links = SetupLinkedTrophyDefinitions.scan(context, selected == null ? null : selected.games());
                    }
                    linked = links;
                    candidate = linked == null ? null : linked.unique(set);
                } catch (IOException | SecurityException unavailable) { linksUnavailable = true; }
                if (candidate == null) { deferred++; continue; }
            }
            byte[] source;
            try { source = Vita3kTrophyImport.source(context, user.toString(), set); }
            catch (IOException unavailable) { rejected++; continue; }
            if (candidate != null) {
                try {
                    var verified = linked.definitions(candidate);
                    if (!Vita3kTrophyMerge.preview(source, null, verified, java.time.Instant.now().getEpochSecond()).changed()) {
                        if (!checkpoint(context, state, generation, finished, counts, set, 0, 0)) return;
                        continue;
                    }
                    if (!current(context, state, generation)) return;
                    root = SetupTrophyTarget.ensureTrophyOnlyRoot(context.getFilesDir().toPath(), candidate.title());
                } catch (IOException | SecurityException incompatible) { rejected++; continue; }
            }
            String title = root.getFileName().toString();
            Path fs = root.resolve("fs");
            try (var lock = new HostedSaves(context.getFilesDir(), title).openTrophyImportSession()) {
                Map<Integer, Vita3kTrophyMerge.Definition> defs;
                Path dest;
                try {
                    if (title.equals(localTitle(fs))) {
                        defs = TrophyCatalog.importDefinitions(fs.resolve("app0/sce_sys/trophy"), set);
                    } else if (candidate != null && Files.notExists(fs.resolve("app0"), LOCAL)) {
                        defs = linked.definitions(candidate);
                    } else { deferred++; continue; }
                    dest = SetupTrophyTarget.destination(fs, state.getString("profile", ""), set);
                } catch (IOException unavailable) { deferred++; continue; }
                byte[] before;
                Vita3kTrophyMerge.Merge merge;
                try {
                    before = TrophyImportStore.read(dest);
                    merge = Vita3kTrophyMerge.preview(source, before, defs, java.time.Instant.now().getEpochSecond());
                    synchronized (PLAN_LOCK) {
                        if (!current(context, state, generation)) return;
                        TrophyImportStore.commit(dest, before, merge, () -> {
                            if (!current(context, state, generation)) throw new IOException("Setup profile changed.");
                        });
                        if (!checkpoint(context, state, generation, finished, counts, set, merge.added(), merge.duplicates())) return;
                    }
                } catch (IOException incompatible) { rejected++; }
            } catch (IOException busy) { deferred++; }

        }
        synchronized (PLAN_LOCK) {
            if (!current(context, state, generation)) return;
            String summary = sets.isEmpty() ? "No Vita3K trophy sets found in the selected user folder."
                    : new Summary(finished.size(), counts[0], counts[1], deferred, rejected).display();
            state.edit().putString("status", summary).putBoolean("complete", deferred == 0 && rejected == 0).commit();
        }
    }

    private static boolean checkpoint(Context context, SharedPreferences state, String generation,
                                      Set<String> finished, int[] counts, String set, int added, int duplicates)
            throws IOException {
        synchronized (PLAN_LOCK) {
            if (!current(context, state, generation)) return false;
            var handled = new TreeSet<>(finished);
            handled.add(set);
            if (!state.edit().putStringSet("finished", handled).putInt("added", counts[0] + added)
                    .putInt("duplicates", counts[1] + duplicates).commit())
                throw new IOException("Could not checkpoint trophy import.");
            finished.add(set);
            counts[0] += added;
            counts[1] += duplicates;
            return true;
        }
    }

    /** Resolving by locally verified title/SFO and exact set; multiple installed editions are ambiguous. */
    private static Path installedMatch(Context context, String set) throws IOException {
        Path games = context.getFilesDir().toPath().resolve("games");
        if (!Files.isDirectory(games, LOCAL)) return null;
        Path match = null;
        try (var roots = Files.newDirectoryStream(games)) {
            int count = 0;
            for (Path root : roots) {
                if (++count > 512) throw new IOException("Too many local title folders.");
                String id = root.getFileName().toString();
                if (!HostedBuild.validTitle(id) || !Files.isDirectory(root, LOCAL) || Files.isSymbolicLink(root.resolve("save.lock")))
                    continue;
                Path fs = root.resolve("fs"), catalog = fs.resolve("app0/sce_sys/trophy");
                if (!Files.isDirectory(fs, LOCAL) || !Files.isDirectory(catalog, LOCAL)
                        || !Files.isDirectory(catalog.resolve(set), LOCAL) || !id.equals(localTitle(fs))) continue;
                if (match != null) throw new IOException("Multiple installed titles have this trophy set.");
                match = root;
            }
        }
        return match;
    }

    private static String localTitle(Path fs) {
        try (var input = Files.newInputStream(fs.resolve("app0/sce_sys/param.sfo"), LOCAL)) {
            byte[] sfo = StreamReads.read(input, 65537);
            return sfo.length > 65536 ? "" : LibraryFiles.readSfoString(sfo, "TITLE_ID");
        } catch (IOException unavailable) { return ""; }
    }

    private static Set<String> sets(Context context, Uri user) throws IOException {
        return SetupTrophyDiscovery.sets(user,
                (parent, name) -> Vita3kTrophyImport.child(context, parent, name, true),
                data -> listedSets(context, data));
    }

    private static Set<String> listedSets(Context context, Uri data) throws IOException {
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(data, DocumentsContract.getDocumentId(data));
        var columns = new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
        var result = new TreeSet<String>();
        try (var cursor = context.getContentResolver().query(query, columns, null, null, null)) {
            if (cursor == null) throw new IOException("The linked trophy list could not be read.");
            int count = 0;
            while (cursor.moveToNext()) {
                if (++count > 256) throw new IOException("The linked trophy list exceeds the setup limit.");
                if (!DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(1))) continue;
                String name = cursor.getString(0);
                if (name != null && name.matches(Vita3kTrophyMerge.SET) && !result.add(name))
                    throw new IOException("The linked trophy list is ambiguous.");
            }
            Vita3kTrophyImport.requireCompleteListing(cursor);
        }
        return result;
    }
}
