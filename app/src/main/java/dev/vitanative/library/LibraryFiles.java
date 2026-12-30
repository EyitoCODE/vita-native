package dev.vitanative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

/** Indexes Android document-provider trees and app-private installs. External sources remain references until copied by an importer. */
final class LibraryFiles {
    enum Kind {
        GAME("Game folder"), DLC("DLC folder"), BUILD("Native APK source folder");
        final String label;
        Kind(String label) { this.label = label; }
    }

    record Item(Uri uri, String name, String titleId, long size, boolean directory) {
        String description() { return titleId.isEmpty() ? name : name + "  ·  " + titleId; }
    }
    record Folder(Kind kind, Uri uri) {}
    record Vita3kSource(String app,Uri root,Uri games,Uri dlc,Uri licenses,Uri users,Uri firmware,Uri updates,Uri settings){
        Vita3kSource(String app,Uri root,Uri games,Uri dlc,Uri licenses,Uri users,Uri firmware){
            this(app,root,games,dlc,licenses,users,firmware,null,null);
        }
        Vita3kSource selected(boolean gamesEnabled,boolean dlcEnabled,boolean usersEnabled,boolean firmwareEnabled,
                              boolean updatesEnabled,boolean settingsEnabled){
            return new Vita3kSource(app,root,gamesEnabled?games:null,dlcEnabled?dlc:null, gamesEnabled?licenses:null,
                    usersEnabled?users:null,firmwareEnabled?firmware:null,updatesEnabled?updates:null,settingsEnabled?settings:null);
        }
    }
    record Vita3kSave(String user, Uri uri) {}
    record Vita3kSaveUser(String name, Uri saveDirectory, Uri userDirectory, boolean hasTrophies) {}
    record SaveConflict(String title, Uri uri, HostedSaves.ImportPreview preview) {}
    record SaveImport(int copied, int existing, int unavailable, List<SaveConflict> conflicts, int unreviewed) {}
    record Duplicate(Item keep, Item copy) {}
    record Scan(List<Item> items, LibraryFolderHealth.Counts health) {
        int inaccessible() { return health.unavailable(); }
    }
    private record Child(Uri uri, String name, long size, boolean directory) {}
    private record Vita3kPaths(Uri storage, Uri ux0) {}
    private final Context context;
    private final ContentResolver resolver;
    private final SharedPreferences storage;
    private final Map<String,Uri> covers = new HashMap<>();
    private final CatalogIconCache<android.graphics.Bitmap> catalogIcons;

    LibraryFiles(Context context) { this(context, null); }

    LibraryFiles(Context context, CatalogIconCache<android.graphics.Bitmap> catalogIcons) {
        this.catalogIcons = catalogIcons;
        this.context = context.getApplicationContext();
        resolver = context.getContentResolver();
        storage = context.getSharedPreferences("library_files", Context.MODE_PRIVATE);
    }

