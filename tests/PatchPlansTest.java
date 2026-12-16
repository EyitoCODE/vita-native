package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;

public final class PatchPlansTest {
    private static final String TITLE = "PCSF00024", REV = "01.00";
    private static byte[] ascii(String text) { return text.getBytes(StandardCharsets.US_ASCII); }
    private static void check(boolean pass, String why) { if (!pass) throw new AssertionError(why); }
    interface Test { void run() throws IOException; }

    private static void rejects(Test t, String message) throws IOException {
        try { t.run(); throw new AssertionError("Expected failure: " + message); }
        catch (IOException error) { check(error.getMessage().contains(message), error.getMessage()); }
    }

    private static byte[] elf() {
        byte[] stock = new byte[160];
        byte[] ident = {0x7f, 'E', 'L', 'F', 1, 1, 1};
        System.arraycopy(ident, 0, stock, 0, ident.length);
        stock[18] = 40;
        return stock;
    }

    private static String envelope(String id, String title, String version, byte[] stock, int offset,
                                   int value, boolean wrongBefore, boolean wrongOutput) {
        byte[] output = stock.clone();
        output[offset] = (byte)value;
        String payload = "{\"format\":1,\"id\":\"" + id + "\",\"source_sha256\":\""
                + PatchPlans.digest(stock) + "\",\"output_sha256\":\""
                + PatchPlans.digest(wrongOutput ? stock : output) + "\",\"edits\":[[" + offset + ",\""
                + (wrongBefore ? "aa" : "00") + "\",\"" + PatchPlans.hex(new byte[]{(byte)value}) + "\"]]}";
        return "{\"bundle\":1,\"target\":{\"title_id\":\"" + title + "\",\"version\":\"" + version
                + "\",\"app_version\":\"01.00\",\"region\":\"Europe\"},\"payload_sha256\":\""
                + PatchPlans.digest(ascii(payload)) + "\",\"payload_base64\":\""
                + Base64.getEncoder().encodeToString(ascii(payload)) + "\"}";
    }

    private static String row(String name, String bundle) {
        return "{\"name\":\"" + name + "\",\"patch\":" + bundle + "}";
    }

    private static void add(PatchPlanStore store, String contents) throws IOException {
        store.add(new ByteArrayInputStream(ascii(contents)));
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 3) {
            var restarted = new PatchPlanStore(Path.of(args[0]), "default", TITLE);
            check(restarted.load().selected().equals(Set.of(args[1], args[2])), "persisted across JVM restart");
            return;
        }
        Path root = Files.createTempDirectory("vn-patch-plans-fixture-");
        var profile = new PatchPlanStore(root, "default", TITLE);
        var secondProfile = new PatchPlanStore(root, "second", TITLE);
        byte[] stock = elf();
        Path app = root.resolve("stock.elf");
        Files.write(app, stock);
        Path save = root.resolve("save-fixture.txt");
        Files.writeString(save, "unchanged");
        String a = envelope("a", TITLE, REV, stock, 60, 1, false, false);
        String b = envelope("b", TITLE, REV, stock, 61, 2, false, false);
        String c = envelope("c", TITLE, REV, stock, 62, 3, false, false);
        add(profile, "{\"pack\":1,\"name\":\"Two local entries\",\"entries\":["
                + row("First", a) + "," + row("Second", b) + "]}");
        add(profile, c);
        check(profile.load().packs().size() == 2, "two separate input files");
        check(profile.load().selected().isEmpty(), "imports default off");
        var choices = PatchPlans.choices(profile.load().packs());
        String ka = key(choices, "a"), kb = key(choices, "b"), kc = key(choices, "c");
        Set<String> active = Set.of(ka, kc);
        byte[] expected = stock.clone();
        expected[60] = 1;
        expected[62] = 3;
        var plan = profile.verifyAndSave(active, REV, REV, app);
        check(plan.output().equals(PatchPlans.digest(expected)), "combined virtual output checksum");
        check(plan.entries().size() == 2, "not all entries from a selected file");
        var restarted = new PatchPlanStore(root, "default", TITLE);
        check(restarted.load().selected().equals(active), "per-title persisted across object restart");
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        String java = Path.of(System.getProperty("java.home"), "bin", executable).toString();
        int exit = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                PatchPlansTest.class.getName(), root.toString(), ka, kc).inheritIO().start().waitFor();
        check(exit == 0, "independent JVM could not reload selections");
        check(secondProfile.load().selected().isEmpty() && secondProfile.load().packs().isEmpty(), "other profile unaffected");
        rejects(() -> add(profile, envelope("wrong-region", "PCSA00011", REV, stock, 66, 7, false, false)),
                "different title or region");
        add(profile, envelope("overlap", TITLE, REV, stock, 60, 4, false, false));
        String kd = key(PatchPlans.choices(profile.load().packs()), "overlap");
        rejects(() -> profile.verifyAndSave(Set.of(ka,kd), REV, REV, app), "overlap");
        add(profile, envelope("later", TITLE, "01.01", stock, 63, 5, false, false));
        String ke = key(PatchPlans.choices(profile.load().packs()), "later");
        rejects(() -> profile.verifyAndSave(Set.of(ke), REV, REV, app), "do not match");
        rejects(() -> profile.verifyAndSave(Set.of(ka,ke), REV, REV, app), "same title and exact executable");
        byte[] other = stock.clone();
        other[100] = 2;
        Path wrong = root.resolve("wrong.elf");
        Files.write(wrong, other);
        rejects(() -> profile.verifyAndSave(Set.of(kb), REV, REV, wrong), "executable checksum");
        add(profile, envelope("invalid-output", TITLE, REV, stock, 64, 6, false, true));
        String kf = key(PatchPlans.choices(profile.load().packs()), "invalid-output");
        rejects(() -> profile.verifyAndSave(Set.of(kf), REV, REV, app), "output checksum");
        add(profile, envelope("invalid-original-byte", TITLE, REV, stock, 65, 6, true, false));
        String kg = key(PatchPlans.choices(profile.load().packs()), "invalid-original-byte");
        rejects(() -> profile.verifyAndSave(Set.of(kg), REV, REV, app), "does not match the stock");
        rejects(() -> add(profile, a.replaceFirst("\\{", "{\"bundle\":1,")), "Invalid Vita Native patch JSON");
        rejects(() -> add(profile, a.substring(0, a.length() - 1) + ",\"script\":\"deny\"}"), "Unexpected fields");
        rejects(() -> profile.add(new ByteArrayInputStream(new byte[PatchPlans.MAX_PACK + 1])), "exceeds");
        check(restarted.load().selected().equals(active), "all rejected plans left old plan intact");
        check(Arrays.equals(Files.readAllBytes(app), stock) && Files.readString(save).equals("unchanged"), "original untouched");
        String secondFile = choices.stream().filter(choice -> choice.entry().id().equals("c")).findFirst().orElseThrow().pack().id();
        check(profile.remove(secondFile).selected().equals(Set.of(ka)), "removing a file removes only its selections");
        check(profile.verifyAndSave(Set.of(), "", "", null) == null && profile.load().selected().isEmpty(), "clear all");
        System.out.println("Android patch plan core passed: two independent files, restart, profile, exact input, conflicting edits, bounds, no original writes.");
    }

    private static String key(List<PatchPlans.Choice> choices, String id) {
        return choices.stream().filter(choice -> choice.entry().id().equals(id)).findFirst().orElseThrow().key();
    }
}
