package dev.vitanative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.*;

import static dev.vitanative.library.LinkedInstalledGame.*;

/** Binds the selected catalog document to the active, explicitly granted emulator tree. */
final class LinkedVitaTree {
    private final Reader reader;
    private final String appId;
    private final LibraryFiles.Vita3kSource source;

    private LinkedVitaTree(Reader reader, String appId, LibraryFiles.Vita3kSource source) {
        this.reader = reader;
        this.appId = appId;
        this.source = source;
    }
    Reader reader() { return reader; }
    String appId() { return appId; }

    static LinkedVitaTree open(Context context, Uri selected, String title,
                               PreparedBuildRequest.Checkpoint check) throws IOException {
        try {
            check.check();
            if (!PreparedPlay.validTitle(title)) throw invalid();
            var source = new LibraryFiles(context).linkedGame(selected, title);
            var reader = new Documents(context.getContentResolver(), source.root(), check);
            String appId = directory(reader, LibraryFiles.path(source.games()), title);
            if (appId == null || !selected.equals(reader.document(appId))) throw invalid();
            return new LinkedVitaTree(reader, appId, source);
        } catch (InterruptedIOException stopped) { throw stopped; }
        catch (IOException | RuntimeException unavailable) { throw invalid(); }
    }

    Review review(String title, String revision, PreparedBuildRequest.Checkpoint check) throws IOException {
        return LinkedInstalledGame.review(reader, appId, title, revision, check);
    }

    private static String directory(Reader reader, String parent, String name) throws IOException {
        if (parent == null) return null;
        String found = null;
        for (Node node : reader.list(parent)) {
            if (!name.equalsIgnoreCase(node.name())) continue;
            if (found != null || !node.directory() || node.id().equals(parent)) throw invalid();
            found = node.id();
        }
        return found;
    }

    private String sibling(Uri parent, String title) throws IOException {
        if (parent == null) return "not linked";
        try { return directory(reader, LibraryFiles.path(parent), title) == null ? "not found" : "folder found"; }
        catch (InterruptedIOException stopped) { throw stopped; }
        catch (IOException | RuntimeException unavailable) { return "unavailable"; }
    }

    // No document IDs or license data cross the review boundary.
    record Summary(String emulator, Format format, String patch, String dlc, boolean candidate, String metadataDigest, String candidateDigest) {
        boolean eligible() { return format == Format.ELF || format == Format.PLAIN_SELF; }
        String description() {
            String assessment = switch (format) {
                case ELF -> "ARM ELF headers found. Continue to verify the files and startup modules.";
                case PLAIN_SELF -> "A compatible plaintext SELF header was found. Continue for full validation.";
                case UNSUPPORTED -> "Unsupported executable layout. This alone does not establish encryption.";
                case PROTECTED -> "An executable declares protected segments.";
                case PFS -> "The game contains a protected filesystem marker.";
            };
            return assessment + "\n\nUpdate · " + patch + "   /   DLC · " + dlc
                    + "\nOnly the base game is reviewed. Updates, DLC, licenses and saves stay in place."
                    + (eligible() ? "\nThe build uses internal storage and verified firmware."
                    : "\n\nThis folder cannot be built here. Checking a license only compares edition metadata."
                    + (eligible() ? "" : candidate ? "\nOne candidate was found for this title. Check it only if it is yours."
                                 : "\nNo unique accessible candidate. You may choose your own .rif or work.bin."));
        }
    }

    Summary summary(String title, String revision, PreparedBuildRequest.Checkpoint check) throws IOException {
        return summarize(review(title, revision, check), title, check);
    }

    private Summary summarize(Review review, String title, PreparedBuildRequest.Checkpoint check) throws IOException {
        String label = "Vita3K Plus".equals(source.app()) ? "Vita3K+" : "Vita3K";
        Node candidate = null;
        if (!review.eligible()) {
            try { candidate = candidate(title); }
            catch (InterruptedIOException stopped) { throw stopped; }
            catch (IOException | RuntimeException unavailable) { /* Manual choice remains available. */ }
        }
        return new Summary(label, review.format(), sibling(source.updates(), title),
                sibling(source.dlc(), title), candidate != null, PreparedCheckpoint.digest(
                        java.util.Base64.getEncoder().encodeToString(review.metadata())), candidateProof(candidate));
    }

