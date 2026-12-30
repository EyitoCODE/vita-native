package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Read-only metadata hints. The staged updater still validates the actual files. */
final class GameUpdateReview {
    static final String APPROVAL_EXTRA = "reviewed_update_revision";
    record Revision(String title, String version, String category, String contentId) {}
    record Installed(boolean prepared, boolean recovering, Revision revision) {}
    enum Candidate { UNVERIFIED, WRONG_TITLE, NOT_UPDATE, WRONG_EDITION, NOT_NEWER, REVIEWED }

    static Revision read(byte[] sfo) {
        if (sfo == null || sfo.length > 128 * 1024) return null;
        String title = LibraryFiles.readSfoTitleId(sfo);
        if (!title.matches("PCS[A-I][0-9]{5}")) return null;
        String version = LibraryFiles.readSfoString(sfo, "APP_VER");
        if (number(version) < 0) version = "";
        String content = LibraryFiles.readSfoString(sfo, "CONTENT_ID");
        if (!content.matches("[A-Za-z0-9_-]{1,64}")) content = "";
        return new Revision(title, version, LibraryFiles.readSfoString(sfo, "CATEGORY"), content);
    }

    static Installed installed(Path root, String title, boolean prepared) {
        Path journal = root.resolve(".update");
        if (Files.exists(journal, LinkOption.NOFOLLOW_LINKS)) return new Installed(prepared, true, null);
        if (!prepared) return new Installed(false, false, null);
        Revision revision = null;
        Path file = root.resolve("fs/app0/sce_sys/param.sfo");
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var found = read(StreamReads.read(stream, 128 * 1024 + 1));
            if (found != null && title.equals(found.title())) revision = found;
        } catch (IOException | RuntimeException unreadable) { /* Unknown, not a catalog estimate. */ }
        if (Files.exists(journal, LinkOption.NOFOLLOW_LINKS)) return new Installed(true, true, null);
        return new Installed(true, false, revision);
    }

    static Candidate compare(String title, Installed installed, Revision update) {
        if (update == null) return Candidate.UNVERIFIED;
        if (!title.equals(update.title())) return Candidate.WRONG_TITLE;
        if (!update.category().isEmpty() && !"gp".equals(update.category())) return Candidate.NOT_UPDATE;
        if (!"gp".equals(update.category()) || update.version().isEmpty()) return Candidate.UNVERIFIED;
        Revision base = installed == null || installed.recovering() ? null : installed.revision();
        if (base != null) {
            if (!base.contentId().isEmpty() && !update.contentId().isEmpty()
                    && !base.contentId().equals(update.contentId())) return Candidate.WRONG_EDITION;
            if (!base.version().isEmpty() && number(update.version()) <= number(base.version()))
                return Candidate.NOT_NEWER;
        }
        return Candidate.REVIEWED;
    }

    // Only explicitly reviewed, newer, exact-edition updates may replace a
    // built game. Unknown metadata is not permission to overwrite it.
    static String approvalToken(String title, Installed installed, Revision update) {
        if (installed == null || !installed.prepared() || installed.recovering() || installed.revision() == null
                || compare(title, installed, update) != Candidate.REVIEWED) return null;
        Revision base = installed.revision();
        if (!title.equals(base.title()) || base.version().isEmpty() || base.contentId().isEmpty()
                || update.contentId().isEmpty() || !base.contentId().equals(update.contentId())) return null;
        String material = String.join("|", "rp6-update-v1", title, base.version(), base.category(),
                base.contentId(), update.version(), update.category(), update.contentId());
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, digest));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    // The worker owns publication. This key is only a batch selection guard:
    // updates occupy one title slot; DLC occupies one title + installed addon ID.
    // Different IDs/regions can be selected together; never infer equality of bytes.
    static String batchSlot(String title, boolean update, String addonId) {
        if (title == null || !title.matches("PCS[A-I][0-9]{5}")) return null;
        if (update) return "update:" + title;
        return addonId == null || !addonId.matches("[A-Za-z0-9_-]{1,64}") ? null
                : "dlc:" + title + ":" + addonId;
    }

    static boolean uniqueBatch(java.util.List<String> keys) {
        var seen = new java.util.HashSet<String>();
        for (String key : keys) if (key == null || !seen.add(key)) return false;
        return true;
    }

    static long number(String version) {
        if (version == null || !version.matches("[0-9]{1,4}[.][0-9]{1,2}")) return -1;
        int dot = version.indexOf('.');
        return 100L * Integer.parseInt(version.substring(0, dot)) + Integer.parseInt(version.substring(dot + 1));
    }
}
