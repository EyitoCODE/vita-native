package dev.vitanative.library;

import java.nio.file.Files;

public final class BuildQueueRecoveryTest {
    private static void require(boolean result) { if (!result) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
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
