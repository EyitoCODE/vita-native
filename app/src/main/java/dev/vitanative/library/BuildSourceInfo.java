package dev.vitanative.library;

import java.io.IOException;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Detects a title without copying game data or starting a build. */
final class BuildSourceInfo {
    private static final int MAX_METADATA = 128 * 1024;
    private static final int MAX_ZIP_ENTRIES = 65_536;
    private static final String SFO = "sce_sys/param.sfo";

    private BuildSourceInfo() {}

    static Game identify(byte[] metadata) throws IOException {
        if (metadata.length > MAX_METADATA) throw invalidMetadata();
        String titleId = LibraryFiles.readSfoTitleId(metadata);
        if (!HostedBuild.validTitle(titleId)) throw invalidMetadata();
        String title = LibraryFiles.readSfoString(metadata, "TITLE")
                .replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        if (title.codePointCount(0, title.length()) > 100) {
            title = title.substring(0, title.offsetByCodePoints(0, 100));
        }
        String version = LibraryFiles.readSfoString(metadata, "APP_VER");
        if (!version.matches("[0-9]{1,4}\\.[0-9]{1,2}")) version = "";
        Game named = Game.restore(titleId, title, null);
        return new Game(titleId, named.name(), version);
    }

    static Game readZip(ZipFile zip) throws IOException {
        if (zip.size() > MAX_ZIP_ENTRIES) throw new IOException("Too many entries in the game ZIP.");
        ZipEntry metadata = null;
        int topExecutables = 0, wrappedExecutables = 0;
        boolean wrapped = false;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            if (name.equals("eboot.bin")) topExecutables++;
            if (name.equals("app0/eboot.bin")) wrappedExecutables++;
            if (!name.equals(SFO) && !name.equals("app0/" + SFO)) continue;
            if (metadata != null) throw new IOException("Choose a ZIP that contains only one game.");
            metadata = entry;
            wrapped = name.startsWith("app0/");
        }
        if (metadata == null) throw invalidMetadata();
        if ((wrapped ? wrappedExecutables : topExecutables) != 1
                || (wrapped ? topExecutables : wrappedExecutables) != 0) {
            throw new IOException("Choose a game ZIP containing one eboot.bin alongside sce_sys.");
        }
        if (metadata.getSize() > MAX_METADATA) throw invalidMetadata();
        try (var input = zip.getInputStream(metadata)) {
            return identify(StreamReads.read(input, MAX_METADATA + 1));
        }
    }

    private static IOException invalidMetadata() {
        return new IOException("No valid PS Vita title ID was found in sce_sys/param.sfo.");
    }
}
