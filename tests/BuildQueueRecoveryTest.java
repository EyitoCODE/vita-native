package dev.vitanative.library;

import java.nio.file.Files;

public final class BuildQueueRecoveryTest {
    private static void require(boolean result) { if (!result) throw new AssertionError(); }

    private static void hangAfterStaging(java.nio.file.Path dir, String mode) throws Exception {
        var store = new BuildQueueRecovery(dir);
        if (mode.equals("committed")) {
            store.put(new BuildQueueRecovery.Entry("PCSE00001", BuildQueueRecovery.Kind.GAME,
                    BuildQueueRecovery.Stage.ACTIVE));
        }
        // Simulate the incomplete next publication at the point before atomic move.
        Files.writeString(dir.resolve("build-queue-review-v1.pending"), "1\nPCSE00002:UPDATE:ACT");
        System.out.println("READY");
        System.out.flush();
        new java.util.concurrent.CountDownLatch(1).await();
    }

    private static void killedWriterIsReviewOnly(String mode) throws Exception {
        var dir = Files.createTempDirectory("queue-killed-writer");
        var launcher = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java");
        var child = new ProcessBuilder(launcher.toString(), "-cp", System.getProperty("java.class.path"),
                BuildQueueRecoveryTest.class.getName(), "--killed-writer", dir.toString(), mode)
                .redirectErrorStream(true).start();
        try (var output = child.inputReader()) {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!output.ready() && child.isAlive() && System.nanoTime() < deadline) Thread.sleep(10);
            require(output.ready() && "READY".equals(output.readLine()));
            child.destroyForcibly();
            require(child.waitFor(10, java.util.concurrent.TimeUnit.SECONDS));
            require(child.exitValue() != 0);
            var after = new BuildQueueRecovery(dir);
            var recovered = after.entries();
            if (mode.equals("committed")) {
                require(recovered.size() == 1 && recovered.get(0).title().equals("PCSE00001")
                        && recovered.get(0).stage() == BuildQueueRecovery.Stage.ACTIVE);
            } else require(recovered.isEmpty());
            require(recovered.stream().noneMatch(e -> e.title().equals("PCSE00002")));
            var next = new BuildQueueRecovery.Entry("PCSE00003", BuildQueueRecovery.Kind.PATCH,
                    BuildQueueRecovery.Stage.WAITING);
            after.put(next);
            require(new BuildQueueRecovery(dir).entries().contains(next));
            var prepared = new BuildQueueRecovery.Entry("PCSE00004", BuildQueueRecovery.Kind.PREPARED,
                    BuildQueueRecovery.Stage.WAITING);
            after.put(prepared);
            require(new BuildQueueRecovery(dir).entries().contains(prepared));
            var reviewed = new BuildQueueRecovery.Entry(prepared.title(), prepared.kind(), prepared.stage(), null, "01.02");
            after.put(reviewed);
            after.waitingOrder(java.util.List.of(reviewed.title(), next.title()));
            var restored = new BuildQueueRecovery(dir).entries();
            require(restored.indexOf(reviewed) >= 0 && restored.indexOf(reviewed) < restored.indexOf(next));
            require(!restored.contains(prepared));
            after.putAll(java.util.List.of(next, reviewed));
            restored = after.entries();
            require(restored.indexOf(next) >= 0 && restored.indexOf(next) < restored.indexOf(reviewed));
            String token = "aaaaaaaa-1111-2222-3333-444444444444";
            var active = new BuildQueueRecovery.Entry(next.title(), BuildQueueRecovery.Kind.PREPARED,
                    BuildQueueRecovery.Stage.ACTIVE, token, "01.02");
            var interrupted = new BuildAttempt(token, 1, 1, 6, BuildAttempt.Outcome.INTERRUPTED,
                    BuildFeedback.Cause.INTERRUPTED, 0);
            require(active.interruptedStage(interrupted).equals(BuildFeedback.stageName(6)));
            require(reviewed.interruptedStage(interrupted).isEmpty());
            require(active.interruptedStage(interrupted.finish(BuildAttempt.Outcome.SUCCESS,
                    BuildFeedback.Cause.UNKNOWN, 0)).isEmpty());
            require(active.interruptedStage(new BuildAttempt("bbbbbbbb-1111-2222-3333-444444444444", 1, 1, 6,
                    interrupted.outcome(), interrupted.cause(), 0)).isEmpty());
            after.remove(prepared);
            require(after.entries().contains(reviewed));
            try {
                new BuildQueueRecovery.Entry(prepared.title(), prepared.kind(), prepared.stage(), null, "../01");
                throw new AssertionError("Invalid edition");
            } catch (IllegalArgumentException expected) { }

            require(!Files.exists(dir.resolve("build-queue-review-v1.pending")));
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                child.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            }
            Files.deleteIfExists(dir.resolve("build-queue-review-v1.pending"));
            Files.deleteIfExists(dir.resolve("build-queue-review-v1"));
            Files.delete(dir);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("--killed-writer")) {
            hangAfterStaging(java.nio.file.Path.of(args[1]), args[2]);
            return;
        }
        var queue = new PendingBuildQueue<String>();
        queue.put("A", "first");
        Object first = queue.handle("A");
        queue.put("A", "replacement");
        queue.put("B", "other");
        require(!queue.moveReviewed("A", first, false) && queue.removeReviewed("A", first) == null);
        Object replacement = queue.handle("A");
        require(queue.moveReviewed("A", replacement, false) && queue.peek().equals("other"));
        require(queue.removeFirst(queue.peek()) && queue.handle("B") == null);
        require("replacement".equals(queue.removeReviewed("A", replacement)) && queue.handle("A") == null);
        String pkgId = "PCSA00011", revision = "01.00";
        var original = new PreparedPlay.Edition(pkgId, revision, 123L, "a".repeat(64));
        var changed = new PreparedPlay.Edition(pkgId, revision, 124L, "a".repeat(64));
        var buildPlan = new BuildQueueRecovery.Plan("aaaaaaaa-1111-2222-3333-444444444444", "b".repeat(64), 1, 1, false, true);
        var pending = new BuildQueueRecovery.Entry(pkgId, BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.WAITING, null, revision, buildPlan);
        require(pending.packageTarget(pkgId, revision, original, original, false, false, false, false));
        require(!pending.packageTarget("PCSB00011", revision, original, original, false, false, false, false));
        require(!pending.packageTarget(pkgId, "01.01", original, original, false, false, false, false));
        require(!pending.packageTarget(pkgId, revision, original, changed, false, false, false, false));
        require(!pending.packageTarget(pkgId, revision, original, null, true, false, false, false));
        require(!pending.packageTarget(pkgId, revision, null, null, true, false, false, false));
        require(!pending.packageTarget(pkgId, revision, original, original, false, true, false, false));
        require(!pending.packageTarget(pkgId, revision, original, original, false, false, true, false));
        require(!pending.packageTarget(pkgId, revision, original, original, false, false, false, true));
        var freshPlan = new BuildQueueRecovery.Plan(buildPlan.id(), buildPlan.source(), 1, 1, false, false);
        var pendingFresh = new BuildQueueRecovery.Entry(pkgId, BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.WAITING, null, revision, freshPlan);
        require(pendingFresh.packageTarget(pkgId, revision, null, null, true, false, false, false));
        require(!pendingFresh.packageTarget(pkgId, revision, null, original, false, false, false, false));
        require(!pendingFresh.packageTarget(pkgId, revision, original, original, false, false, false, false));
        require(!new BuildQueueRecovery.Entry(pkgId, BuildQueueRecovery.Kind.PREPARED, BuildQueueRecovery.Stage.WAITING,
                null, revision).packageTarget(pkgId, revision, null, null, true, false, false, false));
        killedWriterIsReviewOnly("fresh");
        killedWriterIsReviewOnly("committed");
        int start = 23 * 60, end = 7 * 60;
        require(BuildStartWindow.check(true, false, true, start - 1, start, end) == BuildStartWindow.Wait.POWER_AND_WINDOW);
        require(BuildStartWindow.check(true, true, true, start - 1, start, end) == BuildStartWindow.Wait.WINDOW);
        require(BuildStartWindow.check(true, false, true, start, start, end) == BuildStartWindow.Wait.POWER);
        require(BuildStartWindow.check(true, true, true, start, start, end) == BuildStartWindow.Wait.NONE);
        require(BuildStartWindow.check(false, false, true, 0, start, end) == BuildStartWindow.Wait.NONE);
        require(BuildStartWindow.check(false, false, true, end - 1, start, end) == BuildStartWindow.Wait.NONE);
        require(BuildStartWindow.check(false, true, true, end, start, end) == BuildStartWindow.Wait.WINDOW);
        require(BuildStartWindow.check(false, false, true, 8 * 60, 8 * 60, 16 * 60) == BuildStartWindow.Wait.NONE);
        require(BuildStartWindow.check(false, false, true, 16 * 60, 8 * 60, 16 * 60) == BuildStartWindow.Wait.WINDOW);
        require(BuildStartWindow.check(true, false, true, 0, start, start) == BuildStartWindow.Wait.POWER);
        require(BuildStartWindow.check(false, false, false, 14 * 60, start, end) == BuildStartWindow.Wait.NONE);

        var dir = Files.createTempDirectory("queue-review-test");
        var file = dir.resolve("build-queue-review-v1");
        var store = new BuildQueueRecovery(dir);
        var staged = dir.resolve("build-queue-review-v1.pending");
        try {
            require(store.entries().isEmpty());
            for (int i = 0; i < 66; i++) store.put(new BuildQueueRecovery.Entry(
                    "PCSE" + String.format(java.util.Locale.ROOT, "%05d", i), BuildQueueRecovery.Kind.GAME,
                    BuildQueueRecovery.Stage.WAITING));
            require(new BuildQueueRecovery(dir).entries().size() == 64);
            require(store.entries().get(0).title().equals("PCSE00002"));
            var active = new BuildQueueRecovery.Entry("PCSE00065", BuildQueueRecovery.Kind.PATCH,
                    BuildQueueRecovery.Stage.ACTIVE);
            Files.writeString(staged, "incomplete");
            require(!new BuildQueueRecovery(dir).entries().contains(active));
            store.put(active);
            require(!Files.exists(staged));
            require(new BuildQueueRecovery(dir).entries().contains(active));
            store.remove(active.title());
            require(new BuildQueueRecovery(dir).entries().size() == 63);
            require(Files.readString(file).matches("1\\n(?:PCS[A-I][0-9]{5}:(GAME|UPDATE|PATCH):(WAITING|ACTIVE)\\n)*"));
            Files.writeString(file, "x".repeat(2049));
            require(store.entries().isEmpty());
            Files.writeString(file, "1\nPCSE00001:UPDATE:ACTIVE\nPCSE00001:UPDATE:ACTIVE\n");
            require(store.entries().isEmpty());
            store.put(active);
            require(store.entries().equals(java.util.List.of(active)));
            var batch = java.util.stream.IntStream.range(1, 71).mapToObj(i ->
                    new BuildQueueRecovery.Entry("PCSB" + String.format(java.util.Locale.ROOT, "%05d", i),
                            BuildQueueRecovery.Kind.GAME, BuildQueueRecovery.Stage.WAITING)).toList();
            store.putAll(batch);
            var recovered = new BuildQueueRecovery(dir).entries();
            require(recovered.size() == 64);
            require(recovered.get(0).equals(active));
            require(recovered.subList(1, 64).equals(batch.subList(7, 70)));
            store.putAll(java.util.List.of());
            require(store.entries().equals(recovered));
            for (var e : recovered) store.remove(e);
            var full = java.util.stream.IntStream.range(0, 64).mapToObj(i ->
                    new BuildQueueRecovery.Entry("PCSB" + String.format(java.util.Locale.ROOT, "%05d", i),
                            BuildQueueRecovery.Kind.PREPARED, BuildQueueRecovery.Stage.ACTIVE,
                            java.util.UUID.randomUUID().toString(), "1234.56")).toList();
            store.putAll(full);
            require(new BuildQueueRecovery(dir).entries().equals(full));
            var scoped = full.stream().map(e -> new BuildQueueRecovery.Entry(e.title(), e.kind(), e.stage(),
                    e.attemptToken(), e.revision(), new BuildQueueRecovery.Plan(java.util.UUID.randomUUID().toString(),
                    "a".repeat(64), 2, 3, true, false, java.util.UUID.randomUUID().toString()))).toList();
            store.putAll(scoped);
            require(new BuildQueueRecovery(dir).entries().equals(scoped));
            var firstJob = scoped.get(0);
            var old = new BuildQueueRecovery.Entry(firstJob.title(), firstJob.kind(), BuildQueueRecovery.Stage.WAITING,
                    null, firstJob.revision(), firstJob.plan());
            var newer = new BuildQueueRecovery.Entry(old.title(), old.kind(), old.stage(), null, old.revision(),
                    new BuildQueueRecovery.Plan(java.util.UUID.randomUUID().toString(), old.plan().source(), 2, 3, true, false));
            store.put(old);
            store.put(newer);
            store.remove(old);
            require(store.entries().contains(newer) && !store.entries().contains(old));
            Files.writeString(file, "1\n" + newer.encode() + "/invalid\n");
            require(store.entries().isEmpty());
        } finally { Files.deleteIfExists(staged); Files.deleteIfExists(file); Files.delete(dir); }
        System.out.println("Build queue recovery tests passed.");
    }
}
