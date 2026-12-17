package dev.vitanative.library;

import java.nio.file.Files;

public final class BuildQueueRecoveryTest {
    private static void require(boolean result) { if (!result) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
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
        } finally { Files.deleteIfExists(staged); Files.deleteIfExists(file); Files.delete(dir); }
        System.out.println("Build queue recovery tests passed.");
    }
}
