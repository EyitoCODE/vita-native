package dev.vitanative.library;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Disposable, one-entry cache for the fixed stock generator. The build queue serializes access. */
final class GuestGenerationCache {
    static final java.util.concurrent.locks.ReentrantLock ACCESS = new java.util.concurrent.locks.ReentrantLock();
    private static final int MAGIC = 0x56474301;
    private static final long LIMIT = 128L * 1024 * 1024;
    private static final long RESERVE = 512L * 1024 * 1024;
    private static final int MAX_FILES = 128;
    private static final int SHA_BYTES = 32;
    private static final Pattern NAME = Pattern.compile(
            "(?:game|mod_[A-Za-z0-9_]+)(?:_part[0-9]+)?\\.(?:c|h)|rt\\.h|[A-Za-z0-9_]+\\.img");
    private static final Set<String> REQUIRED = Set.of("game.c", "game.h", "rt.h", "game.img",
            "libc.img", "libfios2.img", "libgxm_es4.img", "libgpu_es4.img");
    // Keep this fixed-stock module order in sync with generate_guest.sh.
    private static final List<String> MODULES = List.of("libc", "libfios2", "libgxm_es4", "libgpu_es4");

    interface Checkpoint {
        void run() throws IOException, InterruptedException;
    }

    private final Path root;
    private final Path entry;
    private final Path pending;

