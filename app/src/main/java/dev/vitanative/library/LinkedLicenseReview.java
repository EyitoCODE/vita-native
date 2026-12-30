package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Set;

/** In-memory identity hint for a linked base game. No result authorizes preparation. */
final class LinkedLicenseReview {
    private LinkedLicenseReview() {}

    enum Result {
        MATCH("The title and edition metadata match. License validity and ownership are unverified."),
        WRONG_TITLE("The license metadata names a different game."),
        WRONG_EDITION("The license metadata does not match this base edition."),
        MALFORMED("Choose an original binary .rif or work.bin with readable license metadata."),
        UNREADABLE("Android could not read the license metadata or confirm its size."),
        INVALID_SOURCE("The linked game lacks an exact base title, revision or edition match.");

        private final String detail;
        Result(String detail) { this.detail = detail; }
        String detail() { return detail; }
    }

    // Only a discovery filter. No identity is inferred from the filename.
    static boolean candidateName(String name) {
        return name != null && name.length() <= 255 && (name.equalsIgnoreCase("work.bin")
                || name.matches("(?i)[a-z0-9][a-z0-9 _+.()-]*[.]rif"));
    }

    static boolean validBase(byte[] sfo, String title, String revision) {
        return baseEdition(sfo, title, revision) != null;
    }

    private static final Set<String> IDENTITY = Set.of("TITLE_ID", "APP_VER", "CATEGORY", "CONTENT_ID");

    // The catalog reader accepts the first matching key and conflates malformed and
    // missing fields. Reject ambiguous identities before making an edition comparison.
    // A missing CONTENT_ID is allowed for plain input only. Null means invalid source.
    private static String baseEdition(byte[] sfo, String title, String revision) {
        if (sfo == null || sfo.length < 20 || sfo.length > 64 * 1024
                || title == null || !title.matches("PCS[A-I][0-9]{5}")
                || revision == null || !revision.matches("[0-9]{1,4}[.][0-9]{1,2}")) return null;
        ByteBuffer b = ByteBuffer.wrap(sfo).order(ByteOrder.LITTLE_ENDIAN);
        int keys = b.getInt(8), values = b.getInt(12), count = b.getInt(16);
        if (b.getInt(0) != 0x46535000 || keys < 20 || values < keys || values > sfo.length
                || count < 3 || count > (keys - 20) / 16) return null;
        var fields = new HashMap<String, String>();
        for (int i = 0; i < count; i++) {
            int entry = 20 + 16 * i;
            int key = keys + Short.toUnsignedInt(b.getShort(entry));
            if (key >= values || (key > keys && sfo[key - 1] != 0)) return null;
            int end = key;
            while (end < values && end - key <= 64 && sfo[end] != 0) end++;
            if (end == key || end >= values || end - key > 64) return null;
            String name = new String(sfo, key, end - key, StandardCharsets.US_ASCII);
            if (!IDENTITY.contains(name)) continue;
            int size = b.getInt(entry + 4), capacity = b.getInt(entry + 8), offset = b.getInt(entry + 12);
            if (fields.containsKey(name) || b.getShort(entry + 2) != 0x0204
                    || size < 2 || size > 64 || capacity < size || offset < 0
                    || offset > sfo.length - values || capacity > sfo.length - values - offset) return null;
            int start = values + offset;
            end = start;
            while (end < start + size && sfo[end] != 0) end++;
            if (end == start + size) return null;
            for (int p = end; p < start + size; p++) if (sfo[p] != 0) return null;
            fields.put(name, new String(sfo, start, end - start, StandardCharsets.US_ASCII));
        }
        if (!title.equals(fields.get("TITLE_ID")) || !revision.equals(fields.get("APP_VER"))
                || !"gd".equals(fields.get("CATEGORY"))) return null;
        String content = fields.get("CONTENT_ID");
        if (content == null) return "";
        return content.matches("[A-Z0-9]{6}-" + title + "_[A-Z0-9]{2}-[A-Z0-9_]{16}") ? content : null;
    }

    /** Caller owns the fresh stream. Only the identifier field is read, so even a
     * match says nothing about bytes after the identifier or the provider's length claim. */
    static Result inspect(byte[] sfo, String title, String revision, long reportedLength, InputStream in) {
        String content = baseEdition(sfo, title, revision);
        if (content == null || content.isEmpty()) return Result.INVALID_SOURCE;
        if (reportedLength < 0) return Result.UNREADABLE;
        if (!PkgLicenseIdentity.needsBinaryMetadata(reportedLength)) return Result.MALFORMED;
        try {
            return switch (PkgLicenseIdentity.metadata(reportedLength, in, title, content)) {
                case MATCH -> Result.MATCH;
                case WRONG_TITLE -> Result.WRONG_TITLE;
                case WRONG_EDITION -> Result.WRONG_EDITION;
                case UNREADABLE -> Result.UNREADABLE;
                default -> Result.MALFORMED;
            };
        } catch (IOException | RuntimeException unavailable) {
            return Result.UNREADABLE;
        }
    }
}
