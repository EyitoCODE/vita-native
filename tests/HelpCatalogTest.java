package dev.vitanative.library;

/** Offline-search fixture for future authorized candidate testing. */
public final class HelpCatalogTest {
    public static void main(String[] args) {
        var prepared = HelpCatalog.articles(true, false, false);
        require(prepared.size() == 19);
        require(HelpCatalog.search(prepared, "").size() == 19);
        require(HelpCatalog.search(prepared, "  Fírmware  ").get(0).id().equals("firmware"));
        require(HelpCatalog.search(prepared, "frame pacing").stream().anyMatch(a -> a.id().equals("graphics")));
        require(HelpCatalog.search(prepared, "sd card").stream().anyMatch(a -> a.id().equals("storage")));
        require(HelpCatalog.search(prepared, "qzxx-nomatch").isEmpty());
        require(prepared.stream().filter(a -> a.id().equals("build")).findFirst().orElseThrow().answer().contains("ARM ELF"));
        require(HelpCatalog.articles(false, true, true).stream().filter(a -> a.id().equals("firmware"))
                .findFirst().orElseThrow().answer().contains("official PS Vita 3.74 PUP"));
        require(SetupGuide.stepCount() == 5);
        require(SetupGuide.stepTitle(0).equals("Link your games") && SetupGuide.stepTitle(4).equals("Play and troubleshoot"));
        for (boolean preparedOnly : new boolean[]{false, true}) {
            for (boolean rawPup : new boolean[]{false, true}) {
                for (boolean packages : new boolean[]{false, true}) {
                    var exact = HelpCatalog.articles(preparedOnly, rawPup, packages);
                    for (String id : new String[]{"setup", "storage", "firmware", "build", "play", "launch-failure"})
                        require(exact.stream().filter(a -> a.id().equals(id)).count() == 1);
                    require(exact.stream().filter(a -> a.id().equals("faq-update")).findFirst().orElseThrow().answer().contains("check manually"));
                    require(exact.stream().filter(a -> a.id().equals("faq-update")).findFirst().orElseThrow().answer().contains("explicitly approve installation"));
                }
            }
        }
        System.out.println("Offline help search, 5 walkthrough steps, 8 capability combinations and explicit install guidance passed.");
    }

    private static void require(boolean ok) { if (!ok) throw new AssertionError("Help catalog mismatch"); }
}
