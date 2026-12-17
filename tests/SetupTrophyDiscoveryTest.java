package dev.vitanative.library;

import java.io.IOException;
import java.util.Set;

public final class SetupTrophyDiscoveryTest {
    private static final String USER = "ux0/user/00";
    private static final String GUID = "NPWR12345_00";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        check(SetupTrophyDiscovery.sets(USER, (parent, name) -> {
            check(parent.equals(USER) && name.equals("trophy"), "only the selected user's trophy folder");
            throw new SetupTrophyDiscovery.MissingFolder();
        }, ignored -> { throw new AssertionError("no scan for a save-only user"); }).isEmpty(),
                "a readable save-only user has no trophy sets");

        check(SetupTrophyDiscovery.sets(USER, (parent, name) -> {
            if (name.equals("trophy")) return parent + "/trophy";
            check(parent.equals(USER + "/trophy") && name.equals("data"), "exact trophy data path");
            throw new SetupTrophyDiscovery.MissingFolder();
        }, ignored -> { throw new AssertionError("no scan without a data folder"); }).isEmpty(),
                "a missing data folder is empty when its parent was readable");

        SetupTrophyDiscovery.Folder<String> present = (parent, name) -> parent + "/" + name;
        check(SetupTrophyDiscovery.sets(USER, present, data -> {
            check(data.equals(USER + "/trophy/data"), "never fall back to a different user");
            return Set.of(GUID);
        }).equals(Set.of(GUID)), "intact trophy folder still imports exact sets");
        check(SetupTrophyDiscovery.sets(USER, present, data -> Set.of()).isEmpty(), "readable empty data");

        var unavailable = new IOException("provider unavailable or folder ambiguous");
        try {
            SetupTrophyDiscovery.sets(USER, (parent, name) -> { throw unavailable; }, ignored -> Set.of());
            throw new AssertionError("read failures must remain pending");
        } catch (IOException expected) {
            check(expected == unavailable, "do not replace a failed lookup with an empty result");
        }
        try {
            SetupTrophyDiscovery.sets(USER, present, ignored -> { throw unavailable; });
            throw new AssertionError("a partial catalog must remain pending");
        } catch (IOException expected) {
            check(expected == unavailable, "do not swallow a failed catalog query");
        }
        try {
            SetupTrophyDiscovery.sets(USER, (parent, name) -> { throw new SecurityException("revoked"); }, ignored -> Set.of());
            throw new AssertionError("revoked permission must remain pending");
        } catch (SecurityException expected) {}
        String first = SetupTrophyStatus.checked(3, 1, 0, 0, 2, 1, 1, 1);
        check(first.startsWith("Latest trophy check: 2 newly imported, 1 already unlocked"),
                "first scan reports imports and pre-existing unlocks separately");
        check(first.contains("1 waiting for a local match or access, 1 could not be imported"),
                "deferred and rejected sets remain visible");
        String retry = SetupTrophyStatus.checked(3, 2, 2, 1, 3, 4, 1, 0);
        check(retry.startsWith("Latest trophy check: 1 newly imported, 3 already unlocked"),
                "retry shows this pass, not lifetime import counts");
        check(retry.contains("(across runs): 3 imported, 4 already unlocked when checked, 2 sets handled"),
                "retry preserves cumulative counts");
        String unchanged = SetupTrophyStatus.checked(2, 2, 3, 4, 3, 4, 0, 0);
        check(unchanged.startsWith("Latest trophy check: 0 newly imported, 0 already unlocked among newly checked sets"),
                "previously handled sets do not count again");
        String emptied = SetupTrophyStatus.checked(0, 2, 3, 4, 3, 4, 0, 0);
        check(emptied.startsWith("No Vita3K trophy sets found") && emptied.contains("(across runs): 3 imported"),
                "empty source on retry does not hide past results");
        String empty = SetupTrophyStatus.checked(0, 0, 0, 0, 0, 0, 0, 0);
        check(!empty.contains("totals"), "save-only setup has no trophy totals");
        check(SetupTrophyStatus.display("Trophies: 2 imported").equals("Trophy setup totals (across runs): 2 imported"),
                "old saved summaries still read as cumulative");
        check(SetupTrophyStatus.display(first).equals(first), "new saved summaries are not relabeled");
        System.out.println("Setup trophy discovery and first-pass, retry, and legacy summaries passed.");
    }
}
