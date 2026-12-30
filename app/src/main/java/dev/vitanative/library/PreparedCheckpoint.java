package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;

/** A completed private compiler result is only a cache. Never reopen its tools or publication tree. */
final class PreparedCheckpoint {
    private PreparedCheckpoint() {}
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;

    static String digest(String... fields) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, hash.digest()));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static Path workspace(Path files, String title, String id) {
        if (!PreparedPlay.validTitle(title) || !BuildAttempt.validToken(id)) throw new IllegalArgumentException();
        return files.resolve(".prepared-build-" + title + "-"
                + Long.toUnsignedString(UUID.fromString(id).getLeastSignificantBits()));
    }

    private static byte[] proof(BuildQueueRecovery.Plan plan, PreparedPlay.Edition edition,
                                String input, byte[] output) {
        if (plan.startup() != null)
            return digest("prepared-plain-startup-1", plan.id(), plan.source(), plan.startup().encode(),
                    edition.toString(), input, Base64.getEncoder().encodeToString(output))
                    .getBytes(StandardCharsets.US_ASCII);
        return digest("prepared-stage-1", plan.id(), plan.source(), edition.toString(), input,
                Base64.getEncoder().encodeToString(output)).getBytes(StandardCharsets.US_ASCII);
    }

    static void seal(Path work, Path attempt, BuildQueueRecovery.Plan plan, PreparedPlay.Edition edition, String input,
                     PreparedBuildRequest.Checkpoint check) throws IOException {
        if (edition.compatibility() == null) return;
        Path modules = work.resolve("compiled/modules");
        PreparedPlay.verify(modules, edition);
        byte[] fingerprint = PreparedDataMatch.fingerprint(modules, check);
        var bytes = proof(plan, edition, input, fingerprint);
        // Install a separate content stamp alongside the modules, also on a verified restore.
        Path stamp = Files.write(attempt.resolve("modules.sha256"), fingerprint, StandardOpenOption.CREATE_NEW);
        Files.move(stamp, modules.resolveSibling("modules.sha256"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        Path receipt = Files.write(attempt.resolve("compile.sha256"), bytes, StandardOpenOption.CREATE_NEW);
        Files.move(receipt, work.resolve("compile.sha256"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    // At most one older active checkpoint survives repeated interruptions. A waiting
    // attempt has no output of its own. Presence of a receipt alone never authorizes reuse.
    static BuildQueueRecovery.Plan remember(Path files, BuildQueueRecovery.Plan next, BuildQueueRecovery.Entry review) {
        if (review == null || review.plan() == null || !review.plan().source().equals(next.source())
                || !java.util.Objects.equals(review.plan().startup(), next.startup())) return next;
        var plan = review.plan();
        String candidate = plan.fallback();
        if (review.stage() == BuildQueueRecovery.Stage.ACTIVE) {
            Path previous = workspace(files, review.title(), plan.id());
            if (hasReceipt(previous)) candidate = plan.id();
        }
        return new BuildQueueRecovery.Plan(next.id(), next.source(), next.workers(), next.shaders(),
                next.internal(), next.rebuild(), candidate, next.startup());
    }

    // A torn newer receipt must not evict the last plausible fallback. Actual
    // reuse still requires a fresh fingerprint of both source and private copy.
    private static boolean hasReceipt(Path work) {
        Path receipt = work.resolve("compile.sha256");
        try {
            if (!Files.isDirectory(work, NO_LINK) || !Files.isDirectory(work.resolve("compiled"), NO_LINK)
                    || !Files.isDirectory(work.resolve("compiled/modules"), NO_LINK)
                    || !Files.isRegularFile(receipt, NO_LINK)) return false;
            try (var input = Files.newInputStream(receipt, NO_LINK)) {
                return new String(StreamReads.read(input, 65), StandardCharsets.US_ASCII).matches("[0-9a-f]{64}");
            }
        } catch (IOException | SecurityException unavailable) { return false; }
    }

    static Path restore(Path files, Path attempt, BuildQueueRecovery.Entry review, PreparedPlay.Edition edition,
                        String input, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (review == null || review.plan() == null
                || edition.compatibility() == null || !review.title().equals(edition.title())
                || !edition.version().equals(review.revision())) return null;
        var plan = review.plan();
        if (review.stage() == BuildQueueRecovery.Stage.ACTIVE) {
            var current = restoreOne(files, attempt, plan, edition, input, check);
            if (current != null) return current;
        }
        if (plan.fallback() == null) return null;
        check.check();
        var previous = new BuildQueueRecovery.Plan(plan.fallback(), plan.source(), plan.workers(),
                plan.shaders(), plan.internal(), plan.rebuild(), null, plan.startup());
        return restoreOne(files, Files.createDirectory(attempt.resolve("prior")), previous, edition, input, check);
    }

    private static Path restoreOne(Path files, Path attempt, BuildQueueRecovery.Plan plan, PreparedPlay.Edition edition,
                                   String input, PreparedBuildRequest.Checkpoint check) throws IOException {
        Path work = workspace(files, edition.title(), plan.id());
        Path source = work.resolve("compiled/modules"), receipt = work.resolve("compile.sha256");
        if (!Files.isDirectory(work, NO_LINK) || !Files.isDirectory(source.getParent(), NO_LINK)
                || !Files.isRegularFile(receipt, NO_LINK)) return null;
        try {
            byte[] saved;
            try (var in = Files.newInputStream(receipt, NO_LINK)) { saved = StreamReads.read(in, 65); }
            if (saved.length != 64) return null;
            PreparedPlay.verify(source, edition);
            if (!MessageDigest.isEqual(saved, proof(plan, edition, input,
                    PreparedDataMatch.fingerprint(source, check)))) return null;

            // A previous process may have left children. Copy only regular module files, then verify
            // the new bytes independently before use. Never rename or modify old scratch.
            Path result = Files.createDirectory(attempt.resolve("recovered"));
            Path modules = Files.createDirectory(result.resolve("modules"));
            long left = 2L << 30;
            int entries = 0;
            try (var paths = Files.list(source)) {
                var it = paths.iterator();
                byte[] buffer = new byte[65536];
                while (it.hasNext()) {
                    Path path = it.next();
                    if (++entries > 18 || !Files.isRegularFile(path, NO_LINK)) return null;
                    try (var in = Files.newInputStream(path, NO_LINK);
                         var out = Files.newOutputStream(modules.resolve(path.getFileName()), StandardOpenOption.CREATE_NEW)) {
                        for (int count; (count = in.read(buffer)) != -1;) {
                            check.check();
                            if (count == 0 || (left -= count) < 0) return null;
                            out.write(buffer, 0, count);
                        }
                    }
                }
            }
            PreparedPlay.verify(modules, edition);
            return MessageDigest.isEqual(saved, proof(plan, edition, input,
                    PreparedDataMatch.fingerprint(modules, check))) ? result : null;
        } catch (IOException | java.io.UncheckedIOException invalid) {
            check.check();
            IOException failure = invalid instanceof IOException io ? io : ((java.io.UncheckedIOException) invalid).getCause();
            if (BuildWorkspaceFiles.exhausted(failure)) throw failure;
            return null;
        }
    }
}