    GuestGenerationCache(Path root) {
        this.root = root;
        entry = root.resolve("stock-v1.bin");
        pending = root.resolve("stock-v1.pending");
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static byte[] key(String title, String expected, String build, byte[] toolkit, Path runner,
                      Path eboot, Path firmware, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        MessageDigest result = sha256();
        label(result, "stock-v1");
        label(result, title);
        label(result, expected);
        label(result, build);
        if (toolkit == null || toolkit.length != SHA_BYTES) return null;
        result.update(toolkit);
        byte[] game = fileHash(eboot, checkpoint);
        if (!expected.equals(hex(game))) return null;
        result.update(game);
        result.update(fileHash(runner, checkpoint));
        for (String module : MODULES)
            result.update(fileHash(firmware.resolve(module + ".suprx.elf"), checkpoint));
        return result.digest();
    }

    boolean restore(byte[] key, Path destination, Checkpoint checkpoint) throws InterruptedException {
        ACCESS.lock();
        try { return restoreLocked(key, destination, checkpoint); }
        finally { ACCESS.unlock(); }
    }

    private boolean restoreLocked(byte[] key, Path destination, Checkpoint checkpoint) throws InterruptedException {
        if (key == null) return false;
        Path staging = null;
        try {
            Files.deleteIfExists(pending);
            if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
                    || Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return false;
            long size = Files.size(entry);
            if (size > LIMIT || !hasSpace(destination.getParent(), size)) return false;
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(entry)))) {
                if (in.readInt() != MAGIC || !hasDigest(in, key)) return false;
                int count = in.readInt();
                if (count < REQUIRED.size() || count > MAX_FILES) return false;
                staging = Files.createTempDirectory(destination.getParent(), "recomp-restore-");
                Set<String> names = new HashSet<>();
                byte[] buffer = new byte[128 * 1024];
                long remaining = size;
                for (int i = 0; i < count; i++) {
                    String name = in.readUTF();
                    long bytes = in.readLong();
                    if (!isOutput(name) || !names.add(name) || bytes <= 0 || bytes > remaining)
                        return false;
                    remaining -= bytes;
                    byte[] hash;
                    try (var out = Files.newOutputStream(staging.resolve(name), StandardOpenOption.CREATE_NEW)) {
                        hash = copy(in, out, bytes, buffer, name, checkpoint);
                    }
                    if (!hasDigest(in, hash)) return false;
                }
                if (!names.containsAll(REQUIRED) || in.read() != -1) return false;
            }
            checkpoint.run();
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException unavailable) {
            return false;
        } finally {
            cleanStaging(staging);
        }
    }

    boolean store(byte[] key, Path source, Checkpoint checkpoint) throws InterruptedException {
        ACCESS.lock();
        try { return storeLocked(key, source, checkpoint); }
        finally { ACCESS.unlock(); }
    }

    private boolean storeLocked(byte[] key, Path source, Checkpoint checkpoint) throws InterruptedException {
        if (key == null) return false;
        try {
            Files.createDirectories(root);
            Files.deleteIfExists(pending);
            var files = new ArrayList<Path>();
            var sizes = new ArrayList<Long>();
            var names = new HashSet<String>();
            long size = 8 + SHA_BYTES;
            try (var entries = Files.newDirectoryStream(source)) {
                for (Path file : entries) {
                    checkpoint.run();
                    String name = file.getFileName().toString();
                    if (name.equals(".recompile_inputs")) continue; // Not consumed downstream.
                    if (!isOutput(name) || files.size() >= MAX_FILES
                            || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
                    long bytes = Files.size(file);
                    long overhead = 2 + name.length() + 8 + SHA_BYTES;
                    if (bytes <= 0 || bytes > LIMIT - size - overhead) return false;
                    size += bytes + overhead;
                    files.add(file);
                    sizes.add(bytes);
                    names.add(name);
                }
            }
            if (!names.containsAll(REQUIRED) || !hasSpace(root, size)) return false;
            try (var out = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(pending, StandardOpenOption.CREATE_NEW)))) {
                out.writeInt(MAGIC);
                out.write(key);
                out.writeInt(files.size());
                byte[] buffer = new byte[128 * 1024];
                for (int i = 0; i < files.size(); i++) {
                    Path file = files.get(i);
                    long bytes = sizes.get(i);
                    out.writeUTF(file.getFileName().toString());
                    out.writeLong(bytes);
                    try (var in = Files.newInputStream(file)) {
                        out.write(copy(in, out, bytes, buffer, file.getFileName().toString(), checkpoint));
                        if (in.read() != -1) return false;
                    }
                }
            }
            checkpoint.run();
            Files.move(pending, entry, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException unavailable) {
            return false;
        } finally {
            deleteQuietly(pending);
        }
    }

    private static boolean isOutput(String name) {
        return name.length() <= 96 && NAME.matcher(name).matches()
                && (!name.endsWith(".img") || REQUIRED.contains(name));
    }

    private static boolean hasSpace(Path parent, long size) {
        return parent.toFile().getUsableSpace() >= size + RESERVE;
    }

    private static byte[] fileHash(Path path, Checkpoint checkpoint) throws IOException, InterruptedException {
        try (var in = Files.newInputStream(path)) {
            byte[] hash = copy(in, null, Files.size(path), new byte[128 * 1024], null, checkpoint);
            if (in.read() != -1) throw new IOException("Generation input changed while reading.");
            return hash;
        }
    }

    private static byte[] copy(InputStream in, OutputStream out, long count, byte[] buffer,
                               String name, Checkpoint checkpoint) throws IOException, InterruptedException {
        MessageDigest hash = sha256();
        if (name != null) label(hash, name);
        while (count > 0) {
            checkpoint.run();
            int n = in.read(buffer, 0, (int) Math.min(count, buffer.length));
            if (n < 0) throw new IOException("Incomplete generation cache data.");
            hash.update(buffer, 0, n);
            if (out != null) out.write(buffer, 0, n);
            count -= n;
        }
        return hash.digest();
    }

    private static boolean hasDigest(DataInputStream in, byte[] expected) throws IOException {
        byte[] saved = new byte[SHA_BYTES];
        in.readFully(saved);
        return Arrays.equals(saved, expected);
    }

    private static void label(MessageDigest hash, String value) {
        hash.update(value.getBytes(StandardCharsets.UTF_8));
        hash.update((byte) 0);
    }

    private static String hex(byte[] value) {
        var result = new StringBuilder(value.length * 2);
        for (byte b : value) {
            result.append(Character.forDigit((b >>> 4) & 15, 16));
            result.append(Character.forDigit(b & 15, 16));
        }
        return result.toString();
    }

    private static void cleanStaging(Path staging) {
        if (staging == null) return;
        try (var entries = Files.newDirectoryStream(staging)) {
            for (Path file : entries) deleteQuietly(file);
        } catch (IOException ignored) {
            // The build's private work directory is also cleaned at the end of the attempt.
        }
        deleteQuietly(staging);
    }

    private static void deleteQuietly(Path path) {
        try { Files.deleteIfExists(path); }
        catch (IOException ignored) { /* Optional cache. */ }
    }
}