    List<Folder> folders() {
        List<Folder> result = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            for (String uri : entries(kind.name())) result.add(new Folder(kind, Uri.parse(uri)));
        }
        return result;
    }

    /** Only already-linked catalog inputs may be watched; no broad provider/device observer. */
    java.util.Set<Uri> watchUris() {
        var result = new java.util.LinkedHashSet<Uri>();
        for (Folder folder : folders()) if (folder.kind() != Kind.DLC) result.add(folder.uri());
        for (String value : entries("imports")) result.add(Uri.parse(value));
        for (ArchiveImport archive : archiveImports()) result.add(archive.uri());
        for (String root : startupFolders()) result.add(Uri.parse(root));
        var vita = vita3kSource();
        if (vita != null && vita.games() != null) result.add(vita.games());
        result.removeIf(uri -> uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()));
        return java.util.Set.copyOf(result);
    }

    private List<String> entries(String key) {
        String stored = storage.getString(key, "");
        return stored.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(stored.split("\n")));
    }

    private void register(String key, Uri uri, boolean first) {
        synchronized (storage) {
            List<String> values = entries(key);
            values.remove(uri.toString());
            if (first) values.add(0, uri.toString());
            else values.add(uri.toString());
            storage.edit().putString(key, String.join("\n", values)).apply();
        }
    }

    void addFolder(Kind kind, Uri uri, boolean primary) {
        register(kind.name(), uri, primary);
    }

    void removeFolder(Folder folder) {
        String key = folder.kind().name();
        synchronized (storage) {
            List<String> values = entries(key);
            values.remove(folder.uri().toString());
            storage.edit().putString(key, String.join("\n", values)).apply();
        }
    }

    FolderLinkOrder.Plan reviewRelink(Folder original, Uri replacement) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(replacement.getScheme()) || !isTreeSelection(replacement))
            throw new IOException(context.getString(R.string.folder_relink_choose_tree));
        requireReadableFolder(replacement);
        synchronized (storage) {
            try {
                return FolderLinkOrder.plan(entries(original.kind().name()), original.uri().toString(),
                        replacement.toString());
            } catch (IllegalArgumentException invalid) {
                throw new IOException(invalid.getMessage());
            }
        }
    }

    void relink(Folder original, Uri replacement, FolderLinkOrder.Plan approved) throws IOException {
        var current = reviewRelink(original, replacement);
        String key = original.kind().name();
        synchronized (storage) {
            if (!current.equals(approved) || !approved.stillApplies(entries(key)))
                throw new IOException(context.getString(R.string.folder_relink_stale));
            try { resolver.takePersistableUriPermission(replacement, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException denied) {
                throw new IOException(context.getString(R.string.folder_relink_grant));
            }
            if (!approved.before().equals(approved.after())
                    && !storage.edit().putString(key, String.join("\n", approved.after())).commit()) {
                // SharedPreferences applies to memory before flushing. Restore the old order on write failure.
                storage.edit().putString(key, String.join("\n", approved.before())).commit();
                throw new IOException(context.getString(R.string.folder_relink_save_failed));
            }
            // Never revoke the old tree grant here; it can still be used by an import or another source slot.
        }
    }

    private void requireReadableFolder(Uri tree) throws IOException {
        try {
            Uri directory = treeDocument(tree);
            try (Cursor metadata = resolver.query(directory, new String[]{Document.COLUMN_MIME_TYPE},
                    null, null, null)) {
                if (metadata == null || !metadata.moveToFirst()
                        || !Document.MIME_TYPE_DIR.equals(metadata.getString(0)))
                    throw new IOException(context.getString(R.string.folder_relink_unreadable));
            }
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(directory,
                    DocumentsContract.getDocumentId(directory));
            try (Cursor listing = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID},
                    null, null, null)) {
                if (listing == null) throw new IOException(context.getString(R.string.folder_relink_unreadable));
                var extra = listing.getExtras();
                if (extra != null && (extra.getBoolean(DocumentsContract.EXTRA_LOADING)
                        || extra.getString(DocumentsContract.EXTRA_ERROR) != null))
                    throw new IOException(context.getString(R.string.folder_relink_listing_pending));
                // A successfully readable empty folder is a valid choice.
            }
        } catch (RuntimeException denied) {
            throw new IOException(context.getString(R.string.folder_relink_unreadable));
        }
    }

    // Scan subscriptions never grant permission to add titles or remove imports.
    List<String> startupFolders() { return entries("scan_on_start"); }

    void startupFolder(Uri tree, boolean enabled) {
        if (!isTreeSelection(tree) || !"content".equals(tree.getScheme())) return;
        synchronized (storage) {
            List<String> roots = startupFolders();
            roots.remove(tree.toString());
            if (enabled) roots.add(tree.toString());
            storage.edit().putString("scan_on_start", String.join("\n", roots)).apply();
        }
    }

    record Discovery(Item item, Game game) {
        String titleId() { return game.titleId(); }
    }

    List<Discovery> startupDiscoveries(Set<String> known) {
        List<Discovery> additions = new ArrayList<>();
        for (String root : startupFolders()) {
            for (Discovery item : discover(Uri.parse(root)))
                if (HostedBuild.validTitle(item.titleId()) && !known.contains(item.titleId())) additions.add(item);
        }
        return additions;
    }

    void addImport(Uri uri) { register("imports", uri, false); }

    private Uri treeRoot(Uri uri) {
        return DocumentsContract.buildTreeDocumentUri(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri));
    }

    List<Discovery> discover(Uri root) {
        var choices = new ArrayList<Discovery>();
        boolean packages = !PreparedBuildRequest.preparedOnly(context);
        for (var item : scanFolder(root)) {
            if (!HostedBuild.validTitle(item.titleId())) continue;
            try {
                if (item.directory()) {
                    var game = folderEdition(item.uri());
                    if (game.titleId().equals(item.titleId()) && PreparedPlay.validVersion(game.version()))
                        choices.add(new Discovery(item, game));
                } else if (packages) choices.add(new Discovery(item, Game.restore(item.titleId(), item.name(), "")));
            } catch (IOException | RuntimeException unavailable) {
                // Incomplete or non-base sources must not displace an eligible copy.
            }
        }
        return List.copyOf(choices);
    }

    private void checkPreparedSlot(Game game) throws IOException {
        String id = game.titleId();
        if (!HostedBuild.validTitle(id) || AndroidBuildService.building(id) || AndroidBuildService.queued(id))
            throw new IOException("Finish the pending build before changing this title's links.");
        var root = context.getFilesDir().toPath().resolve("games").resolve(id);
        if (!PreparedPlay.ownsSlot(root)) return;
        var installed = PreparedPlay.recordedEdition(root, id);
        if (installed == null || !installed.version().equals(game.version()))
            throw new IOException("An unreadable build or a different revision already uses this title ID. Its data was kept.");
    }

    /** Re-read the approved identities before committing the entire selection, including offline hints. */
    void addReviewed(List<Discovery> selected) throws IOException {
        var grants = resolver.getPersistedUriPermissions();
        var ids = new java.util.HashSet<String>();
        var links = new LinkedHashMap<String,String>();
        for (var choice : selected) {
            var item = choice.item();
            Uri uri = item.uri();
            if (!DocumentsContract.isTreeUri(uri) || !"content".equals(uri.getScheme())
                    || uri.toString().contains("\n") || !ids.add(choice.titleId())
                    || grants.stream().noneMatch(g -> g.isReadPermission() && treeRoot(uri).equals(g.getUri())))
                throw new IOException("Choose one copy per title and allow persistent read access.");
            String identity = null;
            if (item.directory()) {
                var game = folderEdition(uri);
                if (!choice.game().equals(game) || !PreparedPlay.validVersion(game.version()))
                    throw new IOException("The game folder changed or its revision is missing. Review it again.");
                identity = game.titleId() + "/" + game.version();
            } else if (!choice.titleId().equals(inspectPkg(uri).titleId())) {
                throw new IOException("The game package changed. Review it again.");
            }
            if (links.containsKey(uri.toString())) throw new IOException("Duplicate game location.");
            links.put(uri.toString(), identity);
        }
        synchronized (storage) {
            for (var choice : selected) checkPreparedSlot(choice.game());
            var before = entries("imports");
            var after = new ArrayList<>(before);
            for (String raw : before) {
                var existing = LinkedEdition.decode(storage.getString(LINK + raw, null));
                if (existing != null) for (var choice : selected)
                    if (choice.item().directory() && existing.title().equals(choice.titleId())
                            && !existing.matches(choice.game()))
                        throw new IOException("Another revision is linked for this title. Its files were kept.");
            }
            for (var archive : archiveImports()) for (var choice : selected)
                if (choice.item().directory() && archive.game().titleId().equals(choice.titleId())
                        && !archive.game().version().equals(choice.game().version()))
                    throw new IOException("A different archive revision is already linked.");
            var edit = storage.edit();
            var rollback = storage.edit().putString("imports", String.join("\n", before));
            for (var link : links.entrySet()) {
                String uri = link.getKey(), key = LINK + uri;
                String old = storage.getString(key, null);
                if (old != null && !old.equals(link.getValue()))
                    throw new IOException("This location belongs to another edition. Disconnect its link first.");
                if (!after.contains(uri)) after.add(uri);
                if (link.getValue() != null) {
                    edit.putString(key, link.getValue());
                    rollback.putString(key, old);
                }
            }
            if (!edit.putString("imports", String.join("\n", after)).commit()) {
                rollback.commit();
                throw new IOException("Could not save game links. Check internal storage.");
            }
        }
    }

    private static final String ZIP_IMPORT = "zip-import.";
    record ArchiveImport(Uri uri, BuildSourceInfo.ZipGame selected, boolean legacySingle) {
        Game game() { return selected.game(); }
    }

    private List<ArchiveImport> archiveImports() {
        var result = new ArrayList<ArchiveImport>();
        for (var pair : storage.getAll().entrySet()) {
            if (!pair.getKey().startsWith(ZIP_IMPORT) || !(pair.getValue() instanceof String raw)) continue;
            String id = pair.getKey().substring(ZIP_IMPORT.length());
            try {
                var json = new org.json.JSONObject(raw);
                Uri uri = Uri.parse(json.getString("uri"));
                String prefix = json.getString("prefix");
                String version = json.getString("version");
                if (!HostedBuild.validTitle(id) || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                        || !BuildSourceInfo.validZipPrefix(prefix)) continue;
                Game game = new Game(id, json.getString("name"), version);
                result.add(new ArchiveImport(uri, new BuildSourceInfo.ZipGame(prefix, game),
                        json.optBoolean("legacySingle", false)));
            } catch (org.json.JSONException | RuntimeException invalid) {
                // A malformed reference must not grant access or replace another title.
            }
        }
        result.sort(java.util.Comparator.comparing(row -> row.game().titleId()));
        return List.copyOf(result);
    }

    void addArchiveImports(Uri source, List<BuildSourceInfo.ZipGame> selected) throws IOException {
        storeArchive(source, selected, null, null);
    }

    void relinkArchive(Uri source, BuildSourceInfo.ZipGame selected, SourceLinks reviewed,
                       String profile) throws IOException {
        if (reviewed == null || reviewed.zip() == null || !PreparedPlay.validVersion(selected.game().version()))
            throw new IOException("Review the missing archive again.");
        storeArchive(source, List.of(selected), reviewed, profile);
    }

    private void storeArchive(Uri source, List<BuildSourceInfo.ZipGame> selected,
                              SourceLinks reviewed, String profile) throws IOException {
        if (selected.isEmpty()) return;
        if (!ContentResolver.SCHEME_CONTENT.equals(source.getScheme())
                || resolver.getPersistedUriPermissions().stream()
                .noneMatch(grant -> grant.isReadPermission() && source.equals(grant.getUri())))
            throw new IOException("Choose the ZIP again and allow persistent read access.");
        var current = readBuildZip(source, zip -> {
            var inventory = BuildSourceInfo.readZipGames(zip);
            if (PreparedBuildRequest.preparedOnly(context)) {
                if (!inventory.containsAll(selected)) throw new IOException("Review the archive selection again.");
                for (var row : selected) PlainGameInput.checkZipEntry(zip, row);
            }
            return inventory;
        });
        if (!current.containsAll(selected)) throw new IOException("The archive changed. Review its titles again.");
        if (reviewed != null) {
            var chosen = selected.get(0);
            ArchiveImport old = archiveImports().stream()
                    .filter(row -> row.game().titleId().equals(chosen.game().titleId())).findFirst()
                    .orElseThrow(() -> new IOException("Review the archive link again."));
            if (!reviewed.equals(linkedSources(chosen.game())))
                throw new IOException("The reviewed archive link changed.");
            // A missing slot or folder badge cannot authorize replacing a healthy ZIP.
            archiveArtwork(List.of(old), new HashMap<>());
            if (!missingArchives.contains(old.game().titleId()))
                throw new IOException("The original archive may be available again. Refresh the library first.");
            var identity = new LinkedEdition(chosen.game().titleId(), chosen.game().version());
            if (identity.unique(current.stream().map(BuildSourceInfo.ZipGame::game)
                    .collect(java.util.stream.Collectors.toList())) < 0)
                throw new IOException("Choose one unambiguous copy of the missing revision.");
            // Reopen the exact selected root. An earlier catalog scan cannot authorize relinking.
            readBuildZip(source, zip -> BuildSourceInfo.selectZipGame(zip, identity.title(), identity.revision(), chosen.prefix()));
        }
        boolean legacySingle = current.size() == 1
                && (current.get(0).prefix().isEmpty() || current.get(0).prefix().equals("app0/"));
        synchronized (storage) {
            SharedPreferences.Editor edit = storage.edit();
            var addedKeys = new ArrayList<String>();
            try {
                for (var row : selected) {
                    checkPreparedSlot(row.game());
                    String key = ZIP_IMPORT + row.game().titleId();
                    var existing = archiveImports().stream()
                            .filter(old -> old.game().titleId().equals(row.game().titleId())).findFirst();
                    if (reviewed != null) {
                        String id = row.game().titleId();
                        if (!reviewed.equals(linkedSources(row.game())) || existing.isEmpty()
                                || !profile.equals(UserProfiles.activeId(context))
                                || resolver.getPersistedUriPermissions().stream().noneMatch(grant ->
                                        grant.isReadPermission() && source.equals(grant.getUri()))
                                || AndroidBuildService.building(id) || AndroidBuildService.queued(id))
                            throw new IOException("The edition, links, profile or build changed. Check the library again.");
                    } else if (existing.isPresent()) {
                        if (source.equals(existing.get().uri()) && row.equals(existing.get().selected())) continue;
                        throw new IOException("That title already has a linked ZIP. Existing game sources were not replaced.");
                    }
                    if (reviewed == null && storage.contains(key)) throw new IOException("Existing archive record needs review.");
                    for (String location : entries("imports")) {
                        var link = LinkedEdition.decode(storage.getString(LINK + location, null));
                        if (link != null && link.title().equals(row.game().titleId()) && !link.matches(row.game()))
                            throw new IOException("Another folder revision is linked for this title.");
                    }
                    var json = new org.json.JSONObject().put("uri", source.toString())
                            .put("prefix", row.prefix()).put("name", row.game().name())
                            .put("version", row.game().version()).put("legacySingle", legacySingle);
                    edit.putString(key, json.toString());
                    addedKeys.add(key);
                }
            } catch (org.json.JSONException invalid) {
                throw new IOException("Could not store the selected title references.");
            }
            if (!edit.commit()) {
                var restore = storage.edit();
                for (String key : addedKeys) {
                    if (reviewed == null) restore.remove(key);
                    else restore.putString(key, reviewed.zip());
                }
                restore.commit();
                throw new IOException("Could not save selected titles; try again.");
            }
        }
    }

    record SourceLinks(List<String> folders, String zip) {
        boolean empty() { return folders.isEmpty() && zip == null; }
    }

    SourceLinks linkedSources(Game game) {
        synchronized (storage) {
            var folders = new ArrayList<String>();
            for (String uri : entries("imports")) {
                var linked = LinkedEdition.decode(storage.getString(LINK + uri, null));
                if (linked != null && linked.matches(game)) folders.add(uri);
            }
            boolean archive = archiveImports().stream().anyMatch(a -> a.game().titleId().equals(game.titleId())
                    && a.game().version().equals(game.version()));
            return new SourceLinks(List.copyOf(folders), archive ? storage.getString(ZIP_IMPORT + game.titleId(), null) : null);
        }
    }

    void unlink(Game game, SourceLinks reviewed) throws IOException {
        synchronized (storage) {
            if (reviewed.empty() || !reviewed.equals(linkedSources(game)))
                throw new IOException("The source links changed. Review them again.");
            var original = entries("imports");
            var keep = new ArrayList<>(original);
            keep.removeAll(reviewed.folders());
            var change = storage.edit().putString("imports", String.join("\n", keep));
            var rollback = storage.edit().putString("imports", String.join("\n", original));
            for (String folder : reviewed.folders()) {
                rollback.putString(LINK + folder, storage.getString(LINK + folder, null));
                change.remove(LINK + folder);
            }
            String key = ZIP_IMPORT + game.titleId();
            if (reviewed.zip() != null) {
                change.remove(key);
                rollback.putString(key, reviewed.zip());
            }
            if (!change.commit()) {
                rollback.commit();
                throw new IOException("Could not save the library change. Check storage and retry.");
            }
            // Never revoke a tree or document permission shared with another edition.
        }
    }

    private boolean usesGrant(Uri source, String grant) {
        return source.toString().equals(grant)
                || DocumentsContract.isTreeUri(source) && treeRoot(source).toString().equals(grant);
    }

    boolean usesUri(String uri) {
        Vita3kSource source = vita3kSource();
        if (source != null && source.root().toString().equals(uri)) return true;
        if (startupFolders().contains(uri) || entries("imports").stream().anyMatch(s -> usesGrant(Uri.parse(s), uri))
                || archiveImports().stream().anyMatch(row -> usesGrant(row.uri(), uri))) return true;
        return folders().stream().anyMatch(folder -> usesGrant(folder.uri(), uri));
    }

    Uri primary(Kind kind) {
        List<String> values = entries(kind.name());
        if (!values.isEmpty()) return Uri.parse(values.get(0));
        Vita3kSource source = vita3kSource();
        if (source == null) return null;
        return switch (kind) {
            case GAME -> source.games();
            case DLC -> source.dlc();
            default -> null;
        };
    }

    static Uri treeDocument(Uri tree) {
        return isTreeSelection(tree)
                ? DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)) : tree;
    }

    static boolean isTreeSelection(Uri uri) {
        return DocumentsContract.isTreeUri(uri) && uri.getPathSegments().size() == 2;
    }

    static String path(Uri tree) { return DocumentsContract.getDocumentId(treeDocument(tree)); }

    static boolean overlaps(ContentResolver resolver, Uri first, Uri second) {
        return contains(resolver, first, second) || contains(resolver, second, first);
    }

    static boolean contains(ContentResolver resolver, Uri parent, Uri child) {
        if (!parent.getAuthority().equals(child.getAuthority())) return false;
        String root = DocumentsContract.getDocumentId(parent);
        String item = DocumentsContract.getDocumentId(child);
        if (root.equals(item)) return true;
        if ("com.android.externalstorage.documents".equals(parent.getAuthority())) {
            String prefix = root.toLowerCase(Locale.ROOT);
            if (!prefix.endsWith(":")) prefix += "/";
            return item.toLowerCase(Locale.ROOT).startsWith(prefix);
        }
        try {
            return DocumentsContract.isChildDocument(resolver, parent, child);
        } catch (Exception unsupported) {
            return false;
        }
    }

    private Set<String> protectedVita3kRoots(){
        var roots=new HashSet<>(storage.getStringSet("vita3k_read_only_roots",Set.of()));
        Vita3kSource source=vita3kSource();if(source!=null)roots.add(source.root().toString());
        return roots;
    }
    boolean insideLinkedVita3k(Uri document){
        for(String root:protectedVita3kRoots())if(contains(resolver,treeDocument(Uri.parse(root)),document))return true;
        return false;
    }
    boolean overlapsVita3k(Uri document){
        for(String root:protectedVita3kRoots())if(overlaps(resolver,treeDocument(Uri.parse(root)),document))return true;
        return false;
    }

    // Older installs with registered sources already completed the equivalent of setup.
    boolean needsSetup() {
        if (storage.contains("setup_complete")) return !storage.getBoolean("setup_complete", false);
        boolean firstRun = folders().isEmpty() && entries("imports").isEmpty()
                && archiveImports().isEmpty() && vita3kSource() == null;
        storage.edit().putBoolean("setup_complete", !firstRun).apply();
        return firstRun;
    }

    void finishSetup() {if(!storage.edit().putBoolean("setup_complete",true).commit())throw new IllegalStateException("Setup completion unavailable.");}
    void restartSetup() { storage.edit().putBoolean("setup_complete", false).apply(); }

    Vita3kSource vita3kSource() {
        var settings = storage.getAll();
        Uri root = storedUri(settings, "vita3k_root");
        if (root == null) return null;
        return new Vita3kSource((String) settings.get("vita3k_app"), root, storedUri(settings, "vita3k_games"),
                storedUri(settings, "vita3k_dlc"), storedUri(settings, "vita3k_licenses"),
                storedUri(settings, "vita3k_users"), storedUri(settings, "vita3k_firmware"),
                storedUri(settings,"vita3k_updates"),storedUri(settings,"vita3k_settings"));
    }

    // The tile may have survived a setup change. The live grant and selected title
    // are both required again, independently of the cached catalog entry.
    boolean linkedTree(Uri document) {
        var source = vita3kSource();
        return source != null && document != null && DocumentsContract.isTreeUri(document)
                && source.root().equals(treeRoot(document));
    }

    boolean wasLinkedTree(Uri document) {
        return document != null && DocumentsContract.isTreeUri(document)
                && protectedVita3kRoots().contains(treeRoot(document).toString());
    }

    boolean linkedScopeCurrent(Uri document, String title) {
        try {
            var source = vita3kSource();
            return linkedTree(document) && source != null && source.games() != null
                    && source.root().equals(treeRoot(document))
                    && (!storage.contains("vita3k_selected_titles")
                        || storage.getStringSet("vita3k_selected_titles", Set.of()).contains(title))
                    && resolver.getPersistedUriPermissions().stream().anyMatch(grant ->
                        grant.isReadPermission() && source.root().equals(grant.getUri()));
        } catch (RuntimeException unavailable) { return false; }
    }

    Vita3kSource linkedGame(Uri document, String title) throws IOException {
        var source = vita3kSource();
        if (!linkedScopeCurrent(document, title) || source == null || !source.root().equals(treeRoot(document)))
            throw LinkedInstalledGame.invalid();
        var fresh = inspectVita3k(source.root(), source.app());
        if (!source.games().equals(fresh.games())
                || source.licenses() != null && !source.licenses().equals(fresh.licenses())
                || source.dlc() != null && !source.dlc().equals(fresh.dlc())
                || source.updates() != null && !source.updates().equals(fresh.updates()))
            throw LinkedInstalledGame.invalid();
        return source;
    }

    private static Uri storedUri(Map<String, ?> settings, String key) {
        return settings.get(key) instanceof String value ? Uri.parse(value) : null;
    }

    void setVita3kSource(Vita3kSource source){setVita3kSource(source,null);}
    void setVita3kSource(Vita3kSource source,Set<String> selectedTitles){
        var roots=protectedVita3kRoots();
        if(source!=null)roots.add(source.root().toString());
        var edit=storage.edit().putStringSet("vita3k_read_only_roots",roots).putString("vita3k_app", source == null ? null : source.app())
                .putString("vita3k_root", source == null ? null : string(source.root()))
                .putString("vita3k_games", source == null ? null : string(source.games()))
                .putString("vita3k_dlc", source == null ? null : string(source.dlc()))
                .putString("vita3k_licenses", source == null ? null : string(source.licenses()))
                .putString("vita3k_users", source == null ? null : string(source.users()))
                .putString("vita3k_firmware", source == null ? null : string(source.firmware()))
                .putString("vita3k_updates",source==null?null:string(source.updates()))
                 .putString("vita3k_settings",source==null?null:string(source.settings()));
        if(selectedTitles==null)edit.remove("vita3k_selected_titles");else edit.putStringSet("vita3k_selected_titles",Set.copyOf(selectedTitles));
        if(!edit.commit())throw new IllegalStateException("Could not save the reviewed source link.");
    }

    private static String string(Uri uri) { return uri == null ? null : uri.toString(); }

    // Keep the tree URI for its persisted grant and derive child document URIs for the recognized Vita folders.
    Vita3kSource inspectVita3k(Uri tree, String app) throws IOException {
        if (!isTreeSelection(tree)) throw new IOException("Choose the Vita3K storage folder.");
        Uri root = treeDocument(tree);
        Vita3kPaths paths = findVita3kStorage(root, 3);
        if (paths == null) throw new IOException("No ux0 folder found. Choose the Vita3K storage folder or ux0 itself.");
        List<Child> contents = children(paths.ux0(),true);
        Uri firmware = firmwareInput(paths.storage());
        if (firmware == null && !root.equals(paths.storage())) firmware = firmwareInput(root);
        Uri config=compatibleSettingsFile(paths.storage());
        if(config==null&&!root.equals(paths.storage()))config=compatibleSettingsFile(root);
        return new Vita3kSource(app,tree,uniqueDirectory(contents,"app"),uniqueDirectory(contents,"addcont"),
                uniqueDirectory(contents,"license"),uniqueDirectory(contents,"user"),firmware,
                uniqueDirectory(contents,"patch"),config);
    }

    private Uri compatibleSettingsFile(Uri folder)throws IOException{
        var candidates=children(folder,true).stream().filter(c->!c.directory()&&
                ("config.yml".equalsIgnoreCase(c.name())||"config.yaml".equalsIgnoreCase(c.name()))).collect(StreamLists.immutable());
        return candidates.size()==1?candidates.get(0).uri():null;
    }

    private static Uri uniqueDirectory(List<Child> items,String name)throws IOException{
        var matches=items.stream().filter(c->name.equalsIgnoreCase(c.name())).collect(StreamLists.immutable());
        if(matches.size()>1||matches.size()==1&&!matches.get(0).directory())
            throw new IOException("Ambiguous emulator folder: "+name+". Choose a more specific source.");
        return matches.isEmpty()?null:matches.get(0).uri();
    }

    private Uri firmwareInput(Uri folder) throws IOException {
        List<Child> contents = children(folder,true);
        for (String name : List.of("vita-firmware.zip", "firmware-3.74.zip", "PSVUPDAT.PUP",
                "PSVUPDAT-3.74.PUP", "PSP2UPDAT.PUP")) {
            Uri file = contents.stream().filter(item -> !item.directory() && name.equalsIgnoreCase(item.name()))
                    .map(Child::uri).findFirst().orElse(null);
            if (file != null) return file;
        }
        return null;
    }

    Map<String, Uri> vita3kFirmwareModules(Vita3kSource source) throws IOException {
        Vita3kPaths paths = findVita3kStorage(treeDocument(source.root()), 3);
        if (paths == null) return Map.of();
        Uri system = directory(directory(directory(paths.storage(), "vs0"), "sys"), "external");
        Uri graphics = directory(directory(paths.storage(), "os0"), "us");
        if (system == null || graphics == null) return Map.of();
        var modules = new java.util.HashMap<String, Uri>();
        for(Child child:children(system,true))if(!child.directory()&&firmwareModuleName(child.name())){
            if(modules.putIfAbsent(child.name(),child.uri())!=null)throw new IOException("Ambiguous linked firmware module.");
        }
        for(Child child:children(graphics,true))if(!child.directory()&&firmwareModuleName(child.name())){
            if(modules.putIfAbsent(child.name(),child.uri())!=null)throw new IOException("Ambiguous linked firmware module.");
        }
        return modules;
    }

    private static boolean firmwareModuleName(String name){
        return name!=null&&name.matches("(libc|libfios2|libgxm_es4|libgpu_es4|libpvf|libSceFt2|libscemp4)\\.suprx(\\.elf)?");
    }

    private Vita3kPaths findVita3kStorage(Uri folder, int depth) throws IOException {
        List<Child> contents = children(folder,true);
        Uri ux0 = uniqueDirectory(contents,"ux0");
        if (ux0 != null) return new Vita3kPaths(folder, ux0);
        String id = DocumentsContract.getDocumentId(folder);
        String name = id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
        if ("ux0".equalsIgnoreCase(name) || directory(contents, "app") != null
                && (directory(contents, "user") != null || directory(contents, "license") != null
                || directory(contents, "addcont") != null)) return new Vita3kPaths(folder, folder);
        if (depth > 0) {
            Vita3kPaths chosen = null;
            for (String wrapper : List.of("vita", "vita+", "fs", "files", "portable")) {
                Uri next = uniqueDirectory(contents,wrapper);
                Vita3kPaths found = next == null ? null : findVita3kStorage(next, depth - 1);
                if (found == null) continue;
                if (chosen != null) throw new IOException("Several Vita3K roots found. Choose just one storage folder.");
                chosen = found;
            }
            return chosen;
        }
        return null;
    }

    private static Uri directory(List<Child> contents, String name) {
        return contents.stream().filter(item -> item.directory() && name.equalsIgnoreCase(item.name()))
                .map(Child::uri).findFirst().orElse(null);
    }

    private Uri directory(Uri folder, String name) throws IOException {
        return folder == null ? null : directory(children(folder), name);
    }

    Uri vita3kLicense(byte[] sfo, String titleId) {
        Vita3kSource source = vita3kSource();
        if (source == null || source.licenses() == null) return null;
        try {
            String contentId = readSfoString(sfo, "CONTENT_ID");
            if (!titleId.equals(readSfoTitleId(sfo)) || !contentId.matches("[A-Z0-9]{6}-" + titleId + "_[A-Z0-9]{2}-[A-Z0-9_]{16}")) {
                return null;
            }
            boolean addon = "ac".equals(readSfoString(sfo, "CATEGORY"));
            for (String group : List.of(addon ? "addcont" : "app", "")) {
                Uri root = group.isEmpty() ? source.licenses() : directory(source.licenses(), group);
                Uri licenses = directory(root, titleId);
                if (licenses == null) continue;
                for (Child item : children(licenses)) {
                    if (!item.directory() && (contentId + ".rif").equalsIgnoreCase(item.name())) return item.uri();
                    if (addon && item.directory() && contentId.endsWith("-" + item.name())) {
                        for (Child nested : children(item.uri())) {
                            if (!nested.directory() && (nested.name().equalsIgnoreCase("work.bin")
                                    || nested.name().equalsIgnoreCase(contentId + ".rif"))) return nested.uri();
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Manual license selection is available for inaccessible or nonstandard sources.
        }
        return null;
    }

    List<Vita3kSave> vita3kSaves(String titleId) throws IOException {
        List<Vita3kSave> saves = new ArrayList<>();
        for (Vita3kSaveUser user : vita3kSaveUsers(vita3kSource())) {
            Uri save = directory(user.saveDirectory(), titleId);
            if (save != null) saves.add(new Vita3kSave(user.name(), save));
        }
        return saves;
    }

    List<Vita3kSaveUser> vita3kSetupUsers(Vita3kSource source) throws IOException {
        if (source == null || source.users() == null) return List.of();
        List<Vita3kSaveUser> users = new ArrayList<>();
        for (Child user : children(source.users(),true)) {
            if (!user.directory() || !user.name().matches("[0-9]{1,8}")) continue;
            if (users.size() >= 64) throw new IOException("Too many emulator users to choose safely.");
            Uri saves = directory(user.uri(), "savedata");
            Uri trophies = directory(directory(user.uri(), "trophy"), "data");
            users.add(new Vita3kSaveUser(user.name(),saves,user.uri(),trophies!=null));
        }
        users.sort(java.util.Comparator.comparing(Vita3kSaveUser::name));
        return users;
    }
    List<Vita3kSaveUser> vita3kSaveUsers(Vita3kSource source) throws IOException {
        if (source == null || source.users() == null) return List.of();
        List<Vita3kSaveUser> users = new ArrayList<>();
        for (Child user : children(source.users())) {
            if (!user.directory() || !user.name().matches("[0-9]{1,8}")) continue;
            Uri directory = directory(user.uri(), "savedata");
            if (directory != null) users.add(new Vita3kSaveUser(user.name(), directory, user.uri(), false));
        }
        users.sort(java.util.Comparator.comparing(Vita3kSaveUser::name));
        return users;
    }

    // Seed missing saves first; existing saves are never replaced here.
    // Retain a bounded set of conflict previews for a separate review.
    SaveImport importVita3kSaves(Vita3kSaveUser user, String destinationProfile) throws IOException {
        int copied = 0;
        int existing = 0;
        int unavailable = 0;
        int unreviewed = 0;
        var conflicts = new ArrayList<SaveConflict>();
        if(user.saveDirectory()==null)return new SaveImport(0,0,0,List.of(),0);
        for (Child save : children(user.saveDirectory(),true)) {
            if (!save.directory() || !save.name().matches("PCS[A-I][0-9]{5}")) continue;
            if (!new UserProfiles(context).active().id().equals(destinationProfile))
                throw new IOException("Profile changed. Previously copied saves were preserved.");
            try {
                var target = new HostedSaves(context.getFilesDir(), save.name(), destinationProfile);
                if (target.importFolderIfMissing((stage, bytes, entries) -> {
                    copySaveTree(save.uri(),stage,bytes,entries);
                    HostedSaves.assertCompatibleSaveFolder(stage,save.name(),true);
                })) {
                    copied++;
                    VitaNativeStorage.syncSaves(context, save.name(), 0, destinationProfile);
                }
                else {
                    existing++;
                    if (conflicts.size() >= 16) unreviewed++;
                    else {
                        var preview = target.previewImport(target.folderImportSource((stage, bytes, entries) ->
                                copySaveTree(save.uri(), stage, bytes, entries)));
                        if (preview.hasConflict()) conflicts.add(new SaveConflict(save.name(), save.uri(), preview));
                    }
                }
            } catch (IOException | SecurityException error) {
                unavailable++;
                android.util.Log.w("VitaNativeFiles", "Could not import save for " + save.name(), error);
            }
        }
        return new SaveImport(copied, existing, unavailable, List.copyOf(conflicts), unreviewed);
    }

    private final ThreadLocal<LibraryFolderHealth> folderHealth = new ThreadLocal<>();

    private static final String LINK = "linked-edition.";
    private final Map<String,LinkedEdition> missing = new LinkedHashMap<>();
    private final Set<String> reviewedFolders = new java.util.HashSet<>();

    private static Child requireSingle(List<Child> children, boolean directory, String... names) throws IOException {
        Child result = null;
        for (var child : children) for (String name : names) if (name.equalsIgnoreCase(child.name())) {
            if (result != null || !name.equals(child.name()) || child.directory() != directory)
                throw new IOException("Invalid or ambiguous game entry: " + name);
            result = child;
        }
        if (result == null) throw new IOException("Missing game entry: " + String.join(" or ", names));
        return result;
    }

    private Game folderEdition(Uri uri) throws IOException {
        byte[] data;
        if (PreparedBuildRequest.preparedOnly(context)) {
            var root = children(isTreeSelection(uri) ? treeDocument(uri) : uri, true);
            var boot = requireSingle(root, false, "eboot.bin", "eboot.bin.elf");
            try (var in = input(boot.uri())) { PreparedBuildRequest.requirePlainArmElf(StreamReads.read(in, 52)); }
            var sys = requireSingle(root, true, "sce_sys");
            var sfo = requireSingle(children(sys.uri(), true), false, "param.sfo");
            try (var in = input(sfo.uri())) { data = StreamReads.read(in, 65537); }
            if (data.length > 65536) throw new IOException("Game metadata is too large.");
        } else data = folderMetadata(uri);
        String category = readSfoString(data, "CATEGORY");
        if ("gp".equals(category) || "ac".equals(category)) throw new IOException("Not a base game.");
        return BuildSourceInfo.identify(data);
    }

    private Item imported(Uri uri, LinkedEdition expected) throws IOException {
        Item item = inspect(uri);
        if (expected != null || item.directory()) {
            if (!item.directory()) throw new IOException("The linked game folder has changed.");
            Game seen;
            try { seen = folderEdition(item.uri()); }
            catch (IOException incomplete) {
                if (expected == null) return item; // Preserve legacy add-on and update discovery.
                throw incomplete;
            }
            if (expected != null && !expected.matches(seen))
                throw new IOException("The linked edition has changed.");
            if (expected == null && PreparedPlay.validVersion(seen.version())) {
                synchronized (storage) {
                    if (entries("imports").contains(uri.toString()) && !storage.contains(LINK + uri))
                        storage.edit().putString(LINK + uri, seen.titleId() + "/" + seen.version()).apply();
                }
            }
        }
        return item;
    }

    private Item findMoved(Uri original, LinkedEdition expected, Map<Uri,List<Item>> searches) {
        if (!DocumentsContract.isTreeUri(original) || isTreeSelection(original)) return null;
        Uri root = treeRoot(original);
        if (!startupFolders().contains(root.toString())) return null;
        List<Game> found = new ArrayList<>();
        List<Item> choices = new ArrayList<>();
        for (var candidate : searches.computeIfAbsent(root, this::completeSearch)) {
            if (!candidate.directory() || !candidate.titleId().equals(expected.title())) continue;
            try { found.add(folderEdition(candidate.uri())); }
            catch (IOException | RuntimeException unreadable) { return null; }
            choices.add(candidate);
        }
        int index = expected.unique(found);
        // Use this snapshot only. Do not drop a persisted link on a transient provider failure.
        return index < 0 ? null : choices.get(index);
    }

    private List<Item> completeSearch(Uri root) {
        var prior = folderHealth.get();
        var health = new LibraryFolderHealth();
        folderHealth.set(health);
        try {
            var found = new LinkedHashMap<String,Item>();
            scanFolder(Kind.GAME, treeDocument(root), 2, found);
            var counts = health.counts();
            return counts.pending() == 0 && counts.unavailable() == 0 ? List.copyOf(found.values()) : List.of();
        } catch (IOException | RuntimeException unavailable) {
            return List.of();
        } finally {
            if (prior == null) folderHealth.remove();
            else folderHealth.set(prior);
        }
    }

    // Scoped scan: discover only game items under the picked folder. Read-only.
    List<Item> scanFolder(Uri root) {
        Map<String, Item> found = new LinkedHashMap<>();
        try {
            Uri directory = treeDocument(root);
            scanFolder(Kind.GAME, directory, 2, found);
        } catch (IOException | RuntimeException ignored) {
            // Partial results still returned; caller decides what to do.
        }
        return List.copyOf(found.values());
    }

    List<Item> scanVita3kGames(Vita3kSource source)throws IOException{
        if(source==null||source.games()==null)return List.of();
        var found=new LinkedHashMap<String,Item>();scanFolder(Kind.GAME,source.games(),2,found);
        if(found.size()>512)throw new IOException("Choose a smaller game source (512 candidate limit).");
        return List.copyOf(found.values());
    }

    Scan scan() {
        Map<String, Item> found = new LinkedHashMap<>();
        var health = new LibraryFolderHealth();
        folderHealth.set(health);
        try {
            List<Folder> sources = folders();
            Vita3kSource vita3k = vita3kSource();
            if(vita3k!=null&&vita3k.games()!=null){
                var linked=new LinkedHashMap<String,Item>();
                try{scanFolder(Kind.GAME,vita3k.games(),2,linked);}
                catch(IOException|RuntimeException unavailable){noteListing(vita3k.games(),LibraryFolderHealth.Listing.UNAVAILABLE);}
                Set<String> selected=storage.contains("vita3k_selected_titles")?storage.getStringSet("vita3k_selected_titles",Set.of()):null;
                for(Item item:linked.values())if(selected==null||selected.contains(item.titleId()))add(found,item);
            }
            for (Folder folder : sources) {
                if (folder.kind() == Kind.DLC) continue;
                Uri directory = folder.uri();
                try {
                    directory = treeDocument(directory);
                    scanFolder(folder.kind(), directory, 2, found);
                } catch (IOException | RuntimeException error) {
                    noteListing(directory, LibraryFolderHealth.Listing.UNAVAILABLE);
                }
            }
            missing.clear();
            reviewedFolders.clear();
            Map<Uri,List<Item>> searches = new HashMap<>();
            for (String uri : entries("imports")) {
                var expected = LinkedEdition.decode(storage.getString(LINK + uri, null));
                try {
                    var exact = imported(Uri.parse(uri), expected);
                    // imported() may have just enrolled an unstamped legacy folder.
                    var enrolled = LinkedEdition.decode(storage.getString(LINK + uri, null));
                    if (enrolled != null && exact.directory() && (expected == null
                            ? enrolled.matches(folderEdition(exact.uri())) : expected.equals(enrolled)))
                        reviewedFolders.add(identity(exact.uri()));
                    add(found, exact);
                } catch (IOException | RuntimeException error) {
                    if (expected != null) {
                        Item moved = null;
                        try { moved = findMoved(Uri.parse(uri), expected, searches); }
                        catch (RuntimeException unavailable) { /* Preserve the last linked identity. */ }
                        if (moved != null) {
                            reviewedFolders.add(identity(moved.uri()));
                            add(found, moved);
                            continue;
                        }
                        missing.put(expected.title(), expected);
                    }
                    health.observe(uri, LibraryFolderHealth.Listing.UNAVAILABLE);
                }
            }
            return new Scan(List.copyOf(found.values()), health.counts());
        } finally {
            folderHealth.remove();
        }
    }

    private void noteListing(Uri directory, LibraryFolderHealth.Listing listing) {
        var health = folderHealth.get();
        if (health != null) health.observe(directory.toString(), listing);
    }

    private static String identity(Uri uri) {
        return uri.getAuthority() + "/" + DocumentsContract.getDocumentId(uri);
    }

    private void add(Map<String, Item> found, Item item) {
        found.putIfAbsent(identity(item.uri()), item);
    }

    private void scanFolder(Kind kind, Uri folder, int depth, Map<String, Item> found) throws IOException {
        if (protectedPath(folder)) return;
        List<Child> children = children(folder);
        if (kind == Kind.GAME) {
            for (Child child : children) {
                if (!child.directory() || !child.name().equalsIgnoreCase("sce_sys")) continue;
                try {
                    add(found, inspectFolder(folder));
                } catch (IOException ignored) {
                    noteListing(folder, LibraryFolderHealth.Listing.UNAVAILABLE);
                }
                return;
            }
        }
        for (Child child : children) {
            String name = child.name().toLowerCase(Locale.ROOT);
            if (child.directory()) {
                if (depth > 0 && !name.equals("savedata") && !name.equals("android") && !name.startsWith(".")) {
                    try {
                        scanFolder(kind, child.uri(), depth - 1, found);
                    } catch (IOException | RuntimeException error) {
                        noteListing(child.uri(), LibraryFolderHealth.Listing.UNAVAILABLE);
                    }
                }
            } else if (kind == Kind.GAME && name.matches("pcs[a-i][0-9]{5}\\.(png|jpg|jpeg|webp)")
                    && child.size() <= 4194304) {
                covers.putIfAbsent(name.substring(0,9).toUpperCase(Locale.ROOT),child.uri());
            } else if (kind == Kind.BUILD && name.endsWith(".apk")) {
                add(found, new Item(child.uri(), child.name(), "", child.size(), false));
            } else if (kind == Kind.GAME && name.endsWith(".pkg")) {
                try {
                    add(found, inspectPkg(child.uri()));
                } catch (IOException ignored) {
                    // A folder may hold incomplete or non-Vita packages.
                }
            }
        }
    }

    Item inspect(Uri chosen) throws IOException {
        if (DocumentsContract.isTreeUri(chosen) && chosen.getPathSegments().size() == 2) {
            return inspectFolder(treeDocument(chosen));
        }
        if(updateFolder(chosen))return inspectFolder(chosen);
        return inspectPkg(chosen);
    }

    private Item inspectFolder(Uri root) throws IOException {
        for (Child sub : children(root)) {
            if (!sub.directory() || !sub.name().equalsIgnoreCase("sce_sys")) continue;
            for (Child file : children(sub.uri())) {
                if (!file.name().equalsIgnoreCase("param.sfo")) continue;
                String id;
                if(scanSfo.get()==null){
                    try(InputStream in=input(file.uri())){id=readSfoTitleId(readPrefix(in,128*1024));}
                } else id=catalogSfo(file.uri()).titleId();
                if (id.matches("PCS[A-I][0-9]{5}")) {
                    Child meta = metadata(root);
                    return new Item(root, meta.name(), id, 0, true);
                }
            }
        }
        throw new IOException("Select a Vita dump folder containing sce_sys/param.sfo.");
    }

    private Item inspectPkg(Uri chosen) throws IOException {
        Child meta = metadata(chosen);
        if (!meta.name().toLowerCase(Locale.ROOT).endsWith(".pkg")) throw new IOException("Choose a Vita .pkg file.");
        try (InputStream input = input(chosen)) {
            byte[] header = readPrefix(input, 0x60);
            if (header.length == 0x60 && header[0] == 0x7f && header[1] == 'P' && header[2] == 'K' && header[3] == 'G') {
                String id = new String(header, 0x37, 9, StandardCharsets.US_ASCII);
                if (id.matches("PCS[A-I][0-9]{5}")) return new Item(chosen, meta.name(), id, meta.size(), false);
            }
        }
        throw new IOException("This file does not have a recognized Vita PKG header.");
    }

    GameUpdateReview.Revision updateMetadata(Uri uri) throws IOException {
        if(updateFolder(uri))return GameUpdateReview.read(folderMetadata(uri));
        return GameUpdateReview.read(packageSfo(uri));
    }

    boolean updateFolder(Uri source)throws IOException{
        if(isTreeSelection(source))return true;
        try(var rows=resolver.query(source,new String[]{Document.COLUMN_MIME_TYPE},null,null,null)){
            return rows!=null&&rows.moveToFirst()&&Document.MIME_TYPE_DIR.equals(rows.getString(0));
        }catch(RuntimeException unavailable){throw new IOException("Update source unavailable.",unavailable);}
    }
    void copyReviewedUpdateTree(Uri source,java.nio.file.Path stage,long limit,
                                java.util.function.LongConsumer progress)throws IOException{
        Uri root=isTreeSelection(source)?treeDocument(source):source;
        copyDirectory(root,stage,0,new long[3],limit,65536,progress,ignored->{},
                new byte[64*1024],null,true);
    }

    // PKG info entry 14 points to the plain SFO. Never load game payload during a scan.
    private byte[] packageSfo(Uri uri) throws IOException {
        try (var fd = resolver.openFileDescriptor(uri, "r")) {
            if (fd == null) return null;
            try (var file = new java.io.RandomAccessFile("/proc/self/fd/" + fd.getFd(), "r")) {
                return packageSfo(file);
            }
        }
    }

    /** Read only the bounded metadata of a user-selected base-game PKG. */
    record PackageGame(Game game, String contentId) {}
    static final class PackageSelectionException extends IOException {
        PackageSelectionException(String detail) { super(detail); }
    }

    // Only a provider transport failure may opt into a fresh, bounded metadata read.
    // The exact same URI is used; no package snapshot, payload processing or license access.
    PackageGame basePackageEdition(Uri uri) throws IOException {
        long[] expected = {PlainGameInput.reportedSize(resolver, uri)};
        return readBasePackageMetadata(() -> {
            android.os.ParcelFileDescriptor descriptor;
            try { descriptor = resolver.openFileDescriptor(uri, "r"); }
            catch (RuntimeException unavailable) { throw new IOException("Package provider unavailable.", unavailable); }
            if (descriptor == null) throw new IOException("Package unavailable.");
            try (var fd = descriptor) {
                long stat;
                try { stat = fd.getStatSize(); }
                catch (RuntimeException unavailable) { throw new IOException("Package provider unavailable.", unavailable); }
                if (stat > 0) {
                    if (expected[0] > 0 && stat != expected[0])
                        throw new PackageSelectionException("The selected PKG reported different sizes. Select it again.");
                    expected[0] = stat;
                }
                java.io.RandomAccessFile reopened;
                try { reopened = new java.io.RandomAccessFile("/proc/self/fd/" + fd.getFd(), "r"); }
                catch (RuntimeException unavailable) { throw new IOException("Package provider cannot reopen its descriptor.", unavailable); }
                try (var file = reopened) {
                    long length = file.length();
                    if (length == 0 && (expected[0] != 0 || stat < 0))
                        throw new IOException("Package descriptor could not report its size.");
                    if (expected[0] > 0 && length != expected[0])
                        throw new PackageSelectionException("The selected PKG reported different sizes. Select it again.");
                    if (length > 0) expected[0] = length;
                    return basePackageEdition(file);
                }
            }
        }, () -> {
            long latest = PlainGameInput.reportedSize(resolver, uri);
            if (latest >= 0 && expected[0] >= 0 && latest != expected[0])
                throw new PackageSelectionException("The selected PKG reported different sizes. Select it again.");
            return latest >= 0 ? latest : expected[0];
        }, () -> {
            try { return resolver.openInputStream(uri); }
            catch (RuntimeException unavailable) { throw new IOException("Package provider unavailable.", unavailable); }
        });
    }

    @FunctionalInterface interface PackageMetadataProbe { PackageGame read() throws IOException; }
    @FunctionalInterface interface PackageMetadataSize { long size() throws IOException; }

    static PackageGame readBasePackageMetadata(PackageMetadataProbe direct, PackageMetadataSize size,
                                               BuildZipInput fresh) throws IOException {
        try { return direct.read(); }
        catch (PackageSelectionException | java.io.InterruptedIOException semantic) { throw semantic; }
        catch (IOException | SecurityException transport) { /* Try the same URI once via a fresh input stream. */ }
        long expected = size.size();
        if (expected < 0) throw new PackageSelectionException("Android could not report the selected PKG size. Choose it from a local folder again.");
        if (expected > LicensedPkgInput.MAX_PACKAGE_BYTES)
            throw new PackageSelectionException("This PKG is larger than the 8 GiB package limit.");
        try (var input = fresh.open()) {
            if (input == null) throw new IOException("Package unavailable.");
            return basePackageEdition(new PrefixPackageMetadata(input, expected));
        } catch (PackageSelectionException | java.io.InterruptedIOException semantic) { throw semantic; }
        catch (IOException | SecurityException transport) {
            throw new PackageSelectionException("Android could not finish reading the selected PKG metadata. Select it again or choose a local file.");
        }
    }

    private interface PackageMetadata {
        long length() throws IOException;
        void seek(long offset) throws IOException;
        int readInt() throws IOException;
        void readFully(byte[] bytes) throws IOException;
    }

    private record SeekablePackageMetadata(java.io.RandomAccessFile file) implements PackageMetadata {
        public long length() throws IOException { return file.length(); }
        public void seek(long offset) throws IOException { file.seek(offset); }
        public int readInt() throws IOException { return file.readInt(); }
        public void readFully(byte[] bytes) throws IOException { file.readFully(bytes); }
    }

    // Lazy bounded prefix from one fresh stream: metadata can seek backward
    // without reopening a potentially changed document. Never copy the package.
    private static final int PKG_REVIEW_PREFIX_LIMIT = 8 * 1024 * 1024;
    private static final class PrefixPackageMetadata implements PackageMetadata {
        private final InputStream input;
        private final long size;
        private byte[] prefix = new byte[256];
        private int position, filled;
        PrefixPackageMetadata(InputStream input, long size) { this.input = input; this.size = size; }
        public long length() { return size; }
        public void seek(long offset) throws IOException {
            if (offset < 0 || offset > PKG_REVIEW_PREFIX_LIMIT)
                throw new PackageSelectionException("This PKG metadata is beyond the bounded provider review. Choose a seekable local file.");
            position = (int) offset;
        }
        private void require(int length) throws IOException {
            if (length < 0 || length > PKG_REVIEW_PREFIX_LIMIT - position)
                throw new PackageSelectionException("This PKG metadata is beyond the bounded provider review. Choose a seekable local file.");
            int end = position + length;
            if (end > size) throw new java.io.EOFException("Incomplete package metadata.");
            if (end > prefix.length) prefix = Arrays.copyOf(prefix, Math.max(end, Math.min(PKG_REVIEW_PREFIX_LIMIT, prefix.length * 2)));
            while (filled < end) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Package metadata review interrupted.");
                int n = input.read(prefix, filled, Math.min(64 * 1024, end - filled));
                if (n <= 0) throw new java.io.EOFException("Incomplete package metadata.");
                filled += n;
            }
        }
        public int readInt() throws IOException {
            require(4); int result = ByteBuffer.wrap(prefix, position, 4).getInt(); position += 4; return result;
        }
        public void readFully(byte[] bytes) throws IOException {
            require(bytes.length); System.arraycopy(prefix, position, bytes, 0, bytes.length); position += bytes.length;
        }
    }

    static PackageGame basePackageEdition(java.io.RandomAccessFile file) throws IOException {
        return basePackageEdition(new SeekablePackageMetadata(file));
    }

    private static PackageGame basePackageEdition(PackageMetadata file) throws IOException {
        // Confirm the Vita app content type before reading the plain SFO.
        long size = file.length();
        file.seek(0);
        if (size > LicensedPkgInput.MAX_PACKAGE_BYTES)
            throw new PackageSelectionException("This PKG is larger than the 8 GiB package limit.");
        if (size < 256 || file.readInt() != 0x7f504b47)
            throw new PackageSelectionException("This is not a complete Vita game PKG.");
        file.seek(8);
        long offset = Integer.toUnsignedLong(file.readInt());
        int count = file.readInt();
        if (offset < 256 || count < 1 || count > 256)
            throw new PackageSelectionException("Invalid Vita PKG metadata.");
        int contentType = -1;
        boolean hasSfo = false;
        for (int i = 0; i < count; i++) {
            if (offset > size - 8) throw new PackageSelectionException("Incomplete Vita PKG metadata.");
            file.seek(offset);
            int type = file.readInt();
            long length = Integer.toUnsignedLong(file.readInt());
            if (length > size - offset - 8) throw new PackageSelectionException("Incomplete Vita PKG metadata.");
            if (type == 2) {
                if (contentType != -1 || length < 4) throw new PackageSelectionException("Invalid Vita PKG content type.");
                contentType = file.readInt();
            } else if (type == 14) {
                if (hasSfo || length < 8) throw new PackageSelectionException("Invalid Vita PKG game metadata.");
                hasSfo = true;
            }
            offset += 8 + length;
        }
        if (contentType != 0x15 || !hasSfo)
            throw new PackageSelectionException("Choose a base-game Vita PKG, not DLC, themes or an update.");
        file.seek(0);
        byte[] sfo = packageSfo(file);
        var revision = GameUpdateReview.read(sfo);
        if (revision == null || !PreparedPlay.validVersion(revision.version()) || !PreparedPlay.validTitle(revision.title()))
            throw new PackageSelectionException("The PKG does not contain a valid game title and revision.");
        if ("gp".equals(revision.category()) || "ac".equals(revision.category()))
            throw new PackageSelectionException("Choose a base-game Vita PKG, not an update or DLC.");
        return new PackageGame(BuildSourceInfo.identify(sfo), revision.contentId());
    }

    static GameUpdateReview.Revision stagedUpdateMetadata(java.nio.file.Path archive) throws IOException {
        try (var file = new java.io.RandomAccessFile(archive.toFile(), "r")) {
            return GameUpdateReview.read(packageSfo(file));
        }
    }

    private static byte[] packageSfo(java.io.RandomAccessFile file) throws IOException {
        return packageSfo(new SeekablePackageMetadata(file));
    }

    private static byte[] packageSfo(PackageMetadata file) throws IOException {
        if (file.length() < 16 || file.readInt() != 0x7f504b47) return null;
        file.seek(8);
        long offset = Integer.toUnsignedLong(file.readInt());
        int count = file.readInt();
        if (count < 1 || count > 256) return null;
        for (int i = 0; i < count && offset <= file.length() - 16; i++) {
            file.seek(offset);
            int type = file.readInt();
            long size = Integer.toUnsignedLong(file.readInt());
            if (type == 14 && size >= 8) {
                long start = Integer.toUnsignedLong(file.readInt());
                int length = file.readInt();
                if (length <= 0 || length > 131072 || start > file.length() - length) return null;
                byte[] data = new byte[length];
                file.seek(start);
                file.readFully(data);
                return data;
            }
            offset += 8 + size;
        }
        return null;
    }

    static String readSfoTitleId(byte[] bytes) {
        return readSfoString(bytes, "TITLE_ID");
    }

    static String readSfoString(byte[] bytes, String field) {
        ByteBuffer sfo = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.length < 20 || sfo.getInt(0) != 0x46535000) return "";
        int keys = sfo.getInt(8);
        int values = sfo.getInt(12);
        int count = sfo.getInt(16);
        if (keys < 20 || values < keys || values > bytes.length || count < 0 || count > (keys - 20) / 16) return "";
        for (int i = 0; i < count; i++) {
            int entry = 20 + i * 16;
            int keyOffset = Short.toUnsignedInt(sfo.getShort(entry));
            if (keyOffset > values - keys - field.length() - 1) continue;
            int key = keys + keyOffset;
            if (!new String(bytes, key, field.length() + 1, StandardCharsets.US_ASCII).equals(field + "\0")) continue;
            int relative = sfo.getInt(entry + 12);
            int length = sfo.getInt(entry + 4);
            if (relative >= 0 && relative <= bytes.length - values
                    && length > 0 && length <= bytes.length - values - relative) {
                int start = values + relative;
                int end = start;
                while (end < start + length && bytes[end] != 0) end++;
                return new String(bytes, start, end - start, StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    record Entry(Game game, android.graphics.drawable.Drawable artwork, Uri source, boolean localSource,
                 ArchiveImport archive, android.graphics.drawable.Drawable icon) {
        boolean sameInput(Entry other) {
            return other != null && game.equals(other.game()) && java.util.Objects.equals(source, other.source())
                    && java.util.Objects.equals(archive, other.archive());
        }

        Entry(Game game, android.graphics.drawable.Drawable artwork) { this(game, artwork, null, false, null); }
        Entry(Game game, android.graphics.drawable.Drawable artwork, Uri source, boolean localSource) {
            this(game, artwork, source, localSource, null);
        }
        // Pre-enrichment art is an embedded icon, not the user's separate cover override.
        Entry(Game game, android.graphics.drawable.Drawable artwork, Uri source, boolean localSource, ArchiveImport archive) {
            this(game, artwork, source, localSource, archive, artwork);
        }
    }
    record Patch(Uri uri, String version) {}
    record Catalog(List<Entry> entries, LibraryFolderHealth.Counts health, Map<String,Patch> updates,
                   Set<String> unavailableSources) {}

    private static int versionNumber(String value) {
        return value == null ? -1 : (int) GameUpdateReview.number(value);
    }

    private Entry enrich(Entry entry) {
        Game game = entry.game();
        String id = game.titleId();
        if (!HostedBuild.validTitle(id)) return entry;
        var meta = context.getSharedPreferences("local_catalog", Context.MODE_PRIVATE);
        String label = game.name(), version = game.version();
        if (label.equals(id) || label.isEmpty()) label = meta.getString(id+".title",id);
        if (version.isEmpty() && entry.archive() == null) version = meta.getString(id+".version","");
        if (!label.equals(meta.getString(id+".title","")) || !version.equals(meta.getString(id+".version","")))
            meta.edit().putString(id+".title",label).putString(id+".version",version).apply();
        var custom = CustomCovers.load(context, id, ArtworkRole.COVER);
        var customIcon = CustomCovers.load(context, id, ArtworkRole.ICON);
        var icon = customIcon == null ? entry.icon() : customIcon;
        if (custom != null) return new Entry(new Game(id,label,version),custom,entry.source(),entry.localSource(),entry.archive(),icon);
        var art = entry.artwork();
        Uri cover = covers.get(id);
        if (cover != null) {
            try (InputStream source = input(cover)) {
                byte[] bytes = StreamReads.read(source,4194304);
                var opts = new android.graphics.BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
                if (opts.outWidth > 0 && opts.outHeight > 0 && opts.outWidth <= 8192 && opts.outHeight <= 8192) {
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = 1;
                    while (Math.max(opts.outWidth,opts.outHeight) / opts.inSampleSize > 256) opts.inSampleSize *= 2;
                    var decoded = android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
                    if (decoded != null) art = new android.graphics.drawable.BitmapDrawable(context.getResources(),decoded);
                }
            } catch (IOException | RuntimeException ignored) { /* Fall back to the embedded icon. */ }
        }
        var file = new java.io.File(context.getCacheDir(),id+"-cover.png");
        try {
            if (art instanceof android.graphics.drawable.BitmapDrawable image) {
                var bitmap = image.getBitmap();
                int hash = java.util.Arrays.hashCode(pixels(bitmap));
                if (!file.isFile() || hash != meta.getInt(id+".pixels",0)) {
                    var cache = new android.util.AtomicFile(file);
                    var output = cache.startWrite();
                    try {
                        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output))
                            throw new IOException("Cover encoding failed");
                        cache.finishWrite(output);
                        meta.edit().putInt(id+".pixels",hash).apply();
                    } catch (IOException | RuntimeException problem) {
                        cache.failWrite(output);
                    }
                }
            } else if (art == null && file.isFile()) {
                var image = android.graphics.BitmapFactory.decodeFile(file.getPath());
                if (image != null) art = new android.graphics.drawable.BitmapDrawable(context.getResources(),image);
            }
        } catch (IOException | RuntimeException ignored) { /* Cache is optional. */ }
        return new Entry(new Game(id,label,version),art,entry.source(),entry.localSource(),entry.archive(),icon);
    }

    private static int[] pixels(android.graphics.Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] data = new int[w*h];
        b.getPixels(data,0,w,0,0,w,h);
        return data;
    }


    private android.graphics.Bitmap embeddedIcon(Child child) throws IOException {
        Uri uri = child.uri();
        if (catalogIcons == null || child.size() > CatalogIconCache.MAX_ENCODED) return streamedIcon(uri);
        return catalogIcons.thumbnail(() -> input(uri), bytes -> {
            var bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            return iconSample(bounds)
                    ? android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds) : null;
        }, () -> streamedIcon(uri));
    }

    private android.graphics.Bitmap streamedIcon(Uri uri) throws IOException {
        var bounds = new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream source = input(uri)) {
            android.graphics.BitmapFactory.decodeStream(source, null, bounds);
        }
        if (!iconSample(bounds)) return null;
        try (InputStream pixels = input(uri)) {
            return android.graphics.BitmapFactory.decodeStream(pixels, null, bounds);
        }
    }

    private static boolean iconSample(android.graphics.BitmapFactory.Options bounds) {
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                || bounds.outWidth > 8192 || bounds.outHeight > 8192) return false;
        bounds.inJustDecodeBounds = false;
        bounds.inSampleSize = 1;
        int edge = Math.max(bounds.outWidth, bounds.outHeight);
        while (edge / bounds.inSampleSize > 256) bounds.inSampleSize *= 2;
        return true;
    }

    // Merge known titles, discovered sources, and installed experimental builds using title ID as the catalog key.
    private final ThreadLocal<Map<Uri, List<Child>>> scanFolders = new ThreadLocal<>();
    private record CatalogSfo(String titleId,String category,String title,String version) {}
    private final ThreadLocal<CatalogMetadataMemo<Uri,CatalogSfo>> scanSfo = new ThreadLocal<>();

    private CatalogSfo readCatalogSfo(Uri uri) throws IOException {
        try(InputStream in=input(uri)) {
            byte[] sfo=readPrefix(in,128*1024);
            return new CatalogSfo(readSfoTitleId(sfo),readSfoString(sfo,"CATEGORY"),displayTitle(sfo),readSfoString(sfo,"APP_VER"));
        }
    }
    private CatalogSfo catalogSfo(Uri uri) throws IOException {
        var cache=scanSfo.get();
        // Manual inspect and source/build revalidation always read fresh. Only
        // the display catalog may reuse a successful SFO read within this pass.
        return cache==null?readCatalogSfo(uri):cache.get(uri,()->readCatalogSfo(uri),sfo->
                sfo.titleId().matches("PCS[A-I][0-9]{5}")&&PreparedPlay.validVersion(sfo.version())
                &&!sfo.category().isEmpty()&&sfo.category().length()<=16&&!sfo.title().isEmpty()&&sfo.title().length()<=512);
    }

    Catalog catalog() {
        // Complete only the app-private artwork-reset journal, never game/save storage.
        if (!CustomCovers.recoverInterruptedResets(context))
            android.util.Log.w("VitaNative", "Artwork reset recovery copies retained.");
        scanFolders.set(new HashMap<>());
        scanSfo.set(new CatalogMetadataMemo<>());
        if (catalogIcons != null) catalogIcons.beginScan();
        try {
            return buildCatalog();
        } finally {
            scanFolders.remove();
            scanSfo.remove();
            if (catalogIcons != null) catalogIcons.finishScan();
        }
    }

    private Catalog buildCatalog() {
        RegionalEditions.load(context);
        covers.clear();
        Scan scan = scan();
        boolean packageSupport = AndroidBuildService.supportsGameLicense(context);
        Map<String, Entry> games = new LinkedHashMap<>();
        Map<String, Integer> scores = new HashMap<>();
        var archives = archiveImports();
        var links = new LinkedEdition.Preferences();
        for (String location : entries("imports"))
            links.add(LinkedEdition.decode(storage.getString(LINK + location, null)));
        for (var archive : archives)
            links.add(new LinkedEdition(archive.game().titleId(), archive.game().version()));
        Map<String,Patch> patches = new HashMap<>();
        for (Game game : Game.SUPPORTED) games.put(game.titleId(), new Entry(game, null));
        for (Item item : scan.items()) {
            if (item.titleId().isEmpty()) continue;
            String name = RegionalEditions.name(item.titleId(),item.name());
            String version = "";
            android.graphics.drawable.Drawable artwork = null;
            if (item.directory()) {
                try {
                    for (Child folder : children(item.uri())) {
                        if (!folder.name().equalsIgnoreCase("sce_sys") || !folder.directory()) continue;
                        for (Child child : children(folder.uri())) {
                            if (child.name().equalsIgnoreCase("param.sfo")) {
                                CatalogSfo sfo=catalogSfo(child.uri());
                                String category=sfo.category();
                                if("gp".equals(category)||"ac".equals(category)){version="!non-base";continue;}
                                String title=sfo.title();
                                if(!title.isEmpty())name=title;
                                version=sfo.version();
                            } else if (child.name().equalsIgnoreCase("icon0.png")) {
                                var bitmap = embeddedIcon(child);
                                if (bitmap != null) artwork = new android.graphics.drawable.BitmapDrawable(bitmap);
                            }
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Keep the entry if metadata became unavailable after scanning.
                }
            }
            if("!non-base".equals(version))continue;
            if (!item.directory()) {
                try {
                    byte[] sfo = packageSfo(item.uri());
                    if (sfo != null) {
                        if (!item.titleId().equals(readSfoTitleId(sfo))) continue;
                        String category = readSfoString(sfo, "CATEGORY");
                        if ("gp".equals(category)) {
                            String v = readSfoString(sfo,"APP_VER");
                            Patch old = patches.get(item.titleId());
                            if (versionNumber(v) > (old == null ? -1 : versionNumber(old.version())))
                                patches.put(item.titleId(),new Patch(item.uri(),v));
                            continue;
                        }
                        if ("ac".equals(category)) continue;
                        String label = displayTitle(sfo);
                        if (!label.isEmpty()) name = label;
                        version = readSfoString(sfo, "APP_VER");
                    }
                } catch (IOException | SecurityException unavailable) {
                    // A non-seekable document still has a usable header identity.
                }
            }
            // An incidental scan must never supersede a reviewed edition or mask a broken link.
            if (!links.allows(item.titleId(), version, item.directory() && reviewedFolders.contains(identity(item.uri()))))
                continue;
            Game supported = Game.find(item.titleId());
            if (supported != null) {
                name = supported.name();
                if (version.isEmpty()) version = supported.version();
            }
            int score = (item.directory() ? 4 : 0) + (artwork != null ? 2 : 0) + (!name.equals(item.titleId()) ? 1 : 0);
            if (score > scores.getOrDefault(item.titleId(), -1)) {
                games.put(item.titleId(), new Entry(new Game(item.titleId(), name, version), artwork,
                        item.directory() || packageSupport ? item.uri() : null, true));
                scores.put(item.titleId(), score);
            }
        }
        // ZIP imports are per selected title, independent of the ZIP's other roots.
        // Retain an existing folder or installed build rather than replacing it.
        var archived = archives.stream().filter(archive -> {
            Entry previous = games.get(archive.game().titleId());
            return !links.conflicted(archive.game().titleId()) && (previous == null || !previous.localSource());
        }).collect(StreamLists.immutable());
        var resolved = new HashMap<String, ArchiveImport>();
        var archiveArt = archiveArtwork(archived, resolved);
        for (ArchiveImport original : archived) {
            var archive = resolved.getOrDefault(original.game().titleId(), original);
            Game game = archive.game();
            Uri legacySource = archive.legacySingle() && !PreparedBuildRequest.preparedOnly(context)
                    ? archive.uri() : null;
            var bitmap = archiveArt.get(game.titleId());
            var art = bitmap == null ? null : new android.graphics.drawable.BitmapDrawable(context.getResources(), bitmap);
            games.put(game.titleId(), new Entry(game, art, legacySource, true, archive));
        }
        var unavailableSources = new java.util.HashSet<String>();
        for (var link : links.entries()) {
            if (links.conflicted(link.title()) || !games.containsKey(link.title()) || !games.get(link.title()).localSource()) {
                unavailableSources.add(link.title());
                games.put(link.title(), new Entry(new Game(link.title(), link.title(), link.revision()), null, null, true));
            }
        }
        for (var lost : missing.values()) {
            var live = games.get(lost.title());
            if (live != null && live.localSource()) continue;
            unavailableSources.add(lost.title());
            var game = new Game(lost.title(), live == null ? lost.title() : live.game().name(), lost.revision());
            games.put(lost.title(), new Entry(game, null, null, true));
        }
        unavailableSources.addAll(missingArchives);
        includeHostedExperiments(games, unavailableSources);
        patches.entrySet().removeIf(pair -> {
            Entry base = games.get(pair.getKey());
            return base == null || versionNumber(base.game().version()) < 0 ||
                    versionNumber(pair.getValue().version()) <= versionNumber(base.game().version());
        });
        games.replaceAll((id,entry) -> enrich(entry));
        return new Catalog(new ArrayList<>(games.values()), scan.health(), patches, Set.copyOf(unavailableSources));
    }

    /** Retrieve only embedded icons of already selected, exact ZIP editions. A catalog refresh
     * never stages an entire non-seekable archive just for artwork. */
    private final Set<String> missingArchives = new java.util.HashSet<>();

    private Map<String, android.graphics.Bitmap> archiveArtwork(List<ArchiveImport> selected, Map<String, ArchiveImport> resolved) {
        Map<String, android.graphics.Bitmap> result = new HashMap<>();
        missingArchives.clear();
        Map<Uri, List<ArchiveImport>> sources = new LinkedHashMap<>();
        for (var archive : selected) sources.computeIfAbsent(archive.uri(), ignored -> new ArrayList<>()).add(archive);
        for (var source : sources.entrySet()) {
            try (var descriptor = resolver.openFileDescriptor(source.getKey(), "r")) {
                if (descriptor == null) throw new java.io.FileNotFoundException();
                try (var zip = new java.util.zip.ZipFile("/proc/self/fd/" + descriptor.getFd())) {
                    List<BuildSourceInfo.ZipGame> available;
                    try { available = BuildSourceInfo.readZipGames(zip); }
                    catch (IOException invalidContents) {
                        for (var selection : source.getValue()) missingArchives.add(selection.game().titleId());
                        continue;
                    }
                    for (var selection : source.getValue()) {
                        if (!available.contains(selection.selected())) {
                            // Match only inside this exact grant. A changed root never becomes a legacy source.
                            var moved = LinkedEdition.relocated(selection.selected(), available);
                            if (moved == null) {
                                missingArchives.add(selection.game().titleId());
                                continue;
                            }
                            selection = new ArchiveImport(selection.uri(), moved, false);
                            resolved.put(selection.game().titleId(), selection);
                        }
                        if (PreparedBuildRequest.preparedOnly(context)) {
                            try { PlainGameInput.checkZipEntry(zip, selection.selected()); }
                            catch (IOException invalidEntry) {
                                missingArchives.add(selection.game().titleId());
                                continue;
                            }
                        }
                        try {
                            byte[] bytes = BuildSourceInfo.readZipIcon(zip, available, selection.selected());
                            if (bytes == null) continue;
                            var bitmap = catalogIcons == null ? decodeArchiveIcon(bytes)
                                    : catalogIcons.thumbnail(() -> new java.io.ByteArrayInputStream(bytes),
                                            LibraryFiles::decodeArchiveIcon, () -> null);
                            if (bitmap != null) result.put(selection.game().titleId(), bitmap);
                        } catch (IOException | RuntimeException invalidIcon) {
                            // A corrupt icon is not a failed game import and never substitutes another root.
                        }
                    }
                } catch (java.util.zip.ZipException malformed) {
                    if (descriptor.getStatSize() >= 0)
                        for (var selection : source.getValue()) missingArchives.add(selection.game().titleId());
                }
            } catch (IOException | RuntimeException unavailable) {
                // A stream-only descriptor cannot prove a missing archive.
                if (unavailable instanceof java.io.FileNotFoundException || unavailable instanceof SecurityException)
                    for (var selection : source.getValue()) missingArchives.add(selection.game().titleId());
            }
        }
        return result;
    }

    private static android.graphics.Bitmap decodeArchiveIcon(byte[] bytes) {
        var bounds = new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        return iconSample(bounds) ? android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds) : null;
    }

    private static String displayTitle(byte[] sfo) {
        String title = readSfoString(sfo,"TITLE").trim();
        for (int i=0; title.isEmpty() && i<30; i++)
            title = readSfoString(sfo,"TITLE_" + (i < 10 ? "0" : "") + i).trim();
        return title.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
    }

    private record PreparedCatalogMetadata(java.nio.file.Path system, byte[] sfo) {}

    /** Read only the exact installed edition's bounded metadata. This is
     * presentation evidence, never permission to launch a prepared build. */
    private static PreparedCatalogMetadata preparedCatalogMetadata(Game game, java.nio.file.Path fs) {
        String id = game.titleId(), version = game.version();
        if (!HostedBuild.validTitle(id) || !PreparedPlay.validVersion(version)) return null;
        var noLink = java.nio.file.LinkOption.NOFOLLOW_LINKS;
        try {
            if (!java.nio.file.Files.isDirectory(fs, noLink)) return null;
            var app = fs.resolve("app0");
            if (java.nio.file.Files.isSymbolicLink(app))
                app = BuildStorageReview.mountedGamePath(app, id);
            if (!java.nio.file.Files.isDirectory(app, noLink)) return null;
            var sys = app.resolve("sce_sys");
            var metadata = sys.resolve("param.sfo");
            if (!java.nio.file.Files.isDirectory(sys, noLink)
                    || !java.nio.file.Files.isRegularFile(metadata, noLink)
                    || java.nio.file.Files.size(metadata) > 128 * 1024) return null;
            byte[] sfo;
            try (var input = java.nio.file.Files.newInputStream(metadata, noLink)) {
                sfo = StreamReads.read(input, 128 * 1024 + 1);
            }
            if (sfo.length > 128 * 1024 || !id.equals(readSfoTitleId(sfo))
                    || !version.equals(readSfoString(sfo, "APP_VER"))) return null;
            String category = readSfoString(sfo, "CATEGORY");
            if ("gp".equals(category) || "ac".equals(category)) return null;
            return new PreparedCatalogMetadata(sys, sfo);
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /** Only repair placeholder names, retaining named rows and cached/user labels. */
    static Game preparedCatalogName(Game game, String cachedName, java.nio.file.Path fs) {
        if (usableCatalogName(game.titleId(), game.name()) || usableCatalogName(game.titleId(), cachedName))
            return preparedCatalogName(game, cachedName, (PreparedCatalogMetadata) null);
        return preparedCatalogName(game, cachedName, preparedCatalogMetadata(game, fs));
    }

    private static Game preparedCatalogName(Game game, String cachedName, PreparedCatalogMetadata metadata) {
        String id = game.titleId(), version = game.version();
        if (!HostedBuild.validTitle(id) || !PreparedPlay.validVersion(version)
                || usableCatalogName(id, game.name())) return game;
        if (usableCatalogName(id, cachedName)) return new Game(id, cachedName, version);
        if (metadata == null) return game;
        try {
            String name = displayTitle(metadata.sfo());
            if (!usableCatalogName(id, name)) return game;
            if (name.codePointCount(0, name.length()) > 100)
                name = name.substring(0, name.offsetByCodePoints(0, 100));
            return new Game(id, name, version);
        } catch (RuntimeException malformed) { return game; }
    }

    static byte[] preparedCatalogIconBytes(Game game, java.nio.file.Path fs) {
        return preparedCatalogIconBytes(preparedCatalogMetadata(game, fs));
    }

    private static byte[] preparedCatalogIconBytes(PreparedCatalogMetadata metadata) {
        if (metadata == null) return null;
        var noLink = java.nio.file.LinkOption.NOFOLLOW_LINKS;
        var icon = metadata.system().resolve("icon0.png");
        try {
            if (!java.nio.file.Files.isRegularFile(icon, noLink)
                    || java.nio.file.Files.size(icon) > 4 * 1024 * 1024) return null;
            try (var input = java.nio.file.Files.newInputStream(icon, noLink)) {
                byte[] bytes = StreamReads.read(input, 4 * 1024 * 1024 + 1);
                return bytes.length <= 4 * 1024 * 1024 && CatalogInstalledIconCache.png(bytes) ? bytes : null;
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private android.graphics.Bitmap preparedIconBitmap(byte[] bytes) throws IOException {
        if (bytes == null) return null;
        if (catalogIcons == null) return decodeArchiveIcon(bytes);
        return catalogIcons.thumbnail(() -> new java.io.ByteArrayInputStream(bytes),
                LibraryFiles::decodeArchiveIcon, () -> decodeArchiveIcon(bytes));
    }

    private android.graphics.drawable.Drawable preparedCatalogIcon(Game game, PreparedCatalogMetadata metadata) {
        var cache = context.getCacheDir().toPath();
        // Prefer a freshly verified local icon. The decoded thumbnail cache
        // is content-keyed, so same-size replacements are not stale hits.
        byte[] bytes = preparedCatalogIconBytes(metadata);
        try {
            var bitmap = preparedIconBitmap(bytes);
            if (bitmap != null) {
                try { CatalogInstalledIconCache.remember(cache, game, bytes); }
                catch (IOException | RuntimeException unavailable) { /* Optional cache only. */ }
                return new android.graphics.drawable.BitmapDrawable(context.getResources(), bitmap);
            }
        } catch (IOException | RuntimeException invalidIcon) { /* Try exact cached icon. */ }
        try {
            var bitmap = preparedIconBitmap(CatalogInstalledIconCache.read(cache, game));
            return bitmap == null ? null : new android.graphics.drawable.BitmapDrawable(context.getResources(), bitmap);
        } catch (IOException | RuntimeException unavailable) { return null; }
    }

    private static boolean usableCatalogName(String id, String name) {
        return name != null && !name.isBlank() && !id.equals(name.strip());
    }

    private void includeHostedExperiments(Map<String, Entry> games, Set<String> unavailableSources) {
        boolean experiments = HostedBuild.experimentalEnabled(context);
        boolean preparedOnly = PreparedBuildRequest.preparedOnly(context);
        var titles = new java.io.File(context.getFilesDir(), "games").listFiles(java.io.File::isDirectory);
        if (titles == null) return;
        for (var titleDirectory : titles) {
            String id = titleDirectory.getName();
            if (!HostedBuild.validTitle(id)) continue;
            if (!experiments && !preparedOnly && !PreparedPlay.ownsSlot(titleDirectory.toPath())) continue;
            var build = new HostedBuild(context, id);
            var edition = PreparedPlay.recordedEdition(build.root, id);
            if (edition != null) {
                Entry previous = games.get(id);
                boolean exact = previous != null && edition.version().equals(previous.game().version());
                if (!exact) unavailableSources.remove(id);
                Entry row = exact ? previous : new Entry(new Game(id, id, edition.version()), null);
                String cachedName = context.getSharedPreferences("local_catalog", Context.MODE_PRIVATE)
                        .getString(id + ".title", "");
                boolean needsIcon = row.icon() == null || row.artwork() == null;
                boolean needsName = !usableCatalogName(id, row.game().name()) && !usableCatalogName(id, cachedName);
                // At most one installed metadata read for both title and icon.
                var metadata = needsIcon || needsName ? preparedCatalogMetadata(row.game(), build.fs) : null;
                Game named = preparedCatalogName(row.game(), cachedName, metadata);
                var localIcon = needsIcon ? preparedCatalogIcon(named, metadata) : null;
                var artwork = row.artwork() != null ? row.artwork() : localIcon;
                var icon = row.icon() != null ? row.icon() : localIcon;
                // enrich() still gives manual custom covers/icons and exact title-ID linked
                // cover files their existing precedence over this embedded fallback.
                games.put(id, named.equals(row.game()) && artwork == row.artwork() && icon == row.icon()
                        ? row : new Entry(named, artwork, row.source(), row.localSource(), row.archive(), icon));
                continue;
            }
            if (PreparedPlay.ownsSlot(build.root)) {
                // A damaged local slot is still a library entry. Never grant launch authority here.
                unavailableSources.add(id);
                Entry row = games.get(id);
                if (row == null || !row.localSource())
                    games.put(id, new Entry(row == null ? Game.restore(id, null, "") : row.game(),
                            row == null ? null : row.artwork(), null, true));
                continue;
            }
            if (build.classicInPreparedOnly().present()) {
                // A prior generated build is local evidence, not launch authority. Identify
                // its revision only from the bounded, exact installed metadata if available.
                Entry prior = games.get(id);
                Game classic = build.classicMetadata();
                Game row = classic != null ? classic : prior != null ? prior.game()
                        : new Game(id, Game.restore(id, null, "").name(), "");
                boolean same = prior != null && row.version().equals(prior.game().version());
                games.put(id, new Entry(row, prior == null ? null : prior.artwork(),
                        same ? prior.source() : null, true, same ? prior.archive() : null,
                        prior == null ? null : prior.icon()));
                continue;
            }
            if (!build.experimental()) continue;
            boolean prepared = build.hasData();
            boolean disconnected = GameDataStorage.unavailable(build);
            boolean stamped = disconnected && (prepared || build.hasImportStamp());
            boolean completeBuild = disconnected && !stamped && build.completeModule(build.modules);
            if (!LibraryVisibility.includeHostedExperiment(prepared, disconnected, stamped, completeBuild)) continue;
            // A prior import can still be listed for Build or reconnect, even if a module is not ready.
            games.putIfAbsent(id, new Entry(Game.restore(id, null, ""), null));
            if (!prepared) continue;
            var metadata = new java.io.File(titleDirectory, "fs/app0/sce_sys/param.sfo");
            try (var input = new java.io.FileInputStream(metadata)) {
                byte[] sfo = StreamReads.read(input, 128 * 1024);
                if (!id.equals(readSfoTitleId(sfo))) continue;
                String title = displayTitle(sfo);
                if (title.isEmpty()) title = RegionalEditions.name(id,id);
                Game local = Game.restore(id, title, readSfoString(sfo, "APP_VER"));
                Entry external = games.get(id);
                android.graphics.drawable.Drawable art = external == null ? null : external.artwork();
                var icon = new java.io.File(metadata.getParentFile(), "icon0.png");
                if (icon.isFile() && icon.length() <= 4194304) {
                    var opts = new android.graphics.BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeFile(icon.getPath(), opts);
                    if (opts.outWidth > 0 && opts.outHeight > 0 && opts.outWidth <= 2048 && opts.outHeight <= 2048) {
                        opts.inJustDecodeBounds = false;
                        opts.inSampleSize = Math.max(1, Math.max(opts.outWidth, opts.outHeight) / 256);
                        var image = android.graphics.BitmapFactory.decodeFile(icon.getPath(), opts);
                        if (image != null) art = new android.graphics.drawable.BitmapDrawable(context.getResources(), image);
                    }
                }
                games.put(id, new Entry(local, art,
                        external == null ? null : external.source(), external != null && external.localSource()));
            } catch (IOException ignored) {
                // Keep the catalog entry if the installed metadata became unavailable.
            }
        }
    }

    private List<Child> children(Uri directory) throws IOException {
        return children(directory, false);
    }

    private List<Child> children(Uri directory, boolean requireComplete) throws IOException {
        var cache = requireComplete ? null : scanFolders.get();
        if (cache != null && cache.containsKey(directory)) return cache.get(directory);
        List<Child> found = new ArrayList<>();
        var listing = LibraryFolderHealth.Listing.COMPLETE;
        try {
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory));
            try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE}, null, null, null)) {
                if (cursor == null) throw new IOException("Folder is unavailable.");
                if (requireComplete || cache != null || folderHealth.get() != null) {
                    var flags = cursor.getExtras();
                    if (flags != null) listing = LibraryFolderHealth.listing(
                            flags.getBoolean(DocumentsContract.EXTRA_LOADING),
                            flags.getString(DocumentsContract.EXTRA_ERROR) != null);
                }
                if (requireComplete && listing != LibraryFolderHealth.Listing.COMPLETE)
                    throw new IOException("The source folder is still loading or unavailable. Try again.");
                while (cursor.moveToNext()) {
                    if (requireComplete && found.size() >= 4096)
                        throw new IOException("Choose a smaller linked folder.");
                    found.add(new Child(DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(0)),
                            cursor.getString(1), cursor.getLong(3), Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            noteListing(directory, LibraryFolderHealth.Listing.UNAVAILABLE);
            throw unavailable;
        }
        noteListing(directory, listing);
        if (listing == LibraryFolderHealth.Listing.COMPLETE && cache != null && cache.size() < 256 && found.size() <= 128)
            cache.put(directory, found);
        return found;
    }

    String displayName(Uri source) {
        try (Cursor cursor = resolver.query(treeDocument(source), new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return "";
            String name = cursor.getString(0);
            if (name == null) return "";
            name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                    .replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
            return name.codePointCount(0, name.length()) > 180
                    ? name.substring(0, name.offsetByCodePoints(0, 177)) + "\u2026" : name;
        } catch (RuntimeException unavailable) {
            // A readable document need not provide a display name. Never substitute a path or URI.
            return "";
        }
    }

    private Child metadata(Uri uri) throws IOException {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("File is unavailable.");
            return new Child(uri, cursor.getString(0), cursor.getLong(1), false);
        }
    }

    long inputLength(Uri uri) throws IOException {
        long size = metadata(uri).size();
        return size > 0 ? size : BuildStorageReview.UNKNOWN;
    }

    InputStream input(Uri uri) throws IOException {
        InputStream input = resolver.openInputStream(uri);
        if (input == null) throw new IOException("File is unavailable.");
        return input;
    }

    void copyTree(Uri source, java.nio.file.Path destination, long limit,
                  java.util.function.LongConsumer progress) throws IOException {
        copyTree(source, destination, limit, 65536, progress);
    }

    void copyTree(Uri source, java.nio.file.Path destination, long limit, int entryLimit,
                  java.util.function.LongConsumer progress) throws IOException {
        copyTree(source, destination, limit, entryLimit, progress, ignored -> {});
    }

    void copyTree(Uri source, java.nio.file.Path destination, long limit, int entryLimit,
                  java.util.function.LongConsumer progress, java.util.function.LongConsumer completedFiles)
            throws IOException {
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        copyDirectory(root, destination, 0, new long[3], limit, entryLimit, progress, completedFiles,
                new byte[64 * 1024], null, false);
    }

    // Reported source timestamps, never inferred from the private copy's creation time.
    java.time.Instant copySaveTree(Uri source, java.nio.file.Path destination, long limit, int entryLimit)
            throws IOException {
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        long[] latest = {0};
        copyDirectory(root, destination, 0, new long[3], limit, entryLimit, ignored -> {}, ignored -> {},
                new byte[64 * 1024], latest, true);
        return latest[0] > 0 ? java.time.Instant.ofEpochMilli(latest[0]) : null;
    }

    /** Auto-match a single external save by exact title marker, wrapper or
     * SFO. The normal reviewed import reopens and validates all bytes separately. */
    String identifySaveTitle(Uri source,boolean folder) throws IOException{
        var ids=new HashSet<String>();
        if(folder){
            Uri directory=treeDocument(source);
            addSaveId(ids,displayName(source));
            var children=children(directory,true);
            for(var e:children)if(e.directory())addSaveId(ids,e.name());
            for(var e:children){
                if(!e.directory()&&"vita-native-title.txt".equals(e.name())){
                    try(var in=input(e.uri())){addSaveId(ids,new String(StreamReads.read(in,10),StandardCharsets.UTF_8));}
                }else if(!e.directory()&&"param.sfo".equals(e.name())){
                    try(var in=input(e.uri())){addSaveId(ids,readSfoTitleId(StreamReads.read(in,128*1024+1)));}
                }else if(e.directory()&&"sce_sys".equals(e.name())){
                    for(var meta:children(e.uri(),true))if(!meta.directory()&&"param.sfo".equals(meta.name()))
                        try(var in=input(meta.uri())){addSaveId(ids,readSfoTitleId(StreamReads.read(in,128*1024+1)));}
                }else if(!e.directory()&&"NinPri_PSV.dat".equals(e.name()))ids.add("PCSE00240");
            }
        }else{
            java.nio.file.Path archive=java.nio.file.Files.createTempFile(context.getCacheDir().toPath(),".save-identify-",".zip");
            try{
                try(var in=input(source);var out=java.nio.file.Files.newOutputStream(archive)){
                    byte[] buffer=new byte[65536];long total=0;
                    for(int n;(n=in.read(buffer))!=-1;){
                        total+=n;if(total>260L*1024*1024)throw new IOException("Save ZIP exceeds the supported size.");
                        out.write(buffer,0,n);
                    }
                }
                try(var zip=new java.util.zip.ZipFile(archive.toFile())){
                    if(zip.size()>4099)throw new IOException("Save ZIP has too many entries.");
                    var seen=new HashSet<String>();
                    var entries=zip.entries();
                    while(entries.hasMoreElements()){
                        var e=entries.nextElement();String name=e.getName();
                        if(!seen.add(name))throw new IOException("Duplicate ZIP entry.");
                        String[] parts=name.split("/");
                        if(parts.length>0)addSaveId(ids,parts[0]);
                        if(parts.length>1&&"savedata".equals(parts[0]))addSaveId(ids,parts[1]);
                        if(e.isDirectory())continue;
                        if("vita-native-title.txt".equals(name)){
                            try(var in=zip.getInputStream(e)){addSaveId(ids,new String(StreamReads.read(in,10),StandardCharsets.UTF_8));}
                        }else if(name.equals("param.sfo")||name.endsWith("/param.sfo")){
                            if(e.getSize()>0&&e.getSize()<=128*1024)try(var in=zip.getInputStream(e)){
                                addSaveId(ids,readSfoTitleId(StreamReads.read(in,128*1024+1)));
                            }
                        }else if(name.equals("NinPri_PSV.dat")||name.endsWith("/NinPri_PSV.dat"))ids.add("PCSE00240");
                    }
                }
            }finally{java.nio.file.Files.deleteIfExists(archive);}
        }
        if(ids.size()!=1)throw new IOException(ids.isEmpty()?"No reliable title ID found. Choose a matching game manually."
                :"Multiple or conflicting title IDs found. Choose one title's save folder or ZIP.");
        return ids.iterator().next();
    }
    private static void addSaveId(Set<String> ids,String id){if(HostedBuild.validTitle(id))ids.add(id);}

    /** Pick a raw decrypted save directory, a title-named folder, or a parent
     * containing this title. Never combine independent title folders. */
    java.time.Instant copyMatchedSaveTree(Uri source,String title,java.nio.file.Path destination,
                                          long limit,int entryLimit) throws IOException{
        if(!HostedBuild.validTitle(title)||!isTreeSelection(source))throw new IOException("Choose a save folder.");
        Uri directory=treeDocument(source);
        String selected=displayName(source);
        boolean matched=HostedBuild.validTitle(selected);
        if(matched&&!title.equals(selected))throw new IOException("This folder belongs to "+selected+".");
        var children=children(directory,true);
        var titles=children.stream().filter(e->e.directory()&&HostedBuild.validTitle(e.name())).collect(StreamLists.immutable());
        if(!matched&&!titles.isEmpty()){
            var candidates=titles.stream().filter(e->title.equals(e.name())).collect(StreamLists.immutable());
            if(candidates.size()!=1)throw new IOException("No unique matching "+title+" save folder was found.");
            directory=candidates.get(0).uri();matched=true;children=children(directory,true);
        }
        var markers=children.stream().filter(e->!e.directory()&&"vita-native-title.txt".equals(e.name())).collect(StreamLists.immutable());
        if(markers.size()>1)throw new IOException("Ambiguous save title marker.");
        if(markers.size()==1){
            try(var stream=input(markers.get(0).uri())){
                byte[] identity=StreamReads.read(stream,title.length()+1);
                if(!title.equals(new String(identity,StandardCharsets.UTF_8)))throw new IOException("The save title marker does not match "+title+".");
            }
            matched=true;
        }
        var wrapper=children.stream().filter(e->e.directory()&&"savedata0".equals(e.name())).collect(StreamLists.immutable());
        if(wrapper.size()==1&&children.size()==1+markers.size())directory=wrapper.get(0).uri();
        else if(!wrapper.isEmpty())throw new IOException("Choose one save folder, not mixed files and a savedata0 wrapper.");
        var date=copySaveTree(directory,destination,limit,entryLimit);
        // Remove a title marker only in our private staging tree, never from source.
        java.nio.file.Path marker=destination.resolve("vita-native-title.txt");
        if(java.nio.file.Files.isRegularFile(marker,java.nio.file.LinkOption.NOFOLLOW_LINKS)){
            try(var stream=java.nio.file.Files.newInputStream(marker)){
                if(!title.equals(new String(StreamReads.read(stream,title.length()+1),StandardCharsets.UTF_8)))
                    throw new IOException("The copied title marker changed.");
            }
            java.nio.file.Files.delete(marker);matched=true;
        }
        HostedSaves.assertCompatibleSaveFolder(destination,title,matched);
        return date;
    }

    void copyReviewedAddonTree(Uri source, java.nio.file.Path destination, long limit, int entryLimit)
            throws IOException {
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        copyDirectory(root, destination, 0, new long[3], limit, entryLimit, ignored -> {}, ignored -> {},
                new byte[64 * 1024], null, true);
    }

    private long reportedModified(Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getLong(0) : 0;
        } catch (RuntimeException unavailable) {
            return 0;
        }
    }

    private void copyDirectory(Uri source, java.nio.file.Path destination, int depth, long[] totals, long limit,
                               int entryLimit, java.util.function.LongConsumer progress,
                               java.util.function.LongConsumer completedFiles, byte[] buffer,
                               long[] latestSaveDate, boolean requireComplete) throws IOException {
        if (depth > 32) throw new IOException("The selected folder is nested too deeply.");
        for (Child entry : children(source, requireComplete)) {
            if (++totals[0] > entryLimit) throw new IOException("Too many entries in the selected folder.");
            String name = entry.name();
            if (name == null || name.contains("/")) throw new IOException("Invalid document name.");
            VitaDump.validatePath(name);
            java.nio.file.Path output = destination.resolve(name);
            if (entry.directory()) {
                java.nio.file.Files.createDirectory(output);
                copyDirectory(entry.uri(), output, depth + 1, totals, limit, entryLimit, progress, completedFiles,
                        buffer, latestSaveDate, requireComplete);
            } else {
                long before = totals[1];
                try (InputStream contents = input(entry.uri());
                     OutputStream sink = java.nio.file.Files.newOutputStream(output,
                             java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int count; (count = contents.read(buffer)) != -1; ) {
                        totals[1] += count;
                        if (totals[1] > limit) throw new IOException("The selected folder is larger than expected.");
                        progress.accept(totals[1]);
                        sink.write(buffer, 0, count);
                    }
                }
                if (requireComplete && entry.size() > 0 && totals[1] - before != entry.size())
                    throw new IOException("A source content file changed or was incomplete.");
                if (latestSaveDate != null) {
                    long modified = reportedModified(entry.uri());
                    if (modified > 0) {
                        java.nio.file.Files.setLastModifiedTime(output, java.nio.file.attribute.FileTime.fromMillis(modified));
                        latestSaveDate[0] = Math.max(latestSaveDate[0], modified);
                    }
                }
                completedFiles.accept(++totals[2]);
            }
        }
    }

    Game inspectBuildSource(Uri source, boolean folder) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(source.getScheme())) {
            throw new IOException("Choose game files in Android's file picker.");
        }
        if (folder) {
            if (!isTreeSelection(source)) throw new IOException("Choose the extracted game folder.");
            try {
                return folderEdition(source);
            } catch (SecurityException inaccessible) {
                throw new IOException("Cannot read that folder. Choose it again in Android's file picker.");
            }
        }
        return readBuildZip(source, BuildSourceInfo::readZip);
    }

    List<BuildSourceInfo.ZipGame> inspectArchive(Uri source) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(source.getScheme()))
            throw new IOException("Choose game ZIPs in Android's file picker.");
        return readBuildZip(source, BuildSourceInfo::readZipGames);
    }

    @FunctionalInterface
    interface BuildZipReader<T> {
        T read(java.util.zip.ZipFile zip) throws IOException;
    }

    private <T> T readBuildZip(Uri source, BuildZipReader<T> reader) throws IOException {
        return readBuildZip(source, reader, () -> {});
    }

    /** Fixed, path-free review feedback. Reader validation never triggers a snapshot retry. */
    static class ZipReviewFailure extends IOException {
        ZipReviewFailure(String message, Throwable cause) { super(message, cause); }
    }

    static final class ZipEntryTransportFailure extends ZipReviewFailure {
        ZipEntryTransportFailure(Throwable cause) {
            super("Could not read the selected ZIP entry. Reconnect storage or choose the extracted folder.", cause);
        }
    }

    static final class DirectZipReadFailure extends ZipReviewFailure {
        DirectZipReadFailure(ZipEntryTransportFailure cause) {
            super("Could not stream the selected ZIP directly. Recheck its source.", cause);
        }
    }

    /** Only actual entry I/O failures are eligible for the one fresh-snapshot retry.
     * Malformed ZIP/CRC/size/path/edition failures remain terminal. */
    static InputStream zipEntryInput(java.util.zip.ZipFile zip, java.util.zip.ZipEntry entry) throws IOException {
        InputStream source;
        try { source = zip.getInputStream(entry); }
        catch (java.util.zip.ZipException | java.io.InterruptedIOException invalid) { throw invalid; }
        catch (IOException | SecurityException failure) { throw new ZipEntryTransportFailure(failure); }
        if (source == null) throw new IOException("Missing selected ZIP entry.");
        return zipEntryTransport(source);
    }

    static InputStream zipEntryTransport(InputStream source) {
        return new java.io.FilterInputStream(source) {
            @Override public int read() throws IOException {
                try { return in.read(); }
                catch (java.util.zip.ZipException | java.io.InterruptedIOException invalid) { throw invalid; }
                catch (IOException | SecurityException failure) { throw new ZipEntryTransportFailure(failure); }
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                try {
                    int count = in.read(bytes, offset, length);
                    if (length != 0 && count == 0)
                        throw new ZipEntryTransportFailure(new IOException("No progress reading ZIP entry."));
                    return count;
                } catch (java.util.zip.ZipException | java.io.InterruptedIOException | ZipEntryTransportFailure invalid) {
                    throw invalid;
                } catch (IOException | SecurityException failure) { throw new ZipEntryTransportFailure(failure); }
            }
            @Override public void close() throws IOException {
                try { in.close(); }
                catch (java.util.zip.ZipException | java.io.InterruptedIOException invalid) { throw invalid; }
                catch (IOException | SecurityException failure) { throw new ZipEntryTransportFailure(failure); }
            }
        };
    }

    <T> T readBuildZip(Uri source, BuildZipReader<T> reader, PreparedBuildRequest.Checkpoint check) throws IOException {
        android.os.ParcelFileDescriptor opened = null;
        long expected = -1;
        try { opened = resolver.openFileDescriptor(source, "r"); }
        catch (IOException | SecurityException unavailable) { /* fresh URI stream may still be supported */ }
        if (opened != null) {
            try (var descriptor = opened) {
                expected = descriptor.getStatSize();
                // Pipe/proxy providers can expose a readable grant without a seekable backing path.
                java.util.zip.ZipFile direct = null;
                if (expected >= 0) {
                    try { direct = new java.util.zip.ZipFile("/proc/self/fd/" + descriptor.getFd()); }
                    catch (IOException | SecurityException cannotReopen) { /* fresh stream below */ }
                }
                if (direct != null) {
                    try (var zip = direct) {
                        return reader.read(zip);
                    } catch (ZipEntryTransportFailure transport) {
                        // Reader may have partially staged files. Only its staging caller
                        // can discard those and opt in to a fresh bounded snapshot.
                        throw new DirectZipReadFailure(transport);
                    }
                }
            }
        }
        if (expected < 0) expected = PlainGameInput.reportedSize(resolver, source);
        return readBuildZipSnapshot(source, expected, reader, check);
    }

    /** Explicit retry used only by prepared staging after a classified direct entry I/O failure. */
    <T> T readPreparedBuildZip(Uri source, BuildZipReader<T> reader, PreparedBuildRequest.Checkpoint check) throws IOException {
        return readBuildZipSnapshot(source, PlainGameInput.reportedSize(resolver, source), reader, check);
    }

    @FunctionalInterface interface BuildZipInput { InputStream open() throws IOException; }

    private <T> T readBuildZipSnapshot(Uri source, long expected, BuildZipReader<T> reader,
                                       PreparedBuildRequest.Checkpoint check) throws IOException {
        var cache = context.getCacheDir();
        // Reopen the URI, not dup() an FD that may have been consumed by a failed probe.
        return readBuildZipSnapshot(cache.toPath(), cache.getUsableSpace(), expected,
                () -> resolver.openInputStream(source), reader, check);
    }

    static <T> T readBuildZipSnapshot(java.nio.file.Path cache, long usable, long expected,
                                      BuildZipInput input, BuildZipReader<T> reader,
                                      PreparedBuildRequest.Checkpoint check) throws IOException {
        long reserve = 512L * 1024 * 1024;
        long limit = usable <= reserve ? 0 : usable - reserve;
        if (expected < -1) throw new ZipReviewFailure("The selected ZIP reported an invalid length.", null);
        String lowSpace = "Not enough internal space to check this ZIP. Free space or choose an extracted game folder.";
        long known = Math.max(0, expected);
        if (known > limit || limit == 0) throw new BuildWorkspaceFiles.Full(lowSpace,
                BuildWorkspaceFiles.plusReserve(known, PlainGameInput.STAGING_SPACE));
        java.nio.file.Path staged;
        try { staged = java.nio.file.Files.createTempFile(cache, "game-zip-check-", ".tmp"); }
        catch (IOException | SecurityException failure) {
            throw new ZipReviewFailure("Could not create private ZIP review storage. Check internal space.", failure);
        }
        try {
            InputStream opened;
            try { opened = input.open(); }
            catch (IOException | SecurityException failure) {
                throw new ZipReviewFailure("Could not open the selected ZIP. Choose it again or reconnect its drive.", failure);
            }
            if (opened == null) throw new ZipReviewFailure("Could not open the selected ZIP. Choose it again or reconnect its drive.", null);
            try (var stream = opened; var out = java.nio.file.Files.newOutputStream(staged)) {
                byte[] chunk = new byte[256 * 1024];
                long total = 0;
                for (int count; (count = stream.read(chunk)) != -1;) {
                    check.check();
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("ZIP check interrupted.");
                    if (count == 0) throw new IOException("Game archive provider stopped responding.");
                    if (count > limit - total) throw new BuildWorkspaceFiles.Full(lowSpace,
                            BuildWorkspaceFiles.plusReserve(total + count, PlainGameInput.STAGING_SPACE));
                    out.write(chunk, 0, count);
                    total += count;
                }
                PlainGameInput.requireLength(expected, total);
            } catch (BuildWorkspaceFiles.Full | java.io.InterruptedIOException terminal) { throw terminal; }
            catch (IOException | SecurityException failure) {
                throw new ZipReviewFailure("The selected ZIP could not be copied or changed size; choose it again.", failure);
            }
            java.util.zip.ZipFile openedZip;
            try { openedZip = new java.util.zip.ZipFile(staged.toFile()); }
            catch (IOException | SecurityException malformed) {
                throw new ZipReviewFailure("Choose a complete, unencrypted ZIP or ZIP-based VPK. Split archives, 7Z and RAR are unsupported.", malformed);
            }
            try (var zip = openedZip) {
                return reader.read(zip); // semantic rejection is not retried
            } catch (BuildWorkspaceFiles.Full full) {
                throw new BuildWorkspaceFiles.Full(full.getMessage(),
                        BuildWorkspaceFiles.plusReserve(java.nio.file.Files.size(staged), full.required));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(staged);
        }
    }

    record BuildFileCheck(VitaExecutable executable, boolean linkedPackage, boolean deferred) {}

    BuildFileCheck checkBuildFile(Uri source, String titleId, boolean packageSupport,
                                  boolean requireMetadata) throws IOException {
        byte[] header;
        try (InputStream stream = input(source)) {
            header = StreamReads.read(stream, 0x60);
        } catch (IOException | SecurityException inaccessible) {
            throw new IOException("The selected file cannot be read. Choose it again or reconnect its drive.");
        }
        if (header.length >= 4 && header[0] == 0x7f && header[1] == 'P' && header[2] == 'K' && header[3] == 'G') {
            if (!packageSupport) throw new IOException("This builder needs a decrypted game folder or ZIP, not a PKG.");
            String found = header.length < 0x60 ? "" : new String(header, 0x37, 9, StandardCharsets.US_ASCII);
            if (!HostedBuild.validTitle(found)) throw new IOException("This file has no recognized Vita PKG title ID.");
            if (!titleId.equals(found)) {
                throw new IOException(context.getString(R.string.build_game_wrong_title, found, titleId));
            }
            return new BuildFileCheck(VitaExecutable.PFS, true, false);
        }
        if (header.length < 4 || header[0] != 'P' || header[1] != 'K' || header[2] != 3 || header[3] != 4) {
            throw new IOException("Choose a readable game ZIP containing the extracted game files.");
        }
        VitaExecutable executable = readBuildZip(source, zip -> BuildSourceInfo.checkZip(zip, titleId, requireMetadata));
        if (executable == VitaExecutable.PFS) {
            if (!packageSupport) throw new IOException(context.getString(R.string.build_game_pfs));
        } else executable.requireUsable(context, packageSupport);
        return new BuildFileCheck(executable, false, false);
    }

    byte[] folderMetadata(Uri source) throws IOException {
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        return folderMetadata(children(root));
    }

    private byte[] folderMetadata(List<Child> contents) throws IOException {
        for (Child folder : contents) {
            if (!folder.directory() || !folder.name().equalsIgnoreCase("sce_sys")) continue;
            for (Child file : children(folder.uri())) {
                if (file.name().equalsIgnoreCase("param.sfo") && !file.directory()) {
                    try (InputStream metadata = input(file.uri())) {
                        return StreamReads.read(metadata, 128 * 1024);
                    }
                }
            }
        }
        throw new IOException(context.getString(R.string.build_game_metadata_missing));
    }

    /** Fast read-only recheck; full content validation happens in the locked build. */
    boolean queuedSourceReadable(Uri source, boolean allowFolder) {
        if (source == null) return false;
        try {
            if (allowFolder && buildFolder(source)) {
                Uri root = isTreeSelection(source) ? treeDocument(source) : source;
                return directory(children(root), "sce_sys") != null;
            }
            try (var stream = input(source)) { return stream.read() >= 0; }
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    boolean buildFolder(Uri source) throws IOException {
        return updateFolder(source);
    }

    VitaExecutable checkBuildFolder(Uri source, String title, boolean canPrepareSelf) throws IOException {
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        List<Child> contents = children(root);
        String foundTitle = readSfoTitleId(folderMetadata(contents));
        if (foundTitle.isEmpty()) throw new IOException(context.getString(R.string.build_game_metadata_missing));
        if (!title.equals(foundTitle)) {
            throw new IOException(context.getString(R.string.build_game_wrong_title, foundTitle, title));
        }
        if (directory(contents, "sce_pfs") != null) {
            if (canPrepareSelf) return VitaExecutable.PFS;
            throw new IOException(context.getString(R.string.build_game_pfs));
        }
        VitaExecutable executable = VitaExecutable.inspect(name -> {
            for (Child file : contents) {
                if (!file.directory() && name.equals(file.name())) return input(file.uri());
            }
            return null;
        });
        if (executable == VitaExecutable.SELF && !canPrepareSelf) {
            for (Child file : contents) {
                if (file.directory() || !"eboot.bin".equals(file.name())) continue;
                try (var stream = input(file.uri())) {
                    executable = switch (PlainVitaSelf.inspect(stream, file.size())) {
                        case CONTIGUOUS -> VitaExecutable.PLAIN_SELF;
                        case ENCRYPTED -> VitaExecutable.ENCRYPTED_SELF;
                        case UNSUPPORTED -> VitaExecutable.UNSUPPORTED_SELF;
                    };
                }
                if (executable == VitaExecutable.PLAIN_SELF) return executable;
                break;
            }
        }
        executable.requireUsable(context, canPrepareSelf);
        return executable;
    }

    record ContentSource(Uri uri, boolean directory, GameUpdateReview.Revision update,
                         VitaAddons.Metadata addon) {
        String title() { return update != null ? update.title() : addon.title(); }
        boolean isUpdate() { return update != null; }
    }
    record ContentScan(List<ContentSource> sources, int unreadable) {}
    private static final class ContentScanBudget {
        int entries, unreadable;
        final Set<String> directories = new HashSet<>();
        final Map<String, ContentSource> sources = new LinkedHashMap<>();
    }

    ContentSource inspectInstallContent(Uri uri, boolean directory) throws IOException {
        return inspectInstallContent(uri, directory, false);
    }

    private ContentSource inspectInstallContent(Uri uri, boolean directory, boolean directOnly) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()))
            throw new IOException("Choose local game content through Android's file picker.");
        if (directory) {
            byte[] metadata=folderMetadata(uri);
            var update=GameUpdateReview.read(metadata);
            if(update!=null&&"gp".equals(update.category()))return new ContentSource(uri,true,update,null);
            var addon = VitaAddons.metadata(metadata);
            if (addon == null) throw new IOException("No matching add-on metadata in the folder.");
            return new ContentSource(uri, true, null, addon);
        }
        byte[] magic;
        try (var input = input(uri)) { magic = StreamReads.read(input, 4); }
        if (Arrays.equals(magic, new byte[]{127, 'P', 'K', 'G'})) {
            var update = updateMetadata(uri);
            if (update == null || !"gp".equals(update.category()))
                throw new IOException("This PKG is not a readable game update.");
            return new ContentSource(uri, false, update, null);
        }
        if (!Arrays.equals(magic, new byte[]{'P', 'K', 3, 4}))
            throw new IOException("Choose a game update PKG or a DLC folder/ZIP.");
        byte[] sfo;
        if (directOnly) {
            // Folder scans never spool a potentially multi-gigabyte ZIP just to read SFO.
            try (var descriptor = resolver.openFileDescriptor(uri, "r")) {
                if (descriptor == null) throw new IOException("ZIP unavailable.");
                try (var zip = new java.util.zip.ZipFile("/proc/self/fd/" + descriptor.getFd())) {
                    sfo = addonZipMetadata(zip);
                }
            }
        } else sfo = readBuildZip(uri, LibraryFiles::addonZipMetadata);
        var addon = VitaAddons.metadata(sfo);
        if (addon == null) throw new IOException("This ZIP is not a matching DLC add-on.");
        return new ContentSource(uri, false, null, addon);
    }

    private static byte[] addonZipMetadata(java.util.zip.ZipFile zip) throws IOException {
        if (zip.size() > 16384) throw new IOException("Too many DLC archive entries.");
        var found = zip.stream().filter(e -> e.getName().equals("sce_sys/param.sfo") && !e.isDirectory())
                .limit(2).collect(java.util.stream.Collectors.toList());
        if (found.size() != 1 || found.get(0).getSize() < 0 || found.get(0).getSize() > 128 * 1024)
            throw new IOException("Choose one DLC ZIP containing sce_sys/param.sfo.");
        var entry = found.get(0);
        byte[] blob;
        try (var input = zip.getInputStream(entry)) { blob = StreamReads.read(input, 128 * 1024 + 1); }
        var crc = new java.util.zip.CRC32();
        crc.update(blob);
        if (blob.length != entry.getSize() || crc.getValue() != entry.getCrc())
            throw new IOException("The DLC metadata failed ZIP integrity verification.");
        return blob;
    }

    ContentScan scanInstallFolder(Uri tree) throws IOException {
        if (!isTreeSelection(tree)) throw new IOException("Choose the content folder.");
        var budget = new ContentScanBudget();
        scanContentDirectory(treeDocument(tree), 3, budget);
        return new ContentScan(List.copyOf(budget.sources.values()), budget.unreadable);
    }

    ContentScan scanLinkedContent(Vita3kSource source)throws IOException{
        if(source==null)return new ContentScan(List.of(),0);
        var budget=new ContentScanBudget();
        if(source.dlc()!=null)scanContentDirectory(source.dlc(),3,budget);
        if(source.updates()!=null)scanContentDirectory(source.updates(),2,budget);
        // A category chosen separately must not import the other category.
        return new ContentScan(budget.sources.values().stream().filter(item->item.isUpdate()?source.updates()!=null:source.dlc()!=null).collect(StreamLists.immutable()),budget.unreadable);
    }

    private void recordContent(ContentScanBudget budget, ContentSource source) throws IOException {
        budget.sources.putIfAbsent(source.uri().toString(), source);
        if (budget.sources.size() > 128)
            throw new IOException("Too many content candidates. Choose a smaller folder.");
    }

    private void scanContentDirectory(Uri folder, int depth, ContentScanBudget budget) throws IOException {
        if (!budget.directories.add(identity(folder)) || protectedPath(folder)) return;
        List<Child> items = children(folder, true);
        budget.entries += items.size();
        if (budget.entries > 2048) throw new IOException("Choose a smaller content folder (2,048 entry limit).");
        // A discovered add-on is one source; don't scan its internal payload.
        byte[] sfo = null;
        if (items.stream().anyMatch(c -> c.directory() && "sce_sys".equalsIgnoreCase(c.name()))) {
            try { sfo = folderMetadata(items); }
            catch (IOException | RuntimeException unreadable) { budget.unreadable++; return; }
        }
        if (sfo != null) {
            var update=GameUpdateReview.read(sfo);
            if(update!=null&&"gp".equals(update.category()))recordContent(budget,new ContentSource(folder,true,update,null));
            else{
                var addon=VitaAddons.metadata(sfo);
                if(addon!=null)recordContent(budget,new ContentSource(folder,true,null,addon));
            }
            return;
        }
        for (Child child : items) {
            String name = child.name() == null ? "" : child.name().toLowerCase(Locale.ROOT);
            if (child.directory() && depth > 0 && !name.startsWith(".") && !name.equals("savedata")
                    && !name.equals("android") && !name.equals("license")) {
                scanContentDirectory(child.uri(), depth - 1, budget);
            } else if (!child.directory() && (name.endsWith(".pkg") || name.endsWith(".zip"))) {
                ContentSource source;
                try { source = inspectInstallContent(child.uri(), false, true); }
                catch (IOException | RuntimeException ignored) { budget.unreadable++; continue; }
                recordContent(budget, source);
            }
        }
    }

    record DlcSource(Uri uri, String name, boolean directory) {}

    List<DlcSource> dlcSources(String titleId) {
        Map<String, DlcSource> found = new LinkedHashMap<>();
        for (Folder folder : folders()) {
            if (folder.kind() == Kind.DLC) scanDlc(treeDocument(folder.uri()), titleId, 3, found);
        }
        Vita3kSource vita3k = vita3kSource();
        if (vita3k != null && vita3k.dlc() != null) {
            try {
                Uri title = directory(vita3k.dlc(), titleId);
                if (title != null) scanDlc(title, titleId, 2, found);
            } catch (IOException | RuntimeException ignored) {
                // Keep DLC from the other locations if the Vita3K source is disconnected.
            }
        }
        return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(found.values()));
    }

    private void scanDlc(Uri directory, String titleId, int depth, Map<String, DlcSource> found) {
        try {
            if (protectedPath(directory)) return;
            String name = VitaAddons.matchingId(folderMetadata(directory), titleId);
            if (name != null) {
                found.putIfAbsent(name, new DlcSource(directory, name, true));
                return;
            }
        } catch (IOException | RuntimeException ignored) {
            // Containers and unrelated entries have no add-on metadata of their own.
        }
        try {
            for (Child child : children(directory)) {
                if (child.directory() && depth > 0 && !child.name().startsWith(".")) {
                    scanDlc(child.uri(), titleId, depth - 1, found);
                } else if (!child.directory() && child.name().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    try (var descriptor = resolver.openFileDescriptor(child.uri(), "r")) {
                        if (descriptor == null) continue;
                        try (var zip = new java.util.zip.ZipFile("/proc/self/fd/" + descriptor.getFd())) {
                            var entry = zip.getEntry("sce_sys/param.sfo");
                            if (entry == null || entry.getSize() > 128 * 1024) continue;
                            try (InputStream contents = zip.getInputStream(entry)) {
                                String name = VitaAddons.matchingId(StreamReads.read(contents, 128 * 1024), titleId);
                                if (name != null) found.putIfAbsent(name,
                                        new DlcSource(child.uri(), name, false));
                            }
                        }
                    } catch (IOException | RuntimeException ignored) {
                        // An unreadable or non-seekable ZIP is still available through the manual picker.
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Other registered folders remain usable when this location is disconnected.
        }
    }

    private static byte[] readPrefix(InputStream input, int limit) throws IOException {
        byte[] buffer = new byte[limit];
        int offset = 0;
        while (offset < limit) {
            int count = input.read(buffer, offset, limit - offset);
            if (count < 0) break;
            offset += count;
        }
        return offset == limit ? buffer : Arrays.copyOf(buffer, offset);
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    private String fingerprint(Uri uri) throws IOException {
        MessageDigest digest = sha256();
        try (DigestInputStream input = new DigestInputStream(input(uri), digest)) {
            byte[] buffer = new byte[128 * 1024];
            while (input.read(buffer) != -1) {
                // DigestInputStream accounts for the bytes as they are read.
            }
        }
        return Arrays.toString(digest.digest());
    }

    boolean writable(Item item) {
        String id = DocumentsContract.getDocumentId(item.uri());
        if (insideLinkedVita3k(item.uri())) return false;
        boolean access = resolver.getPersistedUriPermissions().stream().anyMatch(permission -> {
            Uri uri = permission.getUri();
            if (!permission.isWritePermission() || !item.uri().getAuthority().equals(uri.getAuthority())) return false;
            if (DocumentsContract.isTreeUri(item.uri()) && DocumentsContract.isTreeUri(uri)) {
                return DocumentsContract.getTreeDocumentId(item.uri()).equals(DocumentsContract.getTreeDocumentId(uri));
            }
            return uri.equals(item.uri());
        });
        if (!access) return false;
        try (Cursor cursor = resolver.query(item.uri(), new String[]{Document.COLUMN_FLAGS}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() && (cursor.getInt(0) & Document.FLAG_SUPPORTS_DELETE) != 0
                    && !id.isEmpty();
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static boolean protectedPath(Uri uri) {
        String path = DocumentsContract.getDocumentId(uri).toLowerCase(Locale.ROOT).replace(':', '/');
        for (String segment : path.split("/")) {
            if (segment.equals("savedata") || segment.equals("save") || segment.equals("saves")) return true;
        }
        return false;
    }

    private static boolean managedFile(Item item) {
        String name = item.name().toLowerCase(Locale.ROOT);
        return !item.directory() && (name.endsWith(".pkg") || name.endsWith(".apk")) && !protectedPath(item.uri());
    }

    // Only consider byte-identical PKGs or APKs, and never offer a directory or save to delete.
    List<Duplicate> duplicates(List<Item> items) throws IOException {
        Set<Long> seen = new HashSet<>();
        Set<Long> repeated = new HashSet<>();
        for (Item item : items) {
            if (managedFile(item) && item.size() > 0 && !seen.add(item.size())) repeated.add(item.size());
        }
        Map<String, Item> originals = new HashMap<>();
        List<Duplicate> matches = new ArrayList<>();
        for (Item item : items) {
            if (!managedFile(item) || !repeated.contains(item.size())) continue;
            String extension = item.name().toLowerCase(Locale.ROOT);
            String key = extension.substring(extension.lastIndexOf('.')) + fingerprint(item.uri());
            Item original = originals.putIfAbsent(key, item);
            if (original != null && writable(item)) matches.add(new Duplicate(original, item));
        }
        return matches;
    }

    void deleteDuplicate(Duplicate match) throws IOException {
        if (!managedFile(match.keep()) || !managedFile(match.copy())
                || identity(match.keep().uri()).equals(identity(match.copy().uri())) || !writable(match.copy())) {
            throw new IOException("These files are not eligible for duplicate removal.");
        }
        if (!fingerprint(match.keep().uri()).equals(fingerprint(match.copy().uri()))) {
            throw new IOException("The copies have changed. Run the duplicate check again.");
        }
        if (!DocumentsContract.deleteDocument(resolver, match.copy().uri())) throw new IOException("Could not remove the copy.");
    }

    private long moveSize(Uri uri) throws IOException {
        try (Cursor row = resolver.query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (row == null || !row.moveToFirst()) throw new IOException("File size is unavailable.");
            return row.isNull(0) ? -1 : row.getLong(0);
        }
    }

    // Read back and verify the copy before asking the document provider to remove the source.
    boolean move(Item item, Uri destination) throws IOException {
        if (!managedFile(item) || !writable(item) || protectedPath(treeDocument(destination))) {
            throw new IOException("Choose a writable PKG or APK outside save folders.");
        }
        Uri folder = treeDocument(destination);
        if (overlapsVita3k(folder)) throw new IOException("Vita3K is a read-only source. Choose another destination.");
        for (Child child : children(folder)) {
            if (child.name().equalsIgnoreCase(item.name())) {
                throw new IOException("The destination already contains a file with this name.");
            }
        }
        long advertised = moveSize(item.uri());
        Uri copy = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", item.name());
        if (copy == null) throw new IOException("The destination could not create the file.");
        if (identity(copy).equals(identity(item.uri()))) throw new IOException("Choose a different destination.");
        boolean verified = false;
        String checksum;
        long copied;
        try {
            MessageDigest digest = sha256();
            try (DigestInputStream input = new DigestInputStream(input(item.uri()), digest);
                 OutputStream output = resolver.openOutputStream(copy, "w")) {
                if (output == null) throw new IOException("The destination could not open the file.");
                copied = StorageCopy.transfer(input, output, item.size() > 0 ? item.size() : -1, advertised);
            }
            checksum = Arrays.toString(digest.digest());
            StorageCopy.checkSize(copied, moveSize(copy));
            verified = checksum.equals(fingerprint(copy));
            if (!verified) throw new IOException("The copied file did not verify. The original was kept.");
        } finally {
            if (!verified) {
                try { DocumentsContract.deleteDocument(resolver, copy); }
                catch (IOException | RuntimeException ignored) { /* Keep the original. */ }
            }
        }
        addFolder(item.name().toLowerCase(Locale.ROOT).endsWith(".apk") ? Kind.BUILD : Kind.GAME, destination, false);
        try {
            try (var source = new DigestInputStream(input(item.uri()), sha256())) {
                long current = moveSize(item.uri());
                StorageCopy.transfer(source, null, copied, current);
                if (copied == 0 || (current <= 0 && advertised <= 0 && item.size() <= 0)
                        || !checksum.equals(Arrays.toString(source.getMessageDigest().digest()))) return false;
            }
            StorageCopy.checkSize(copied, moveSize(item.uri()));
            boolean removed = DocumentsContract.deleteDocument(resolver, item.uri());
            if (removed) {
                List<String> imports = entries("imports");
                if (imports.remove(item.uri().toString())) {
                    storage.edit().putString("imports", String.join("\n", imports)).apply();
                }
            }
            return removed;
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }
}
