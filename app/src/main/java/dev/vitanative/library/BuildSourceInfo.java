package dev.vitanative.library;

import java.io.IOException;
import java.util.Enumeration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    private record Archive(String prefix, Game game) {}

    /** Root is an exact, validated ZIP member prefix, not a filesystem path or URI. */
    record ZipGame(String prefix, Game game) {}

    private static boolean validZipPath(String name) {
        if (name.isEmpty() || name.length() > 768) return false;
        String[] parts = name.split("/", -1);
        if (parts.length > 24) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\\') >= 0
                    || part.indexOf(':') >= 0 || part.endsWith(".") || part.endsWith(" ")
                    || part.codePoints().anyMatch(Character::isISOControl)) return false;
        }
        return true;
    }

    static boolean validZipPrefix(String prefix) {
        return prefix != null && (prefix.isEmpty() || prefix.endsWith("/")
                && validZipPath(prefix.substring(0, prefix.length() - 1)));
    }

    /**
     * Discover independent roots by metadata and an adjacent executable. Read only
     * bounded SFO metadata, not game data. Fail closed on ambiguous paths/titles.
     */
    static List<ZipGame> readZipGames(ZipFile zip) throws IOException {
        if (zip.size() > MAX_ZIP_ENTRIES) throw new IOException("Too many entries in the game ZIP.");
        Map<String, ZipEntry> members = new LinkedHashMap<>();
        Map<String, String> spelling = new HashMap<>();
        Map<String, Boolean> pathTypes = new HashMap<>();
        var entries = zip.entries();
        long nameChars = 0;
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (entry.getMethod() != ZipEntry.STORED && entry.getMethod() != ZipEntry.DEFLATED)
                throw new IOException("Choose a ZIP or VPK using Store or Deflate compression.");
            nameChars += name.length();
            if (nameChars > 8L * 1024 * 1024) throw new IOException("ZIP filenames exceed the inspection limit.");
            String path = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
            if (!validZipPath(path) || members.putIfAbsent(path, entry) != null)
                throw new IOException("Invalid or duplicate ZIP member.");
            String parent = "";
            String[] parts = path.split("/");
            for (int i = 0; i < parts.length; i++) {
                parent += (i == 0 ? "" : "/") + parts[i];
                String key = parent.toLowerCase(Locale.ROOT);
                String old = spelling.putIfAbsent(key, parent);
                if (old != null && !old.equals(parent)) throw new IOException("ZIP names differ only by case.");
                boolean directory = i < parts.length - 1 || entry.isDirectory();
                Boolean previous = pathTypes.putIfAbsent(key, directory);
                if (pathTypes.size() > MAX_ZIP_ENTRIES * 2)
                    throw new IOException("Too many ZIP directory paths.");
                if (previous != null && previous != directory)
                    throw new IOException("ZIP file and folder names conflict.");
            }
        }
        var games = new ArrayList<ZipGame>();
        var ids = new HashSet<String>();
        int inspected = 0;
        // A root with metadata and either executable can be selected. A plain
        // prepared build still requires exactly one supported ELF at staging.
        for (var pair : members.entrySet()) {
            String name = pair.getKey();
            ZipEntry metadata = pair.getValue();
            if (metadata.isDirectory() || !(name.equals(SFO) || name.endsWith("/" + SFO))) continue;
            String prefix = name.substring(0, name.length() - SFO.length());
            ZipEntry boot = members.get(prefix + "eboot.bin");
            ZipEntry elf = members.get(prefix + "eboot.bin.elf");
            if ((boot == null || boot.isDirectory()) && (elf == null || elf.isDirectory())) continue;
            if (++inspected > 128) throw new IOException("Too many candidate game roots in one ZIP.");
            if (!validZipPrefix(prefix) || metadata.getSize() < 0 || metadata.getSize() > MAX_METADATA)
                throw invalidMetadata();
            byte[] blob;
            try (var input = zip.getInputStream(metadata)) {
                blob = StreamReads.read(input, MAX_METADATA + 1);
            }
            var checksum = new java.util.zip.CRC32();
            checksum.update(blob);
            if (blob.length != metadata.getSize() || checksum.getValue() != metadata.getCrc())
                throw new IOException("A game metadata file failed ZIP integrity verification.");
            String category = LibraryFiles.readSfoString(blob, "CATEGORY");
            if ("gp".equals(category) || "ac".equals(category)) continue;
            Game game = identify(blob);
            if (games.size() >= 128) throw new IOException("Too many game roots in one ZIP.");
            if (!ids.add(game.titleId()))
                throw new IOException("The ZIP contains multiple copies or revisions of one title. Choose an archive with one copy per title.");
            for (ZipGame known : games) {
                if (prefix.startsWith(known.prefix()) || known.prefix().startsWith(prefix))
                    throw new IOException("Game roots overlap in this ZIP. Separate them into distinct folders.");
            }
            games.add(new ZipGame(prefix, game));
        }
        if (games.isEmpty()) throw new IOException("No complete Vita game roots were found in this ZIP.");
        return List.copyOf(games);
    }

    static ZipGame selectZipGame(ZipFile zip, String title, String version, String prefix) throws IOException {
        for (ZipGame found : readZipGames(zip)) {
            if (title.equals(found.game().titleId()) && version.equals(found.game().version())
                    && (prefix == null || prefix.equals(found.prefix()))) return found;
        }
        throw new IOException("The selected game root or revision is no longer present in this ZIP. Reconnect the original archive or choose the title again through Build compatible game.");
    }


    /** Read only the icon of an exact selected edition in the validated inventory of this open ZIP. */
    static byte[] readZipIcon(ZipFile zip, List<ZipGame> available, ZipGame selection) throws IOException {
        if (selection == null || !validZipPrefix(selection.prefix())) return null;
        var exact = available.stream().filter(found -> found.prefix().equals(selection.prefix())
                && found.game().titleId().equals(selection.game().titleId())
                && found.game().version().equals(selection.game().version())).findFirst().orElse(null);
        if (exact == null) return null;
        String member = exact.prefix() + "sce_sys/icon0.png";
        ZipEntry icon = zip.getEntry(member);
        if (icon == null) icon = zip.stream().filter(row -> row.getName().equalsIgnoreCase(member))
                .findFirst().orElse(null);
        if (icon == null || icon.isDirectory() || icon.getSize() <= 0
                || icon.getSize() > CatalogIconCache.MAX_ENCODED) return null;
        byte[] bytes;
        try (var stream = zip.getInputStream(icon)) {
            bytes = StreamReads.read(stream, CatalogIconCache.MAX_ENCODED + 1);
        }
        var crc = new java.util.zip.CRC32();
        crc.update(bytes);
        if (bytes.length != icon.getSize() || crc.getValue() != icon.getCrc()) return null;
        return bytes;
    }

    static Game readZip(ZipFile zip) throws IOException {
        return inspectZip(zip, true).game();
    }

    static VitaExecutable checkZip(ZipFile zip, String expectedTitle, boolean requireMetadata) throws IOException {
        Archive archive = inspectZip(zip, requireMetadata);
        if (archive.game() != null && !expectedTitle.equals(archive.game().titleId())) {
            throw new IOException("This ZIP is for " + archive.game().titleId() + ". Choose " + expectedTitle + ".");
        }
        if (zip.stream().anyMatch(entry -> entry.getName().startsWith(archive.prefix() + "sce_pfs/"))) {
            return VitaExecutable.PFS;
        }
        return VitaExecutable.inspect(name -> {
            ZipEntry entry = zip.getEntry(archive.prefix() + name);
            return entry == null || entry.isDirectory() ? null : zip.getInputStream(entry);
        });
    }

    private static Archive inspectZip(ZipFile zip, boolean requireMetadata) throws IOException {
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
        if (metadata == null) {
            if (requireMetadata) throw invalidMetadata();
            wrapped = wrappedExecutables != 0;
        }
        if ((wrapped ? wrappedExecutables : topExecutables) != 1
                || (wrapped ? topExecutables : wrappedExecutables) != 0) {
            throw new IOException("Choose a game ZIP containing one eboot.bin alongside sce_sys.");
        }
        String prefix = wrapped ? "app0/" : "";
        if (metadata == null) return new Archive(prefix, null);
        if (metadata.getSize() > MAX_METADATA) throw invalidMetadata();
        try (var input = zip.getInputStream(metadata)) {
            return new Archive(prefix, identify(StreamReads.read(input, MAX_METADATA + 1)));
        }
    }

    private static IOException invalidMetadata() {
        return new IOException("No valid PS Vita title ID was found in sce_sys/param.sfo.");
    }
}
