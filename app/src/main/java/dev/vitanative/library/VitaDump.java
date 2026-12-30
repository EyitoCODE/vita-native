package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Prepares an already decrypted dump for a specific Project Nativ build. */
public final class VitaDump {
    private static final String EXPORT_HEADER = "nativ-data.txt";
    private static final int MAX_ENTRIES = 65536;

    private VitaDump() {}

    /** Extract into an empty staging directory. Only the caller may promote validated data. */
    public static void extract(InputStream input, Path stage, String title, String expectedId,
                               long byteLimit, LongConsumer progress) throws IOException {
        extract(input, stage, title, expectedId, byteLimit, progress, ignored -> {});
    }

    static void extract(InputStream input, Path stage, String title, String expectedId,
                        long byteLimit, LongConsumer progress, LongConsumer completedFiles) throws IOException {
        if (input == null) throw new IOException("Couldn't open the game archive.");
        Set<String> paths = new HashSet<>();
        TreeMap<String, Long> files = new TreeMap<>();
        long written = 0;
        int entries = 0;
        boolean wrapped = false;
        byte[] buffer = new byte[128 * 1024];
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (++entries > MAX_ENTRIES) throw new IOException("Too many entries in the game archive.");
                String name = entry.getName();
                if (entries == 1) {
                    wrapped = name.startsWith("app0/") || name.equals(EXPORT_HEADER);
                    if (name.equals(EXPORT_HEADER)) {
                        byte[] header = StreamReads.read(zip, 1025);
                        if (header.length > 1024 || !validHeader(header, title, expectedId)) {
                            throw new IOException("This Project Nativ export is for a different game or build.");
                        }
                        continue;
                    }
                }
                if (wrapped && !name.startsWith("app0/")) {
                    throw new IOException("The archive must contain a single app0 folder.");
                }
                if (entry.isDirectory() && zip.read() != -1) {
                    throw new IOException("Unexpected data in a directory entry.");
                }
                if (wrapped && name.equals("app0/")) continue;
                String relative = wrapped ? name.substring("app0/".length()) : name;
                if (entry.isDirectory()) relative = relative.substring(0, relative.length() - 1);
                validatePath(relative);
                if (!paths.add(relative)) throw new IOException("Duplicate path in the game archive.");
                Path output = stage.resolve(relative);
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                    continue;
                }
                Files.createDirectories(output.getParent());
                long length = 0;
                try (var sink = Files.newOutputStream(output, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int count; (count = zip.read(buffer)) != -1; ) {
                        if (count > byteLimit - written) throw new IOException("The game archive is larger than expected.");
                        written += count;
                        length += count;
                        progress.accept(written);
                        sink.write(buffer, 0, count);
                    }
                }
                files.put(relative, length);
                completedFiles.accept(files.size());
            }
        }
        if (!files.containsKey("eboot.bin") || expectedId != null && !dataId(stage, title, files).equals(expectedId)) {
            throw new IOException("This dump doesn't match the supported " + title + " build. "
                    + "Choose the complete decrypted game dump or its matching Project Nativ data ZIP.");
        }
    }

    private static boolean validHeader(byte[] bytes, String title, String expectedId) {
        var lines = java.util.Arrays.asList(new String(bytes, StandardCharsets.UTF_8).split("\\R"));
        return lines.contains("title " + title) && (expectedId == null || lines.contains("id " + expectedId));
    }

    private static String dataId(Path stage, String title, TreeMap<String, Long> files) throws IOException {
        // Project Nativ pipeline/apk.py data_id hashes the ordered path/size list and eboot bytes.
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        digest.update((title + "\0").getBytes(StandardCharsets.UTF_8));
        for (var file : files.entrySet()) {
            digest.update((file.getKey() + "\0" + file.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream eboot = Files.newInputStream(stage.resolve("eboot.bin"))) {
            byte[] buffer = new byte[128 * 1024];
            for (int count; (count = eboot.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(32);
        byte[] hash = digest.digest();
        for (int index = 0; index < 16; index++) {
            int value = hash[index] & 0xff;
            result.append(Character.forDigit(value >>> 4, 16)).append(Character.forDigit(value & 15, 16));
        }
        return result.toString();
    }

    static void validatePath(String path) throws IOException {
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")
                    || part.chars().anyMatch(ch -> ch < 32 || ch == '\\' || ch == ':')) {
                throw new IOException("Invalid path in the game archive.");
            }
        }
    }
}
