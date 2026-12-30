package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Prepared public firmware tools only. No firmware/game bytes are packaged here.
 * The asset digest, bounded complete inventory and per-entry CRC are checked before
 * a caller can execute the existing official-firmware preparation script. */
final class FirmwareToolArchive {
    static final String ASSET = "firmware-extractor.zip", DIGEST = "firmware-extractor.sha256";
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    private static final long ZIP_LIMIT = 64L << 20, EXPANDED_LIMIT = 128L << 20, FILE_LIMIT = 32L << 20;
    private static final int ENTRY_LIMIT = 2_048;
    private static final String VITA = "nativ/decrypt/vitadecrypt/";
    private static final Set<String> EXACT = Set.of("extract_firmware.sh", "extractor-end.txt", "pycryptodome-license.txt",
            VITA + "__init__.py", VITA + "pup.py", VITA + "fat16.py", VITA + "sce_self.py", VITA + "keys.py");
    static final Set<String> REQUIRED = Set.of("extract_firmware.sh", "extractor-end.txt", "pycryptodome-license.txt",
            VITA + "__init__.py", VITA + "pup.py", VITA + "fat16.py", VITA + "sce_self.py", VITA + "keys.py",
            "bindings/Crypto/__init__.py", "python/lib/libpython3.14.so");
    private FirmwareToolArchive() {}

    static boolean versionMarker(InputStream input) throws IOException {
        return java.util.Arrays.equals(StreamReads.read(input, 6), "3.74\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
    static String digestMarker(InputStream input) throws IOException {
        String marker = new String(StreamReads.read(input, 66), java.nio.charset.StandardCharsets.US_ASCII);
        if (!marker.matches("[0-9a-f]{64}\n")) throw new IOException("Invalid firmware toolkit identity.");
        return marker.substring(0, 64);
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static String hex(byte[] value) {
        return String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1, value));
    }
    private static boolean allowed(String name) {
        if (name.length() > 500 || name.startsWith("/") || name.contains("\\") || name.contains(":")) return false;
        for (String part : name.split("/", -1)) {
            if (Set.of("savedata", "savedata0", "save-backups", "captures", "nativ-data").contains(part.toLowerCase(Locale.ROOT))
                    || part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")
                    || part.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) return false;
        }
        String leaf = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (Set.of("prepare_game.py", "pkg.py", "pfs.py", "rif.py", "work.bin", "eboot.bin", "eboot.bin.elf").contains(leaf)
                || leaf.matches(".*[.](pup|pkg|vpk|rif|self|elf|img|iso|pem|key|keystore|jks|p12|pfx|zip|apk|aab|tar|tgz|gz|xz|7z|rar)$")
                || leaf.startsWith("libvitanative_")) return false;
        return EXACT.contains(name) || name.startsWith("python/lib/") || name.startsWith("bindings/Crypto/");
    }

    static void extract(InputStream input, String expected, Path work) throws IOException {
        if (expected == null || !expected.matches("[0-9a-f]{64}") || !Files.isDirectory(work, LOCAL))
            throw new IOException("Invalid firmware toolkit identity or staging folder.");
        for (String name : Set.of("python", "bindings", "nativ", "extract_firmware.sh"))
            if (!Files.notExists(work.resolve(name), LOCAL)) throw new IOException("Firmware tool staging folder is occupied.");
        Path local = work.resolve(".firmware-extractor-verified.zip");
        boolean created = false;
        try {
            var hash = sha256(); long total = 0;
            try (var out = Files.newOutputStream(local, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                created = true;
                byte[] buffer = new byte[64 * 1024];
                for (int n; (n = input.read(buffer)) != -1;) {
                    if (n == 0 || n > ZIP_LIMIT - total) throw new IOException("Firmware toolkit exceeds its size limit.");
                    total += n; hash.update(buffer, 0, n); out.write(buffer, 0, n);
                }
            }
            if (total == 0 || !expected.equals(hex(hash.digest()))) throw new IOException("Firmware toolkit checksum mismatch.");
            try (var archive = new ZipFile(local.toFile())) {
                var files = inventory(archive);
                // Validate all tool payload bytes/CRCs first; writes occur only after complete inventory verification.
                for (ZipEntry entry : files) verifyAndCopy(archive, entry, null);
                for (ZipEntry entry : files) {
                    String name = entry.getName();
                    if (name.equals("extractor-end.txt") || name.equals("pycryptodome-license.txt")) continue;
                    Path file = work.resolve(name).normalize();
                    if (!file.startsWith(work)) throw new IOException("Firmware toolkit path escaped staging.");
                    createParents(work, file.getParent());
                    try (var out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                        verifyAndCopy(archive, entry, out);
                    }
                }
            }
        } finally { if (created) Files.deleteIfExists(local); }
    }

    private static ArrayList<ZipEntry> inventory(ZipFile archive) throws IOException {
        if (archive.size() > ENTRY_LIMIT) throw new IOException("Firmware toolkit has too many entries.");
        var files = new ArrayList<ZipEntry>(); var names = new HashSet<String>(); var folded = new HashSet<String>();
        long total = 0;
        var all = archive.entries();
        while (all.hasMoreElements()) {
            ZipEntry entry = all.nextElement(); String name = entry.getName(); long size = entry.getSize();
            if (entry.isDirectory() || !allowed(name) || !names.add(name) || !folded.add(name.toLowerCase(Locale.ROOT))
                    || size < 0 || size > FILE_LIMIT || size > EXPANDED_LIMIT - total || entry.getCrc() < 0
                    || REQUIRED.contains(name) && !name.equals(VITA + "__init__.py") && size == 0)
                throw new IOException("Unsupported or excessive firmware toolkit member.");
            total += size; files.add(entry);
        }
        if (!names.containsAll(REQUIRED)) throw new IOException("Incomplete firmware toolkit.");
        for (String name : folded) for (int i = name.indexOf('/'); i >= 0; i = name.indexOf('/', i + 1))
            if (folded.contains(name.substring(0, i))) throw new IOException("Conflicting firmware toolkit paths.");
        ZipEntry marker = archive.getEntry("extractor-end.txt");
        try (var input = archive.getInputStream(marker)) {
            if (!java.util.Arrays.equals(StreamReads.read(input, 2), new byte[]{'1'}))
                throw new IOException("Invalid firmware toolkit marker.");
        }
        return files;
    }

    private static void verifyAndCopy(ZipFile archive, ZipEntry entry, java.io.OutputStream output) throws IOException {
        var crc = new CRC32(); long total = 0;
        try (var in = archive.getInputStream(entry)) {
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = in.read(buffer)) != -1;) {
                if (n == 0 || n > entry.getSize() - total) throw new IOException("Firmware toolkit member exceeds declared size.");
                total += n; crc.update(buffer, 0, n);
                if (output != null) output.write(buffer, 0, n);
            }
        }
        if (total != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("Firmware toolkit member checksum mismatch.");
    }

    private static void createParents(Path root, Path parent) throws IOException {
        Path next = root;
        for (Path part : root.relativize(parent)) {
            next = next.resolve(part);
            if (Files.notExists(next, LOCAL)) Files.createDirectory(next);
            if (!Files.isDirectory(next, LOCAL)) throw new IOException("Firmware toolkit staging path is not local.");
        }
    }
}
