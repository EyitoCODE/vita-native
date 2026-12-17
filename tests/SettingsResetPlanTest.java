package dev.vitanative.library;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SettingsResetPlanTest {
    private static final String FIRST = "PCSE00240";
    private static final String SECOND = "PCSF00016";

    public static void main(String[] args) {
        String a = "game." + FIRST + ".", b = "game." + SECOND + ".";
        var store = new HashMap<String, Object>(Map.of(
                "render_scale", 2, "runtime.volume", "0.7", "last_tab", 1,
                a + "render_scale", 2, a + "runtime.volume", "0.4", a + "output_w", 1920,
                b + "render_scale", 3, b + "runtime.volume", "0.5", "game.unrecognized", true));
        var section = List.of("render_scale", "output_w");
        var profile = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false, section);
        check(profile.values().equals(Map.of("render_scale", 2)), "section reset excludes all game settings");
        var completeProfile = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, section);
        check(completeProfile.values().keySet().equals(Set.of("render_scale", "runtime.volume", "last_tab")),
                "all profile defaults exclude even malformed game keys");
        var one = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.GAME, FIRST, false, section);
        check(one.values().keySet().equals(Set.of(a + "render_scale", a + "output_w")),
                "selected game and section only");
        check(one.labels().contains("Output resolution"), "shows friendly dimension name");
        var all = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.ALL_GAMES, null, true, section);
        check(all.values().keySet().equals(Set.of(a + "render_scale", a + "runtime.volume", a + "output_w",
                b + "render_scale", b + "runtime.volume")), "explicit all-games never resets profile defaults");

        store.put(a + "render_scale", 4);
        check(profile.equals(SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false, section)),
                "unrelated changes do not invalidate the preview");
        check(!one.equals(SettingsResetPlan.capture(store, SettingsResetPlan.Scope.GAME, FIRST, false, section)),
                "changed selected value invalidates preview");
        store.put("output_w", 1280);
        check(!profile.equals(SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false, section)),
                "newly saved value in scope invalidates preview");
        check(!profile.canUndo(store), "undo must not overwrite current values");
        store.remove("render_scale");
        check(profile.canUndo(store), "unrelated settings do not block undo");
        store.putAll(profile.values());
        check(store.get(a + "render_scale").equals(4) && store.get("output_w").equals(1280),
                "undo restores only deleted values");
        var tags = new HashSet<>(Set.of("original"));
        store.put("tags", tags);
        var copy = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, section);
        tags.add("new");
        check(copy.values().get("tags").equals(Set.of("original")), "UI undo snapshot cannot alias a mutable set");
        System.out.println("Settings reset scope, preview drift, and undo checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
