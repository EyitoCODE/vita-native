package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.crypto.Mac;

/** Streams compiled modules into a versioned ZIP authenticated by this app installation. */
final class HostedBuildArchive {
    private static final String HEADER = "vita-native-build.txt";
    private static final String SIGNATURE = "vita-native-build.hmac";
    // The runtime can lay out up to 2,048 images; allow descriptor, library
    // and variant files as well. The existing total byte limit still applies.
    static final int MAX_FILES = 4096;
    private static final long MAX_BYTES = 8L * 1024 * 1024 * 1024;

    static void write(OutputStream destination, Path modules, String identity, Mac mac) throws IOException {
        try (var zip = new ZipOutputStream(destination); var paths = Files.list(modules)) {
            var files = paths.limit(MAX_FILES + 1).sorted().collect(java.util.stream.Collectors.toList());
            if (files.isEmpty()) throw invalid();
            if (files.size() > MAX_FILES) throw tooManyFiles();
            for (Path file : files) {
                if (!validName(file.getFileName().toString()) ||
                        !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw invalid();
            }
            byte[] header = header(identity);
            put(zip, HEADER, header);
            sign(mac, HEADER, digest().digest(header));
            byte[] buffer = new byte[128 * 1024];
            long remaining = MAX_BYTES;
            for (Path file : files) {
                String name = file.getFileName().toString();
                zip.putNextEntry(new ZipEntry(name));
                MessageDigest hash = digest();
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    remaining -= transfer(input, zip, hash, buffer, remaining);
                }
                sign(mac, name, hash.digest());
                zip.closeEntry();
            }
            put(zip, SIGNATURE, mac.doFinal());
        }
    }

    // A null stage verifies the archive in place. Imported files always remain private until verified.
    static void read(InputStream source, Path stage, String identity, Mac mac) throws IOException {
        read(source, stage, identity, null, mac);
    }

    // Both accepted identities remain bound to the exact authenticated ZIP header.
    static String read(InputStream source, Path stage, String identity, String legacy, Mac mac) throws IOException {
        return readLimited(source, stage, identity, legacy, mac, MAX_BYTES, MAX_FILES);
    }

    static void readPrepared(InputStream source, Path stage, String identity, Mac mac, long free) throws IOException {
        if (identity == null || !identity.matches("prepared-v1/[a-f0-9]{64}") || free < 0) throw invalid();
        readLimited(source, stage, identity, null, mac, Math.min(2L << 30, free), 18);
    }

    private static String readLimited(InputStream source, Path stage, String identity, String legacy, Mac mac,
                                      long maxBytes, int maxFiles) throws IOException {
        try (var zip = new ZipInputStream(source)) {
            byte[] expected = identity == null ? null : header(identity);
            ZipEntry header = zip.getNextEntry();
            if (header == null || !HEADER.equals(header.getName())) throw invalid();
            byte[] fallback = legacy == null ? null : header(legacy);
            int limit = Math.max(expected == null ? 0 : expected.length, fallback == null ? 0 : fallback.length);
            byte[] actualHeader = StreamReads.read(zip, limit + 1);
            String matched;
            if (expected != null && MessageDigest.isEqual(expected, actualHeader)) matched = identity;
            else if (fallback != null && MessageDigest.isEqual(fallback, actualHeader)) matched = legacy;
            else throw new IOException("This build belongs to a different game, game version or runtime.");
            sign(mac, HEADER, digest().digest(actualHeader));
            var names = new HashSet<String>();
            byte[] buffer = new byte[128 * 1024];
            long remaining = maxBytes;
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (SIGNATURE.equals(name)) {
                    byte[] actual = StreamReads.read(zip, 33);
                    if (names.isEmpty() || actual.length != 32 || zip.getNextEntry() != null) throw invalid();
                    if (!MessageDigest.isEqual(mac.doFinal(), actual)) {
                        throw new IOException("This build ZIP was changed or came from another app installation.");
                    }
                    return matched;
                }
                if (entry.isDirectory() || !validName(name) || !names.add(name)) {
                    throw invalid();
                }
                if (names.size() > maxFiles) throw maxFiles == MAX_FILES ? tooManyFiles() : invalid();
                MessageDigest hash = digest();
                try (var output = stage == null ? null
                        : Files.newOutputStream(stage.resolve(name), java.nio.file.StandardOpenOption.CREATE_NEW,
                                java.nio.file.StandardOpenOption.WRITE)) {
                    remaining -= transfer(zip, output, hash, buffer, remaining);
                }
                sign(mac, name, hash.digest());
            }
            throw invalid();
        }
    }

    private static long transfer(InputStream input, OutputStream output, MessageDigest hash, byte[] buffer,
                                 long limit) throws IOException {
        long size = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            size += count;
            if (size > limit) throw new IOException("This build ZIP exceeds the supported size.");
            hash.update(buffer, 0, count);
            if (output != null) output.write(buffer, 0, count);
        }
        return size;
    }

    private static byte[] header(String identity) {
        return ("vita-native-build-v1\n" + identity + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static void put(ZipOutputStream zip, String name, byte[] value) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(value);
        zip.closeEntry();
    }

    private static boolean validName(String name) {
        return name.matches("[A-Za-z0-9_+.-]{1,160}") && !name.equals(".") && !name.equals("..")
                && !name.equals(HEADER) && !name.equals(SIGNATURE);
    }

    private static void sign(Mac mac, String name, byte[] digest) {
        mac.update(name.getBytes(StandardCharsets.UTF_8));
        mac.update((byte) 0);
        mac.update(digest);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static IOException tooManyFiles() {
        return new IOException("Build ZIP contains more than " + MAX_FILES + " files.");
    }

    private static IOException invalid() {
        return new IOException("Choose an intact build ZIP exported by Vita Native.");
    }
}
