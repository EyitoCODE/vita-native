package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Read-only index of linked game trophy metadata. No linking by release label or unverified directory name. */
final class SetupLinkedTrophyDefinitions {
    private static final int MAX_METADATA = 16 * 1024 * 1024;
    record Entry(String title, String set, Uri sfo, Uri trp) {}
    private record Child(String name, Uri uri, boolean directory) {}
    private final Context context;
    private final List<Entry> entries;

    private SetupLinkedTrophyDefinitions(Context context, List<Entry> entries) {
        this.context = context;
        this.entries = entries;
    }

    static SetupLinkedTrophyDefinitions scan(Context context, Uri games) throws IOException {
        var entries = new ArrayList<Entry>();
        if (games != null) for (Child game : children(context, games, 256)) {
            if (!game.directory() || !HostedBuild.validTitle(game.name())) continue;
            Uri sys = exact(context, game.uri(), "sce_sys", true);
            if (sys == null) continue;
            Uri trophy = exact(context, sys, "trophy", true);
            if (trophy == null) continue;
            Uri sfo = exact(context, sys, "param.sfo", false);
            if (sfo == null) continue;
            byte[] metadata;
            try (var input = context.getContentResolver().openInputStream(sfo)) {
                if (input == null) continue;
                metadata = StreamReads.read(input, 65537);
            }
            if (!SetupTrophyTarget.matchesTitle(game.name(), metadata,
                    data -> LibraryFiles.readSfoString(data, "TITLE_ID"))) continue;
            for (Child set : children(context, trophy, 32)) {
                if (!set.directory() || !set.name().matches(Vita3kTrophyMerge.SET)) continue;
                Uri trp = exact(context, set.uri(), "TROPHY.TRP", false);
                if (trp != null) {
                    if (entries.size() >= 512) throw new IOException("Too many linked trophy definitions to verify.");
                    entries.add(new Entry(game.name(), set.name(), sfo, trp));
                }
            }
        }
        return new SetupLinkedTrophyDefinitions(context, List.copyOf(entries));
    }

    Entry unique(String set) {
        var candidates = entries.stream().filter(row -> row.set().equals(set)).collect(java.util.stream.Collectors.toList());
        return SetupTrophyTarget.unique(candidates);
    }

    Map<Integer, Vita3kTrophyMerge.Definition> definitions(Entry match) throws IOException {
        try (var input = context.getContentResolver().openInputStream(match.sfo())) {
            if (input == null || !SetupTrophyTarget.matchesTitle(match.title(), StreamReads.read(input, 65537),
                    data -> LibraryFiles.readSfoString(data, "TITLE_ID"))) throw new IOException("Linked game title changed.");
        }
        Path tmp = Files.createTempFile(context.getCacheDir().toPath(), "setup-trophy-definition-", ".trp");
        try {
            try (var input = context.getContentResolver().openInputStream(match.trp());
                 var output = Files.newOutputStream(tmp, StandardOpenOption.WRITE)) {
                if (input == null) throw new IOException("Linked trophy metadata is unavailable.");
                byte[] buffer = new byte[32768];
                long size = 0;
                for (int count; (count = input.read(buffer)) >= 0;) {
                    size += count;
                    if (size > MAX_METADATA) throw new IOException("Linked trophy metadata exceeds the setup limit.");
                    output.write(buffer, 0, count);
                }
            }
            return TrophyCatalog.importDefinitionsFile(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Uri exact(Context context, Uri parent, String name, boolean directory) throws IOException {
        Uri match = null;
        for (Child child : children(context, parent, 1024)) {
            if (!name.equals(child.name())) continue;
            if (match != null || child.directory() != directory) throw new IOException("Ambiguous linked game metadata.");
            match = child.uri();
        }
        return match;
    }

    private static List<Child> children(Context context, Uri parent, int max) throws IOException {
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent));
        var columns = new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE};
        var result = new ArrayList<Child>();
        var names = new java.util.HashSet<String>();
        try (var cursor = context.getContentResolver().query(query, columns, null, null, null)) {
            if (cursor == null) throw new IOException("Could not read linked game metadata.");
            while (cursor.moveToNext()) {
                if (result.size() >= max) throw new IOException("Linked game folder exceeds the setup scan limit.");
                String name = cursor.getString(1);
                if (name == null || !names.add(name)) throw new IOException("Ambiguous linked game folder.");
                result.add(new Child(name, DocumentsContract.buildDocumentUriUsingTree(parent, cursor.getString(0)),
                        DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
            }
        }
        return result;
    }
}
