package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A patch artifact lives outside the stock install. The directory is published under the title lock. */
final class PatchArtifacts {
    private static final long MAX_INPUT_BYTES = 8L * 1024 * 1024 * 1024;
    private static final long MAX_OUTPUT_BYTES = 2L * 1024 * 1024 * 1024;
    private static final String MANIFEST = "patch-build-manifest.txt";
    private static final LinkOption[] NOFOLLOW = {LinkOption.NOFOLLOW_LINKS};

    @FunctionalInterface
    interface Checkpoint { void check() throws IOException, InterruptedException; }

    @FunctionalInterface
    interface Compile { void run() throws Exception; }

    static final class InvalidCache extends IOException {
        InvalidCache(IOException cause) { super(cause); }
    }

    /** A cache hit never calls the compiler. Missing caches build; invalid caches are never replaced. */
    static boolean reuseOrBuild(Path artifact, String key, String module, Checkpoint checkpoint,
                                Compile verifyCurrent, Compile compile) throws Exception {
        boolean ready;
        try {
            ready = exact(artifact, key, module, checkpoint);
        } catch (IOException failure) {
            throw new InvalidCache(failure);
        }
        verifyCurrent.run();
        if (!ready) compile.run();
        return ready;
    }

    static String key(String selection, PatchPlans.Plan plan, String profile, String inputs,
                      String firmware, String recipe) {
        return PatchPlans.digest(("patch-build-v1\n" + profile + "\n" + selection + "\n" + plan.target()
                + "\n" + plan.output() + "\n" + inputs + "\n" + firmware + "\n" + recipe + "\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    static String fileHash(Path file, long limit, Checkpoint checkpoint) throws IOException, InterruptedException {
        if (!Files.isRegularFile(file, NOFOLLOW) || Files.size(file) > limit)
            throw new IOException("A patch build file is unrecognized or too large.");
        MessageDigest digest = PatchPlans.sha();
        long total = 0;
        byte[] bytes = new byte[64 * 1024];
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            for (int count; (count = input.read(bytes)) >= 0;) {
                checkpoint.check();
                total += count;
                if (total > limit) throw new IOException("A patch build file grew beyond its size limit.");
                digest.update(bytes, 0, count);
            }
        }
        return PatchPlans.hex(digest.digest());
    }

    private static List<Path> paths(Path tree, int limit, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        if (!Files.isDirectory(tree, NOFOLLOW)) throw new IOException("Patch build input is not a private directory.");
        List<Path> paths = new ArrayList<>();
        try (var stream = Files.walk(tree)) {
            var items = stream.iterator();
            while (items.hasNext()) {
                checkpoint.check();
                Path path = items.next();
                if (paths.size() >= limit) throw new IOException("Patch build input contains too many files.");
                if (!Files.isDirectory(path, NOFOLLOW) && !Files.isRegularFile(path, NOFOLLOW))
                    throw new IOException("Patch build input contains a link or special file.");
                paths.add(path);
            }
        }
        paths.sort(Comparator.comparing(path -> tree.relativize(path).toString()));
        return paths;
    }

    // Covers all app0 files because the pinned generator can discover optional loaded modules by layout.
    static String inputTree(Path tree, Checkpoint checkpoint) throws IOException, InterruptedException {
        MessageDigest digest = PatchPlans.sha();
        long remaining = MAX_INPUT_BYTES;
        for (Path path : paths(tree, 100000, checkpoint)) {
            digest.update(Files.isDirectory(path, NOFOLLOW) ? (byte)'d' : (byte)'f');
            digest.update(tree.relativize(path).toString().getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
            if (Files.isRegularFile(path, NOFOLLOW)) {
                long size = Files.size(path);
                if (size > remaining) throw new IOException("Game files exceed the private patch build size limit.");
                digest.update(fileHash(path, size, checkpoint).getBytes(StandardCharsets.US_ASCII));
                remaining -= size;
            }
        }
        return PatchPlans.hex(digest.digest());
    }

    /** Copy a bounded private input tree without links. Caller owns the empty staging directory. */
    static void copyInputTree(Path source, Path staged, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        long remaining = MAX_INPUT_BYTES;
        byte[] bytes = new byte[64 * 1024];
        for (Path path : paths(source, 100000, checkpoint)) {
            if (path.equals(source)) continue;
            Path target = staged.resolve(source.relativize(path));
            if (Files.isDirectory(path, NOFOLLOW)) {
                Files.createDirectory(target);
                continue;
            }
            if (!Files.isRegularFile(path, NOFOLLOW)) throw new IOException("Private source changed during staging.");
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                 var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                for (int count; (count = input.read(bytes)) >= 0;) {
                    checkpoint.check();
                    remaining -= count;
                    if (remaining < 0) throw new IOException("Private source exceeds the total copy limit.");
                    output.write(bytes, 0, count);
                }
            }
        }
    }

    private static byte[] inventory(Path folder, String key, String module, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        if (!key.matches("[a-f0-9]{64}") || !module.matches("libvitanative_[a-z0-9_]+\\.so"))
            throw new IOException("Invalid private patch artifact identity.");
        StringBuilder list = new StringBuilder("patch-build-v1\n").append(key).append('\n');
        long remaining = MAX_OUTPUT_BYTES;
        var required = new java.util.HashSet<>(List.of(module, "launch.txt", "game.img"));
        for (Path path : paths(folder, 129, checkpoint)) {
            if (path.equals(folder)) continue;
            String name = path.getFileName().toString();
            if (!folder.equals(path.getParent()) || !Files.isRegularFile(path, NOFOLLOW))
                throw new IOException("Unexpected files in private patch artifact.");
            if (MANIFEST.equals(name)) continue;
            if (!name.equals(module) && !name.equals("launch.txt") && !name.matches("[a-zA-Z0-9_-]{1,100}\\.img"))
                throw new IOException("Unexpected output in private patch artifact.");
            long size = Files.size(path);
            if (size == 0 || size > remaining) throw new IOException("Private patch artifact is empty or too large.");
            list.append(name).append(' ').append(size).append(' ').append(fileHash(path, size, checkpoint)).append('\n');
            remaining -= size;
            required.remove(name);
        }
        if (!required.isEmpty()) throw new IOException("The compiler returned an incomplete private patch build.");
        return list.toString().getBytes(StandardCharsets.US_ASCII);
    }

    static void seal(Path staged, String key, String module, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        byte[] manifest = inventory(staged, key, module, checkpoint);
        Files.write(staged.resolve(MANIFEST), manifest, StandardOpenOption.CREATE_NEW);
    }

    static boolean exact(Path folder, String key, String module, Checkpoint checkpoint)
            throws IOException, InterruptedException {
        if (Files.notExists(folder, NOFOLLOW)) return false;
        Path marker = folder.resolve(MANIFEST);
        if (!Files.isDirectory(folder, NOFOLLOW) || !Files.isRegularFile(marker, NOFOLLOW)
                || Files.size(marker) > 32768) throw new IOException("An existing private patch artifact is invalid.");
        byte[] expected = inventory(folder, key, module, checkpoint);
        if (!java.util.Arrays.equals(expected, Files.readAllBytes(marker))) {
            throw new IOException("An existing private patch artifact failed validation; it was not overwritten.");
        }
        return true;
    }
}
