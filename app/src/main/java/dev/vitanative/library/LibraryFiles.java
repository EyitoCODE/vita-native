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

final class LibraryFiles {
    enum Kind {
        GAME("Game folder"), BUILD("Build folder"), FRONTEND("Frontend folder");
        final String label;
        Kind(String label) { this.label = label; }
    }

    record Item(Uri uri, String name, String titleId, long size, boolean directory) {
        String description() { return titleId.isEmpty() ? name : name + "  ·  " + titleId; }
    }
    record Folder(Kind kind, Uri uri) {}
    record Duplicate(Item keep, Item copy) {}
    record Scan(List<Item> items, int inaccessible) {}
    private record Child(Uri uri, String name, long size, boolean directory) {}
    private final ContentResolver resolver;
    private final SharedPreferences storage;

    LibraryFiles(Context context) {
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
        List<String> values = entries(key);
        values.remove(uri.toString());
        if (first) values.add(0, uri.toString());
        else values.add(uri.toString());
        storage.edit().putString(key, String.join("\n", values)).apply();
    }

    void addFolder(Kind kind, Uri uri, boolean primary) {
        register(kind.name(), uri, primary);
    }

    void removeFolder(Folder folder) {
        String key = folder.kind().name();
        List<String> values = entries(key);
        values.remove(folder.uri().toString());
        storage.edit().putString(key, String.join("\n", values)).apply();
    }

    void addImport(Uri uri) { register("imports", uri, false); }

    Uri primary(Kind kind) {
        List<String> values = entries(kind.name());
        return values.isEmpty() ? null : Uri.parse(values.get(0));
    }

    static Uri treeDocument(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }

    static String path(Uri tree) { return DocumentsContract.getTreeDocumentId(tree); }

    Scan scan() {
        Map<String, Item> found = new LinkedHashMap<>();
        int unavailable = 0;
        for (Folder folder : folders()) {
            if (folder.kind() == Kind.FRONTEND) continue;
            try {
                scanFolder(folder.kind(), treeDocument(folder.uri()), 2, found);
            } catch (IOException | RuntimeException error) {
                unavailable++;
            }
        }
        for (String uri : entries("imports")) {
            try {
                add(found, inspect(Uri.parse(uri)));
            } catch (IOException | RuntimeException error) {
                unavailable++;
            }
        }
        return new Scan(List.copyOf(found.values()), unavailable);
    }

    private static String identity(Uri uri) {
        return uri.getAuthority() + "/" + DocumentsContract.getDocumentId(uri);
    }

    private void add(Map<String, Item> found, Item item) {
        found.putIfAbsent(identity(item.uri()), item);
    }

    private void scanFolder(Kind kind, Uri folder, int depth, Map<String, Item> found) throws IOException {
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
                    scanFolder(kind, child.uri(), depth - 1, found);
                }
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
            if (relative >= 0 && relative <= bytes.length - values - 9 && sfo.getInt(entry + 4) >= 9) {
                int start = values + relative;
                int end = start;
                int length = Math.min(sfo.getInt(entry + 4), bytes.length - start);
                while (end < start + length && bytes[end] != 0) end++;
                return new String(bytes, start, end - start, StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    record Entry(Game game, android.graphics.drawable.Drawable artwork) {}

    List<Entry> entries() {
        Map<String, Entry> games = new LinkedHashMap<>();
        for (Game game : Game.SUPPORTED) games.put(game.titleId(), new Entry(game, null));
        for (Item item : scan().items()) {
            if (item.titleId().isEmpty()) continue;
            String name = item.name();
            android.graphics.drawable.Drawable artwork = null;
            if (item.directory()) {
                try {
                    for (Child folder : children(item.uri())) {
                        if (!folder.name().equalsIgnoreCase("sce_sys") || !folder.directory()) continue;
                        for (Child child : children(folder.uri())) {
                            if (child.name().equalsIgnoreCase("param.sfo")) {
                                try (InputStream input = input(child.uri())) {
                                    String title = readSfoString(readPrefix(input, 128 * 1024), "TITLE");
                                    if (!title.isEmpty()) name = title.replace('\n', ' ');
                                }
                            } else if (child.name().equalsIgnoreCase("icon0.png")) {
                                try (InputStream input = input(child.uri())) {
                                    android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(input);
                                    if (bitmap != null) artwork = new android.graphics.drawable.BitmapDrawable(bitmap);
                                }
                            }
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Keep the entry if metadata became unavailable after scanning.
                }
            }
            Game supported = Game.find(item.titleId());
            if (supported != null) name = supported.name();
            games.put(item.titleId(), new Entry(new Game(item.titleId(), name, ""), artwork));
        }
        return new ArrayList<>(games.values());
    }

    private List<Child> children(Uri directory) throws IOException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory));
        List<Child> found = new ArrayList<>();
        try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE}, null, null, null)) {
            if (cursor == null) throw new IOException("Folder is unavailable.");
            while (cursor.moveToNext()) {
                found.add(new Child(DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(0)),
                        cursor.getString(1), cursor.getLong(3), Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
            }
        }
        return found;
    }

    private Child metadata(Uri uri) throws IOException {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("File is unavailable.");
            return new Child(uri, cursor.getString(0), cursor.getLong(1), false);
        }
    }

    private InputStream input(Uri uri) throws IOException {
        InputStream input = resolver.openInputStream(uri);
        if (input == null) throw new IOException("File is unavailable.");
        return input;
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

    // Only consider byte-identical PKGs or APKs, and never offer a directory or save to delete.
    List<Duplicate> duplicates(List<Item> items) throws IOException {
        Set<Long> seen = new HashSet<>();
        Set<Long> repeated = new HashSet<>();
        for (Item item : items) {
            if (!item.directory() && item.size() > 0 && !seen.add(item.size())) repeated.add(item.size());
        }
        Map<String, Item> originals = new HashMap<>();
        List<Duplicate> matches = new ArrayList<>();
        for (Item item : items) {
            if (item.directory() || !repeated.contains(item.size())) continue;
            String extension = item.name().toLowerCase(Locale.ROOT);
            String key = extension.substring(extension.lastIndexOf('.')) + fingerprint(item.uri());
            Item original = originals.putIfAbsent(key, item);
            if (original != null && writable(item)) matches.add(new Duplicate(original, item));
        }
        return matches;
    }

    void deleteDuplicate(Duplicate match) throws IOException {
        if (!fingerprint(match.keep().uri()).equals(fingerprint(match.copy().uri()))) {
            throw new IOException("The copies have changed. Run the duplicate check again.");
        }
        if (!DocumentsContract.deleteDocument(resolver, match.copy().uri())) throw new IOException("Could not remove the copy.");
    }

    boolean move(Item item, Uri destination) throws IOException {
        Uri folder = treeDocument(destination);
        for (Child child : children(folder)) {
            if (child.name().equalsIgnoreCase(item.name())) {
                throw new IOException("The destination already contains a file with this name.");
            }
        }
        Uri copy = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", item.name());
        if (copy == null) throw new IOException("The destination could not create the file.");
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
