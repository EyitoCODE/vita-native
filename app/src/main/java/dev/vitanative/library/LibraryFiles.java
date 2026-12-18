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
    record Vita3kSource(String app, Uri root, Uri games, Uri dlc, Uri licenses, Uri users, Uri firmware) {}
    record Vita3kSave(String user, Uri uri) {}
    record Vita3kSaveUser(String name, Uri saveDirectory, Uri userDirectory, boolean hasTrophies) {}
    record SaveImport(int copied, int existing, int unavailable) {}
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

    void addImport(Uri uri) { register("imports", uri, false); }

    boolean usesUri(String uri) {
        Vita3kSource source = vita3kSource();
        if (source != null && source.root().toString().equals(uri)) return true;
        if (entries("imports").contains(uri)) return true;
        return folders().stream().anyMatch(folder -> folder.uri().toString().equals(uri));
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

    private boolean insideLinkedVita3k(Uri document) {
        Vita3kSource source = vita3kSource();
        return source != null && contains(resolver, treeDocument(source.root()), document);
    }

    // Older installs with registered sources already completed the equivalent of setup.
    boolean needsSetup() {
        if (storage.contains("setup_complete")) return !storage.getBoolean("setup_complete", false);
        boolean firstRun = folders().isEmpty() && entries("imports").isEmpty() && vita3kSource() == null;
        storage.edit().putBoolean("setup_complete", !firstRun).apply();
        return firstRun;
    }

    void finishSetup() { storage.edit().putBoolean("setup_complete", true).apply(); }
    void restartSetup() { storage.edit().putBoolean("setup_complete", false).apply(); }

    Vita3kSource vita3kSource() {
        var settings = storage.getAll();
        Uri root = storedUri(settings, "vita3k_root");
        if (root == null) return null;
        return new Vita3kSource((String) settings.get("vita3k_app"), root, storedUri(settings, "vita3k_games"),
                storedUri(settings, "vita3k_dlc"), storedUri(settings, "vita3k_licenses"),
                storedUri(settings, "vita3k_users"), storedUri(settings, "vita3k_firmware"));
    }

    private static Uri storedUri(Map<String, ?> settings, String key) {
        return settings.get(key) instanceof String value ? Uri.parse(value) : null;
    }

    void setVita3kSource(Vita3kSource source) {
        storage.edit().putString("vita3k_app", source == null ? null : source.app())
                .putString("vita3k_root", source == null ? null : string(source.root()))
                .putString("vita3k_games", source == null ? null : string(source.games()))
                .putString("vita3k_dlc", source == null ? null : string(source.dlc()))
                .putString("vita3k_licenses", source == null ? null : string(source.licenses()))
                .putString("vita3k_users", source == null ? null : string(source.users()))
                .putString("vita3k_firmware", source == null ? null : string(source.firmware())).apply();
    }

    private static String string(Uri uri) { return uri == null ? null : uri.toString(); }

    // Keep the tree URI for its persisted grant and derive child document URIs for the recognized Vita folders.
    Vita3kSource inspectVita3k(Uri tree, String app) throws IOException {
        if (!isTreeSelection(tree)) throw new IOException("Choose the Vita3K storage folder.");
        Uri root = treeDocument(tree);
        Vita3kPaths paths = findVita3kStorage(root, 3);
        if (paths == null) throw new IOException("No ux0 folder found. Choose the Vita3K storage folder or ux0 itself.");
        List<Child> contents = children(paths.ux0());
        Uri firmware = firmwareInput(paths.storage());
        if (firmware == null && !root.equals(paths.storage())) firmware = firmwareInput(root);
        return new Vita3kSource(app, tree, directory(contents, "app"), directory(contents, "addcont"),
                directory(contents, "license"), directory(contents, "user"), firmware);
    }

    private Uri firmwareInput(Uri folder) throws IOException {
        List<Child> contents = children(folder);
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
        for (Child child : children(system)) if (!child.directory()) modules.put(child.name(), child.uri());
        for (Child child : children(graphics)) if (!child.directory()) modules.putIfAbsent(child.name(), child.uri());
        return modules;
    }

    private Vita3kPaths findVita3kStorage(Uri folder, int depth) throws IOException {
        List<Child> contents = children(folder);
        Uri ux0 = directory(contents, "ux0");
        if (ux0 != null) return new Vita3kPaths(folder, ux0);
        String id = DocumentsContract.getDocumentId(folder);
        String name = id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
        if ("ux0".equalsIgnoreCase(name) || directory(contents, "app") != null
                && (directory(contents, "user") != null || directory(contents, "license") != null
                || directory(contents, "addcont") != null)) return new Vita3kPaths(folder, folder);
        if (depth > 0) {
            for (String wrapper : List.of("vita", "fs", "files", "portable")) {
                Uri next = directory(contents, wrapper);
                Vita3kPaths found = next == null ? null : findVita3kStorage(next, depth - 1);
                if (found != null) return found;
            }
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
        for (Child user : children(source.users())) {
            if (!user.directory() || !user.name().matches("[0-9]{1,8}")) continue;
            if (users.size() >= 64) throw new IOException("Too many emulator users to choose safely.");
            Uri saves = directory(user.uri(), "savedata");
            Uri trophies = directory(directory(user.uri(), "trophy"), "data");
            if (saves != null || trophies != null) users.add(new Vita3kSaveUser(user.name(), saves, user.uri(), trophies != null));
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

    // Setup seeds missing title saves only. HostedSaves makes the absence check while holding the same lock as the game.
    SaveImport importVita3kSaves(Vita3kSaveUser user) throws IOException {
        int copied = 0;
        int existing = 0;
        int unavailable = 0;
        for (Child save : children(user.saveDirectory())) {
            if (!save.directory() || !save.name().matches("PCS[A-I][0-9]{5}")) continue;
            try {
                var target = new HostedSaves(context.getFilesDir(), save.name());
                if (target.importFolderIfMissing((stage, bytes, entries) ->
                        copyTree(save.uri(), stage, bytes, entries, size -> {}))) {
                    copied++;
                    VitaNativeStorage.syncSaves(context, save.name(), 0);
                }
                else existing++;
            } catch (IOException | SecurityException error) {
                unavailable++;
                android.util.Log.w("VitaNativeFiles", "Could not import save for " + save.name(), error);
            }
        }
        return new SaveImport(copied, existing, unavailable);
    }

    private final ThreadLocal<LibraryFolderHealth> folderHealth = new ThreadLocal<>();

    Scan scan() {
        Map<String, Item> found = new LinkedHashMap<>();
        var health = new LibraryFolderHealth();
        folderHealth.set(health);
        try {
            List<Folder> sources = folders();
            Vita3kSource vita3k = vita3kSource();
            if (vita3k != null && vita3k.games() != null) sources.add(new Folder(Kind.GAME, vita3k.games()));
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
            for (String uri : entries("imports")) {
                try {
                    add(found, inspect(Uri.parse(uri)));
                } catch (IOException | RuntimeException error) {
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
                    // Ignore incomplete dumps discovered during a scan.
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
        return inspectPkg(chosen);
    }

    private Item inspectFolder(Uri root) throws IOException {
        for (Child sub : children(root)) {
            if (!sub.directory() || !sub.name().equalsIgnoreCase("sce_sys")) continue;
            for (Child file : children(sub.uri())) {
                if (!file.name().equalsIgnoreCase("param.sfo")) continue;
                try (InputStream input = input(file.uri())) {
                    String id = readSfoTitleId(readPrefix(input, 128 * 1024));
                    if (id.matches("PCS[A-I][0-9]{5}")) {
                        Child meta = metadata(root);
                        return new Item(root, meta.name(), id, 0, true);
                    }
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
        return GameUpdateReview.read(packageSfo(uri));
    }

    // PKG info entry 14 points to the plain SFO. Never load the game payload during a scan.
    private byte[] packageSfo(Uri uri) throws IOException {
        try (var fd = resolver.openFileDescriptor(uri, "r")) {
            if (fd == null) return null;
            try (var file = new java.io.RandomAccessFile("/proc/self/fd/" + fd.getFd(), "r")) {
                if (file.readInt() != 0x7f504b47) return null;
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
            }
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

    record Entry(Game game, android.graphics.drawable.Drawable artwork, Uri source, boolean localSource) {
        Entry(Game game, android.graphics.drawable.Drawable artwork) { this(game, artwork, null, false); }
    }
    record Patch(Uri uri, String version) {}
    record Catalog(List<Entry> entries, LibraryFolderHealth.Counts health, Map<String,Patch> updates) {}

    private static int versionNumber(String value) {
        if (value == null || !value.matches("[0-9]{1,4}\\.[0-9]{1,2}")) return -1;
        String[] parts = value.split("\\.");
        return Integer.parseInt(parts[0])*100 + Integer.parseInt(parts[1])*(parts[1].length()==1 ? 10 : 1);
    }

    private Entry enrich(Entry entry) {
        Game game = entry.game();
        String id = game.titleId();
        if (!HostedBuild.validTitle(id)) return entry;
        var meta = context.getSharedPreferences("local_catalog", Context.MODE_PRIVATE);
        String label = game.name(), version = game.version();
        if (label.equals(id) || label.isEmpty()) label = meta.getString(id+".title",id);
        if (version.isEmpty()) version = meta.getString(id+".version","");
        if (!label.equals(meta.getString(id+".title","")) || !version.equals(meta.getString(id+".version","")))
            meta.edit().putString(id+".title",label).putString(id+".version",version).apply();
        var custom = CustomCovers.load(context, id);
        if (custom != null) return new Entry(new Game(id,label,version),custom,entry.source(),entry.localSource());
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
        return new Entry(new Game(id,label,version),art,entry.source(),entry.localSource());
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
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
        bounds.inJustDecodeBounds = false;
        bounds.inSampleSize = 1;
        int edge = Math.max(bounds.outWidth, bounds.outHeight);
        while (edge / bounds.inSampleSize > 256) bounds.inSampleSize *= 2;
        return true;
    }

    // Merge known titles, discovered sources, and installed experimental builds using title ID as the catalog key.
    private final ThreadLocal<Map<Uri, List<Child>>> scanFolders = new ThreadLocal<>();

    Catalog catalog() {
        scanFolders.set(new HashMap<>());
        if (catalogIcons != null) catalogIcons.beginScan();
        try {
            return buildCatalog();
        } finally {
            scanFolders.remove();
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
                                try (InputStream input = input(child.uri())) {
                                    byte[] sfo = readPrefix(input, 128 * 1024);
                                    String title = displayTitle(sfo);
                                    if (!title.isEmpty()) name = title;
                                    version = readSfoString(sfo, "APP_VER");
                                }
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
        includeHostedExperiments(games);
        patches.entrySet().removeIf(pair -> {
            Entry base = games.get(pair.getKey());
            return base == null || versionNumber(base.game().version()) < 0 ||
                    versionNumber(pair.getValue().version()) <= versionNumber(base.game().version());
        });
        games.replaceAll((id,entry) -> enrich(entry));
        return new Catalog(new ArrayList<>(games.values()), scan.health(), patches);
    }

    private static String displayTitle(byte[] sfo) {
        String title = readSfoString(sfo,"TITLE").trim();
        for (int i=0; title.isEmpty() && i<30; i++)
            title = readSfoString(sfo,"TITLE_" + (i < 10 ? "0" : "") + i).trim();
        return title.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
    }

    private void includeHostedExperiments(Map<String, Entry> games) {
        if (!HostedBuild.experimentalEnabled(context)) return;
        var titles = new java.io.File(context.getFilesDir(), "games").listFiles(java.io.File::isDirectory);
        if (titles == null) return;
        for (var titleDirectory : titles) {
            String id = titleDirectory.getName();
            if (!HostedBuild.validTitle(id)) continue;
            var build = new HostedBuild(context, id);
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
        var cache = scanFolders.get();
        if (cache != null && cache.containsKey(directory)) return cache.get(directory);
        List<Child> found = new ArrayList<>();
        var listing = LibraryFolderHealth.Listing.COMPLETE;
        try {
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory));
            try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE}, null, null, null)) {
                if (cursor == null) throw new IOException("Folder is unavailable.");
                if (cache != null || folderHealth.get() != null) {
                    var flags = cursor.getExtras();
                    if (flags != null) listing = LibraryFolderHealth.listing(
                            flags.getBoolean(DocumentsContract.EXTRA_LOADING),
                            flags.getString(DocumentsContract.EXTRA_ERROR) != null);
                }
                while (cursor.moveToNext()) {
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
        Uri root = isTreeSelection(source) ? treeDocument(source) : source;
        copyDirectory(root, destination, 0, new long[2], limit, entryLimit, progress, new byte[64 * 1024]);
    }

    private void copyDirectory(Uri source, java.nio.file.Path destination, int depth, long[] totals, long limit,
                               int entryLimit, java.util.function.LongConsumer progress, byte[] buffer) throws IOException {
        if (depth > 32) throw new IOException("The selected folder is nested too deeply.");
        for (Child entry : children(source)) {
            if (++totals[0] > entryLimit) throw new IOException("Too many entries in the selected folder.");
            String name = entry.name();
            if (name == null || name.contains("/")) throw new IOException("Invalid document name.");
            VitaDump.validatePath(name);
            java.nio.file.Path output = destination.resolve(name);
            if (entry.directory()) {
                java.nio.file.Files.createDirectory(output);
                copyDirectory(entry.uri(), output, depth + 1, totals, limit, entryLimit, progress, buffer);
            } else {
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
                return BuildSourceInfo.identify(folderMetadata(source));
            } catch (SecurityException inaccessible) {
                throw new IOException("Cannot read that folder. Choose it again in Android's file picker.");
            }
        }
        return readBuildZip(source, BuildSourceInfo::readZip);
    }

    @FunctionalInterface
    private interface BuildZipReader<T> {
        T read(java.util.zip.ZipFile zip) throws IOException;
    }

    private <T> T readBuildZip(Uri source, BuildZipReader<T> reader) throws IOException {
        try (var descriptor = resolver.openFileDescriptor(source, "r")) {
            if (descriptor == null) throw new IOException("The selected ZIP could not be opened.");
            java.util.zip.ZipFile direct = null;
            try {
                direct = new java.util.zip.ZipFile("/proc/self/fd/" + descriptor.getFd());
            } catch (IOException | SecurityException cannotReopen) {
                // A document grant gives access to the descriptor, not necessarily its backing path.
            }
            if (direct != null) {
                try (var zip = direct) {
                    return reader.read(zip);
                }
            }
            return readBuildZipSnapshot(descriptor, reader);
        } catch (java.io.FileNotFoundException | SecurityException inaccessible) {
            throw new IOException("The selected ZIP cannot be read. Choose it again or reconnect its drive.");
        }
    }

    private <T> T readBuildZipSnapshot(android.os.ParcelFileDescriptor descriptor,
                                       BuildZipReader<T> reader) throws IOException {
        var cache = context.getCacheDir();
        long reserve = 512L * 1024 * 1024;
        long limit = Math.max(0L, cache.getUsableSpace() - reserve);
        String lowSpace = "Not enough internal space to check this ZIP. Free space or choose an extracted game folder.";
        if (descriptor.getStatSize() > limit || limit == 0) throw new IOException(lowSpace);
        var staged = java.nio.file.Files.createTempFile(cache.toPath(), "game-zip-check-", ".tmp");
        try {
            // A duplicate has independent lifetime. Nothing from this preview is imported.
            try (var stream = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    android.os.ParcelFileDescriptor.dup(descriptor.getFileDescriptor()));
                 var out = java.nio.file.Files.newOutputStream(staged)) {
                byte[] chunk = new byte[256 * 1024];
                long total = 0;
                for (int count; (count = stream.read(chunk)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new java.io.InterruptedIOException("ZIP check interrupted.");
                    }
                    if (count > limit - total) throw new IOException(lowSpace);
                    out.write(chunk, 0, count);
                    total += count;
                }
            }
            try (var zip = new java.util.zip.ZipFile(staged.toFile())) {
                return reader.read(zip);
            } catch (java.util.zip.ZipException malformed) {
                throw new IOException("The selected file is not a complete game ZIP.");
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

    boolean buildFolder(Uri source) throws IOException {
        return isTreeSelection(source) || (android.provider.DocumentsContract.isTreeUri(source)
                && !metadata(source).name().toLowerCase(Locale.ROOT).endsWith(".pkg"));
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

    // Read back and verify the copy before asking the document provider to remove the source.
    boolean move(Item item, Uri destination) throws IOException {
        if (!managedFile(item) || !writable(item) || protectedPath(treeDocument(destination))) {
            throw new IOException("Choose a writable PKG or APK outside save folders.");
        }
        Uri folder = treeDocument(destination);
        if (insideLinkedVita3k(folder)) throw new IOException("Vita3K is a read-only source. Choose another destination.");
        for (Child child : children(folder)) {
            if (child.name().equalsIgnoreCase(item.name())) {
                throw new IOException("The destination already contains a file with this name.");
            }
        }
        Uri copy = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", item.name());
        if (copy == null) throw new IOException("The destination could not create the file.");
        if (identity(copy).equals(identity(item.uri()))) throw new IOException("Choose a different destination.");
        boolean verified = false;
        String checksum;
        try {
            MessageDigest digest = sha256();
            try (DigestInputStream input = new DigestInputStream(input(item.uri()), digest);
                 OutputStream output = resolver.openOutputStream(copy, "w")) {
                if (output == null) throw new IOException("The destination could not open the file.");
                byte[] buffer = new byte[128 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
            }
            checksum = Arrays.toString(digest.digest());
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
            if (!checksum.equals(fingerprint(item.uri()))) return false;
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
