package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Read-only metadata hints. The staged updater still validates the actual files. */
final class GameUpdateReview {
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

    private static long number(String version) {
        if (!version.matches("[0-9]{1,4}[.][0-9]{1,2}")) return -1;
        int dot = version.indexOf('.');
        return 100L * Integer.parseInt(version.substring(0, dot)) + Integer.parseInt(version.substring(dot + 1));
    }
}
