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
        } finally { Files.deleteIfExists(staged); Files.deleteIfExists(file); Files.delete(dir); }
        System.out.println("Build queue recovery tests passed.");
    }
}