    private static String candidateProof(Node node) {
        return node == null ? null : PreparedCheckpoint.digest(node.id(), node.name(), Long.toString(node.size()));
    }

    // Only the two base-game layouts. Never search another root, user, patch or add-on.
    private Node candidate(String title) throws IOException {
        if (source.licenses() == null) return null;
        String licenses = LibraryFiles.path(source.licenses());
        Node result = null;
        for (String group : new String[]{directory(reader, licenses, "app"), licenses}) {
            String folder = directory(reader, group, title);
            if (folder == null) continue;
            for (Node node : reader.list(folder)) {
                if (node.directory() || !LinkedLicenseReview.candidateName(node.name())) continue;
                if (result != null) return null;
                result = node;
            }
        }
        return result;
    }

    LinkedLicenseReview.Result checkMetadata(Context context, String title, String revision, Uri manual,
                                             PreparedBuildRequest.Checkpoint check, Summary reviewed) throws IOException {
        Review current = review(title, revision, check);
        if (current.eligible() || reviewed == null || !reviewed.equals(summarize(current, title, check))) throw invalid();
        check.check();
        if (manual == null) {
            Node node = candidate(title);
            if (node == null) return LinkedLicenseReview.Result.UNREADABLE;
            if (!Objects.equals(candidateProof(node), reviewed.candidateDigest())) throw invalid();
            try (var input = reader.open(node.id())) {
                return LinkedLicenseReview.inspect(current.metadata(), title, revision, node.size(), input);
            }
        }
        if (!"content".equals(manual.getScheme())) throw invalid();
        var resolver = context.getContentResolver();
        long size;
        try (var cursor = resolver.query(manual, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor == null || !cursor.moveToFirst() || cursor.isNull(1)
                    || !LinkedLicenseReview.candidateName(cursor.getString(0))) throw invalid();
            size = cursor.getLong(1);
            if (cursor.moveToNext()) throw invalid();
        }
        check.check();
        try (var input = resolver.openInputStream(manual)) {
            return LinkedLicenseReview.inspect(current.metadata(), title, revision, size, input);
        }
    }

    private record Documents(ContentResolver resolver, Uri grant, PreparedBuildRequest.Checkpoint check)
            implements Reader {
        Uri document(String id) { return DocumentsContract.buildDocumentUriUsingTree(grant, id); }

        public InputStream open(String id) throws IOException {
            check.check();
            var input = resolver.openInputStream(document(id));
            if (input == null) throw invalid();
            return input;
        }

        public List<Node> list(String parent) throws IOException {
            check.check();
            var rows = new ArrayList<Node>();
            var ids = new HashSet<String>();
            var uri = DocumentsContract.buildChildDocumentsUriUsingTree(grant, parent);
            String[] fields = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
            try (var cursor = resolver.query(uri, fields, null, null, null)) {
                if (cursor == null) throw invalid();
                var extras = cursor.getExtras();
                if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                        || extras.getString(DocumentsContract.EXTRA_ERROR) != null)) throw invalid();
                while (cursor.moveToNext()) {
                    check.check();
                    String id = cursor.getString(0), name = cursor.getString(1), mime = cursor.getString(2);
                    if (rows.size() >= 4096 || id == null || id.isEmpty() || id.length() > 4096
                            || parent.equals(id) || !ids.add(id) || mime == null || name == null
                            || name.isEmpty() || name.length() > 255 || name.contains("/") || name.contains("\\")
                            || name.equals(".") || name.equals("..")) throw invalid();
                    if ("com.android.externalstorage.documents".equals(grant.getAuthority())) {
                        if (!id.equals(parent + (parent.endsWith(":") ? "" : "/") + name)) throw invalid();
                    } else if (!LibraryFiles.contains(resolver, document(parent), document(id))) throw invalid();
                    rows.add(new Node(id, name, Document.MIME_TYPE_DIR.equals(mime),
                            cursor.isNull(3) ? -1 : cursor.getLong(3)));
                }
            }
            return rows;
        }
    }
}
