package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Synthetic generation journal scenarios; all files live in a disposable temporary tree. */
public final class PreparedGenerationJournalTest {
    private static final String TITLE = "PCSE99997";
    private static final String INPUT = "same-original-executable";

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void reject(PreparedBuildRequest.Checkpoint action, String message) throws Exception {
        try { action.check(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Unexpected acceptance: " + message);
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path relative = source.relativize(path);
                Path destination = target.resolve(relative);
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path, destination);
            }
        }
    }

    private static void slot(Path root, String name, PreparedPlay.Edition edition, Path modules)
            throws Exception {
        Path slot = Files.createDirectories(root.resolve(name));
        Path output = Files.createDirectory(slot.resolve("modules"));
        copyTree(modules, output);
        Files.writeString(slot.resolve("edition"), edition.title() + "\n" + edition.version() + "\n"
                + edition.packageUpdated() + "\n" + edition.compatibility() + "\n");
        Files.write(slot.resolve("modules.sha256"), PreparedDataMatch.fingerprint(output, () -> {}));
        PreparedDataMatch.stampInput(Files.createTempDirectory(root.getParent(), "input-stamp-"), slot, INPUT);
    }

    private static Path stage(Path root, Path modules, String prefix) throws IOException {
        Path staged = Files.createDirectory(root.resolve(prefix));
        Path output = Files.createDirectory(staged.resolve("modules"));
        copyTree(modules, output);
        Files.write(staged.resolve("modules.sha256"), PreparedDataMatch.fingerprint(output, () -> {}));
        return staged;
    }

    private static void initialThree(Path base, Path modules) throws Exception {
        Path root = Files.createDirectory(base.resolve(TITLE));
        Files.createDirectory(root.resolve("fs"));
        slot(root, "prepared-play", new PreparedPlay.Edition(TITLE, "01.00", 1, "a".repeat(64)), modules);
        slot(root, "prepared-alternate", new PreparedPlay.Edition(TITLE, "01.00", 1, "b".repeat(64)), modules);
        slot(root, "prepared-upgrade", new PreparedPlay.Edition(TITLE, "01.00", 1, "c".repeat(64)), modules);
        Files.writeString(root.resolve(".prepared-upgrade-active"), "prepared-selection-v1\nprepared-play\n");
    }

    private static Path fixture(Path base) throws IOException {
        Path modules = Files.createDirectories(base.resolve("fixture/modules"));
        Files.write(modules.resolve("game.img"), new byte[]{1, 2, 3});
        Files.writeString(modules.resolve("launch.txt"), "arg $FILES/game.img\narg 1\narg 100000000000\n"
                + "env RECOMP_TITLE=" + TITLE + "\nenv RECOMP_GAME_VERSION=01.00\n"
                + "env RECOMP_LOG=0\nenv RECOMP_MODULES=\n");
        var elf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        elf.put(new byte[]{127, 'E', 'L', 'F', 2, 1, 1});
        elf.putShort(16, (short) 3).putShort(18, (short) 183).putInt(20, 1);
        Files.write(modules.resolve(PreparedPlay.library(TITLE)), elf.array());
        return modules;
    }

    private static List<String> snapshots(Path root, List<Path> paths) throws IOException {
        var result = new ArrayList<String>();
        for (Path path : paths) result.add(path.getFileName() + ":"
                + java.util.Base64.getEncoder().encodeToString(PreparedDataMatch.fingerprint(path, () -> {})));
        return result;
    }

    private static void generationsAndCleanup(Path base, Path modules) throws Exception {
        initialThree(base, modules);
        Path root = base.resolve(TITLE);
        List<Path> legacy = PreparedPlay.physicalSlots(root);
        List<String> oldBytes = snapshots(root, legacy);
        var old = PreparedPlay.recordedEdition(root, TITLE);
        var first = new PreparedPlay.Edition(TITLE, "01.00", 2, "d".repeat(64));
        var review = PreparedPlay.upgradeReview(root, old, first.compatibility());
        check(review != null, "three legacy generations should be eligible: valid=" + PreparedPlay.validSelector(root)
                + ", pending=" + PreparedPlay.pendingUpgrade(root) + ", active=" + old
                + ", retained=" + PreparedPlay.retainedSlots(root).stream()
                .map(path -> PreparedPlay.recordedSlot(root, TITLE, path)).toList());
        PreparedPlay.replaceUpgrade(root, stage(base, modules, "stage-one"), first, old, review, null, () -> {});
        check(PreparedPlay.open(root, TITLE, first.packageUpdated(), first.compatibility()).equals(first),
                "first generated edition was not selected");
        for (String token : List.of("a", "b", "c"))
            check(PreparedPlay.open(root, TITLE, 1, token.repeat(64)) == null, "old runtime token was aliased");
        check(snapshots(root, legacy).equals(oldBytes), "legacy copies changed during first generation commit");
        check(PreparedPlay.physicalSlots(root).size() == 4, "fourth generation slot was not created");

        old = PreparedPlay.recordedEdition(root, TITLE);
        var second = new PreparedPlay.Edition(TITLE, "01.00", 3, "e".repeat(64));
        review = PreparedPlay.upgradeReview(root, old, second.compatibility());
        check(review != null, "upgrade review must include four retained/current generations");
        List<Path> beforeSecond = PreparedPlay.physicalSlots(root);
        List<String> beforeSecondBytes = snapshots(root, beforeSecond);
        PreparedPlay.replaceUpgrade(root, stage(base, modules, "stage-two"), second, old, review, null, () -> {});
        check(PreparedPlay.open(root, TITLE, second.packageUpdated(), second.compatibility()).equals(second),
                "fifth generation was not selected");
        check(snapshots(root, beforeSecond).equals(beforeSecondBytes), "previous generations changed during second commit");
        check(PreparedPlay.physicalSlots(root).size() == 5, "generation journal stopped at four copies");
        check(PreparedPlay.retainedSlots(root).size() == 4, "retained inventory omitted an old generation");
        for (String token : List.of("a", "b", "c", "d"))
            check(PreparedPlay.open(root, TITLE, 1, token.repeat(64)) == null, "retained runtime token was aliased");

        // Historical generated journals are deliberately retained. A third replacement must
        // select the exact next generation, not the first non-active journal.
        var third = new PreparedPlay.Edition(TITLE, "01.00", 4, "f".repeat(64));
        List<Path> beforeThird = PreparedPlay.physicalSlots(root);
        List<String> beforeThirdBytes = snapshots(root, beforeThird);
        check(PreparedPlay.upgradeEligible(root, second, third.compatibility()), "third structural review unavailable");
        Path corrupt = beforeThird.get(0).resolve("modules/game.img");
        byte[] original = Files.readAllBytes(corrupt);
        Files.write(corrupt, new byte[]{(byte)(original[0] ^ 1), original[1], original[2]});
        check(PreparedPlay.upgradeEligible(root, second, third.compatibility()),
                "payload work leaked into structural catalogue readiness");
        check(PreparedPlay.upgradeReview(root, second, third.compatibility()) == null,
                "structural readiness authorized a damaged retained generation");
        Files.write(corrupt, original);
        var thirdReview = PreparedPlay.upgradeReview(root, second, third.compatibility());
        check(thirdReview != null, "third full review unavailable");
        PreparedPlay.replaceUpgrade(root, stage(base, modules, "stage-three"), third, second, thirdReview, null, () -> {});
        check(third.equals(PreparedPlay.open(root, TITLE, third.packageUpdated(), third.compatibility())),
                "third generation did not become active");
        check(snapshots(root, beforeThird).equals(beforeThirdBytes), "third publication changed old slots");

        // Interrupt another replacement after the atomic candidate move while all earlier
        // generations and their journals are still present, then restart the exact recovery.
        var fourth = new PreparedPlay.Edition(TITLE, "01.00", 5, "1".repeat(64));
        List<Path> beforeFourth = PreparedPlay.physicalSlots(root);
        List<String> beforeFourthBytes = snapshots(root, beforeFourth);
        var fourthReview = PreparedPlay.upgradeReview(root, third, fourth.compatibility());
        check(fourthReview != null, "fourth full review unavailable");
        Path candidate = root.resolve("prepared-generation-00000000000000000004");
        reject(() -> PreparedPlay.replaceUpgrade(root, stage(base, modules, "stage-four"), fourth,
                third, fourthReview, null, () -> {
                    if (Files.isDirectory(candidate)) throw new IOException("injected fourth-generation interruption");
                }), "interrupt fourth publication after candidate move");
        String identity = PreparedPlay.pendingUpgradeIdentity(root, TITLE);
        check(identity != null && identity.equals(PreparedPlay.pendingUpgradeReview(root, TITLE)),
                "fourth pending review did not identify exact newest generation");
        check(PreparedPlay.pendingUpgrade(root) && !PreparedPlay.validSelector(root)
                && PreparedPlay.open(root, TITLE, fourth.packageUpdated(), fourth.compatibility()) == null,
                "pending generation must not launch");
        check(third.equals(PreparedPlay.recordedEdition(root, TITLE)), "pending catalogue lost active edition");
        reject(() -> PreparedPlay.recoverUpgrade(root, TITLE, third.compatibility(),
                fourth.packageUpdated(), () -> {}), "wrong runtime token on repeated recovery");
        Files.write(corrupt, new byte[]{(byte)(original[0] ^ 1), original[1], original[2]});
        check(identity.equals(PreparedPlay.pendingUpgradeIdentity(root, TITLE))
                && PreparedPlay.pendingUpgradeReview(root, TITLE) == null,
                "metadata-only pending identity bypassed full payload review");
        reject(() -> PreparedPlay.recoverUpgrade(root, TITLE, fourth.compatibility(),
                fourth.packageUpdated(), () -> {}), "tampered old generation on repeat recovery");
        Files.write(corrupt, original);
        Path unexpected = Files.createDirectory(root.resolve("prepared-generation-00000000000000000005"));
        check(PreparedPlay.pendingUpgradeIdentity(root, TITLE) == null,
                "ambiguous future generation inventory was accepted");
        reject(() -> PreparedPlay.recoverUpgrade(root, TITLE, fourth.compatibility(),
                fourth.packageUpdated(), () -> {}), "unexpected future generation on repeat recovery");
        Files.delete(unexpected);
        PreparedPlay.recoverUpgrade(root, TITLE, fourth.compatibility(), fourth.packageUpdated(), () -> {});
        check(fourth.equals(PreparedPlay.open(root, TITLE, fourth.packageUpdated(), fourth.compatibility()))
                && !PreparedPlay.pendingUpgrade(root), "repeated recovery selected a historical journal");
        check(snapshots(root, beforeFourth).equals(beforeFourthBytes), "repeat recovery changed protected copies");

        reject(() -> PreparedPlay.verifyActiveForCleanup(root, TITLE, () -> {}),
                "cleanup before fresh guest-frame proof");
        List<Path> retained = PreparedPlay.retainedSlots(root);
        var unverified = new GameRemoval.Item(GameRemoval.Category.UNVERIFIED_ROLLBACK, 1, retained);
        reject(() -> GameRemoval.verifyReview(List.of(unverified), List.of(unverified),
                Set.of(GameRemoval.Category.UNVERIFIED_ROLLBACK)), "unverified rollback cleanup");
        check(retained.stream().allMatch(Files::isDirectory), "a retained generation was removed before proof");

        check(PreparedPlay.noteFrame(root, PreparedPlay.slot(root, false), 7, 8),
                "fresh synthetic guest frame was not recorded");
        PreparedPlay.verifyActiveForCleanup(root, TITLE, () -> {});
        var cleanup = new GameRemoval.Item(GameRemoval.Category.RETAINED_BUILD, 1, retained);
        check(cleanup.selectable() && cleanup.targets().size() == 6, "cleanup review omitted explicit retained count");
        GameRemoval.verifyReview(List.of(cleanup), List.of(cleanup), Set.of(GameRemoval.Category.RETAINED_BUILD));
        var remove = GameRemoval.class.getDeclaredMethod("removeSelected", Path.class, Path.class, List.class, Set.class);
        remove.setAccessible(true);
        var result = (GameRemoval.Result) remove.invoke(null, base, base, List.of(cleanup),
                Set.of(GameRemoval.Category.RETAINED_BUILD));
        check(result.removedItems() == 6 && retained.stream().noneMatch(path -> Files.exists(path)),
                "explicit cleanup did not remove exactly six reviewed generations");
        check(Files.isDirectory(PreparedPlay.slot(root, false)), "cleanup removed the active generation");
        check(PreparedPlay.open(root, TITLE, fourth.packageUpdated(), fourth.compatibility()).equals(fourth),
                "active generation stopped working after reviewed cleanup");
    }

    private static void interruptedResume(Path base, Path modules) throws Exception {
        initialThree(base, modules);
        Path root = base.resolve(TITLE);
        List<Path> original = PreparedPlay.physicalSlots(root);
        List<String> originalBytes = snapshots(root, original);
        var old = PreparedPlay.recordedEdition(root, TITLE);
        var next = new PreparedPlay.Edition(TITLE, "01.00", 4, "f".repeat(64));
        var review = PreparedPlay.upgradeReview(root, old, next.compatibility());
        Path candidate = root.resolve("prepared-generation-00000000000000000001");
        reject(() -> PreparedPlay.replaceUpgrade(root, stage(base, modules, "interrupted-stage"),
                next, old, review, null, () -> {
                    if (Files.isDirectory(candidate)) throw new IOException("injected process interruption");
                }), "interrupted selector swap");
        check(PreparedPlay.pendingUpgrade(root) && !PreparedPlay.validSelector(root),
                "interrupted candidate did not fail closed");
        check(PreparedPlay.pendingUpgradeReview(root, TITLE) != null,
                "interrupted candidate is not resumable from persisted state");
        check(PreparedPlay.open(root, TITLE, next.packageUpdated(), next.compatibility()) == null,
                "pending candidate was launched before selector recovery");
        check(snapshots(root, original).equals(originalBytes), "interruption changed a legacy copy");
        reject(() -> PreparedPlay.recoverUpgrade(root, TITLE, "0".repeat(64), next.packageUpdated(), () -> {}),
                "resume with a mismatched runtime token");
        check(PreparedPlay.pendingUpgrade(root), "wrong-token refusal cleared the journal");
        Path tampered = original.get(0).resolve("modules/game.img");
        byte[] bytes = Files.readAllBytes(tampered);
        Files.write(tampered, new byte[]{(byte) (bytes[0] ^ 1), bytes[1], bytes[2]});
        reject(() -> PreparedPlay.recoverUpgrade(root, TITLE, next.compatibility(),
                next.packageUpdated(), () -> {}), "resume after a protected generation changed");
        check(PreparedPlay.pendingUpgrade(root) && !PreparedPlay.validSelector(root),
                "changed protected generation was selected or discarded");
        Files.write(tampered, bytes);

        // A new call re-reads only persisted state, modeling a fresh process after restart.
        PreparedPlay.recoverUpgrade(root, TITLE, next.compatibility(), next.packageUpdated(), () -> {});
        check(!PreparedPlay.pendingUpgrade(root) && PreparedPlay.validSelector(root),
                "restart resume did not atomically finish the selector");
        check(PreparedPlay.open(root, TITLE, next.packageUpdated(), next.compatibility()).equals(next),
                "resumed generation is not playable by its matching runtime");
        check(snapshots(root, original).equals(originalBytes), "restart resume changed any protected copy");
    }

    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory("vn-generation-journal-");
        try {
            Path modules = args.length == 0 ? fixture(base) : Path.of(args[0]);
            generationsAndCleanup(Files.createDirectory(base.resolve("generations")), modules);
            interruptedResume(Files.createDirectory(base.resolve("interrupted")), modules);
            System.out.println("Prepared generation journal: seven accumulated slots, repeated interrupted recovery, metadata vs payload review, pre-frame refusal, and exact cleanup count passed.");
        } finally { HostedBuild.remove(base); }
    }
}
