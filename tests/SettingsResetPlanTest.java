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
        var fullKeys = List.of("render_scale", "runtime.volume", "last_tab", "output_w");
        store.put("unknown_user_data", "keep");
        store.put("game." + FIRST + ".unknown_save_marker", "keep");
        var completeProfile = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, fullKeys);
        check(completeProfile.values().keySet().equals(Set.of("render_scale", "runtime.volume", "last_tab")),
                "all profile defaults exclude even malformed game keys");
        var one = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.GAME, FIRST, false, section);
        check(one.values().keySet().equals(Set.of(a + "render_scale", a + "output_w")),
                "selected game and section only");
        check(one.labels().contains("Output resolution"), "shows friendly dimension name");
        var all = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.ALL_GAMES, null, true, fullKeys);
        check(all.values().keySet().equals(Set.of(a + "render_scale", a + "runtime.volume", a + "output_w",
                b + "render_scale", b + "runtime.volume")), "explicit all-games never resets profile defaults");

        var combined = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE_AND_GAMES, null, true, fullKeys);
        var unionKeys = new HashSet<>(completeProfile.values().keySet()); unionKeys.addAll(all.values().keySet());
        check(combined.values().keySet().equals(unionKeys), "combined scope includes only recognized profile and game preferences");
        check(!combined.values().containsKey("unknown_user_data") && !combined.values().containsKey(a+"unknown_save_marker"),
                "full reset never implicitly erases unrelated data");
        check(SettingsResetPlan.related("ratio_w").equals(List.of("ratio_w","ratio_h")), "one conceptual ratio resets both dimensions");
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
        var copy = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, List.of("tags"));
        tags.add("new");
        check(copy.values().get("tags").equals(Set.of("original")), "UI undo snapshot cannot alias a mutable set");
        store.put("graphics_preset_v1.fixture", "{\"schema\":1}");
        check(!SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, section)
                .values().containsKey("graphics_preset_v1.fixture"), "profile reset retains custom graphics presets");
        store.put(LibraryFavourites.IDS, Set.of(FIRST, SECOND));
        store.put(LibraryManualOrder.KEY, SECOND + "," + FIRST);
        store.put("library_sort", "MANUAL");
        store.put(LibraryQuickActions.KEY, "VERIFY,INFO");
        store.put(LibraryToolbarOptions.ORDER, "ADD,SEARCH");
        store.put(LibraryToolbarOptions.HIDDEN, "SETTINGS");
        store.put(LibraryTileSelection.KEY, "DETAILS");
        store.put(LibraryDetailsOptions.KEY, "TROPHIES,STORAGE");
        store.put(LibraryNavigation.KEY, LibraryNavigation.defaults().encoded());
        store.put(LibraryNavigation.SPEED, 2);
        store.put(LibraryControllerPrompts.MODE, 1);
        store.put(LibraryControllerPrompts.OPACITY, 60);
        store.put(LibraryCoverShape.KEY, "BUBBLE");
        store.put(LibraryScaling.INTERFACE, 115);
        store.put(LibraryScaling.COLUMNS, 4);
        store.put(LibraryAccessibility.TEXT_SIZE, 115);
        store.put(OrientationPolicy.LIBRARY, "PORTRAIT");
        store.put(OrientationPolicy.GAMEPLAY, "REVERSE_LANDSCAPE");
        store.put(a + OrientationPolicy.GAMEPLAY, "AUTOMATIC");
        store.put(LibraryAnimations.MASTER, false);
        store.put(LibraryAnimations.SPEED, 2);
        store.put(LibraryBackground.MODE, "WALLPAPER");
        store.put(LibraryBackground.WALLPAPER, "content://local/wallpaper");
        String screenshot = LibraryDetailsOptions.screenshotKey(FIRST);
        store.put(screenshot, Set.of("content://local/image"));
        store.put(LibraryFavourites.ONLY, true);
        store.put(LibraryFavourites.STAR, true);
        var displayAllowlist = new java.util.ArrayList<>(LibraryResetPolicy.keys(LibraryResetPolicy.Scope.ALL));
        displayAllowlist.addAll(List.of(OrientationPolicy.GAMEPLAY, LibraryFavourites.STAR));
        var displayReset = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, true, displayAllowlist);
        check(!displayReset.values().containsKey(LibraryFavourites.IDS)
                && !displayReset.values().containsKey(LibraryManualOrder.KEY)
                && displayReset.values().containsKey("library_sort")
                && displayReset.values().containsKey(LibraryQuickActions.KEY)
                && displayReset.values().containsKey(LibraryToolbarOptions.ORDER)
                && displayReset.values().containsKey(LibraryToolbarOptions.HIDDEN)
                && displayReset.values().containsKey(LibraryTileSelection.KEY)
                && displayReset.values().containsKey(LibraryDetailsOptions.KEY)
                && displayReset.values().containsKey(LibraryNavigation.KEY)
                && displayReset.values().containsKey(LibraryNavigation.SPEED)
                && displayReset.values().containsKey(LibraryControllerPrompts.MODE)
                && displayReset.values().containsKey(LibraryControllerPrompts.OPACITY)
                && displayReset.values().containsKey(LibraryCoverShape.KEY)
                && displayReset.values().containsKey(LibraryScaling.INTERFACE)
                && displayReset.values().containsKey(LibraryScaling.COLUMNS)
                && displayReset.values().containsKey(LibraryAccessibility.TEXT_SIZE)
                && displayReset.values().containsKey(OrientationPolicy.LIBRARY)
                && displayReset.values().containsKey(OrientationPolicy.GAMEPLAY)
                && !displayReset.values().containsKey(a + OrientationPolicy.GAMEPLAY)
                && displayReset.values().containsKey(LibraryAnimations.MASTER)
                && displayReset.values().containsKey(LibraryAnimations.SPEED)
                && displayReset.values().containsKey(LibraryBackground.MODE)
                && displayReset.values().containsKey(LibraryBackground.WALLPAPER)
                && !displayReset.values().containsKey(screenshot)
                && displayReset.values().containsKey(LibraryFavourites.ONLY)
                && displayReset.values().containsKey(LibraryFavourites.STAR),
                "profile display reset keeps the user's collection but resets view options");
        var animations = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false,
                LibraryAnimations.keys());
        check(animations.values().keySet().equals(Set.of(LibraryAnimations.MASTER, LibraryAnimations.SPEED)),
                "animation section reset captures only saved motion preferences");
        var prompts = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false,
                LibraryControllerPrompts.keys());
        check(prompts.values().keySet().equals(Set.of(LibraryControllerPrompts.MODE, LibraryControllerPrompts.OPACITY)),
                "controller prompts reset captures only saved prompt preferences");
        var navigation = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false,
                LibraryNavigation.keys());
        check(navigation.values().keySet().equals(Set.of(LibraryNavigation.KEY, LibraryNavigation.SPEED)),
                "controller navigation reset captures saved shortcut and repeat speed");
        var screen = java.util.List.of(OrientationPolicy.LIBRARY, OrientationPolicy.GAMEPLAY);
        var profileScreen = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false, screen);
        var gameScreen = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.GAME, FIRST, false, screen);
        check(profileScreen.values().keySet().equals(Set.of(OrientationPolicy.LIBRARY, OrientationPolicy.GAMEPLAY)),
                "screen profile reset leaves game override intact");
        check(gameScreen.values().keySet().equals(Set.of(a + OrientationPolicy.GAMEPLAY)),
                "game screen reset leaves library and gameplay profile defaults intact");
        var coverShape = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false,
                java.util.List.of(LibraryCoverShape.KEY));
        check(coverShape.values().equals(java.util.Map.of(LibraryCoverShape.KEY, "BUBBLE")),
                "cover shape reset contains only the display preference");
        var scalingKeys = new java.util.ArrayList<>(LibraryScaling.keys());
        scalingKeys.add(LibraryAccessibility.TEXT_SIZE);
        var scaling = SettingsResetPlan.capture(store, SettingsResetPlan.Scope.PROFILE, null, false, scalingKeys);
        check(scaling.values().keySet().equals(Set.of(LibraryScaling.INTERFACE, LibraryScaling.COLUMNS,
                LibraryAccessibility.TEXT_SIZE)), "interface reset captures sizing choices without orientation or gameplay");
        libraryResetPolicy();
        System.out.println("Settings reset scope, preview drift, and undo checks passed");
    }

    private static void libraryResetPolicy() {
        var full = LibraryResetPolicy.keys(LibraryResetPolicy.Scope.ALL);
        var union = new HashSet<String>();
        for (var scope : List.of(LibraryResetPolicy.Scope.LAYOUT, LibraryResetPolicy.Scope.THEMES,
                LibraryResetPolicy.Scope.PREFERENCES)) {
            for (String key : LibraryResetPolicy.keys(scope)) check(union.add(key), "reset categories do not overlap");
        }
        check(new HashSet<>(full).equals(union), "full reset is union of explicit interface categories");
        check(LibraryResetPolicy.keys(LibraryResetPolicy.Scope.ARTWORK).isEmpty(), "artwork is not a preference wipe");
        check(LibraryResetPolicy.includesArtwork(LibraryResetPolicy.Scope.ALL)
                && LibraryResetPolicy.includesArtwork(LibraryResetPolicy.Scope.ARTWORK)
                && !LibraryResetPolicy.includesArtwork(LibraryResetPolicy.Scope.THEMES), "explicit artwork scope");
        check(LibraryResetPolicy.includesFilters(LibraryResetPolicy.Scope.ALL)
                && LibraryResetPolicy.includesFilters(LibraryResetPolicy.Scope.PREFERENCES)
                && !LibraryResetPolicy.includesFilters(LibraryResetPolicy.Scope.LAYOUT), "only preferences reset filters");
        var values = new HashMap<String,Object>();
        for (String key : full) values.put(key, "fixture");
        var protectedKeys = Set.of(LibraryFavourites.IDS, LibraryManualOrder.KEY,
                LibraryDetailsOptions.screenshotKey(FIRST), "library_played."+FIRST, "library_added."+FIRST,
                "render_scale", "driver_uri", "game."+FIRST+".render_scale",
                OrientationPolicy.GAMEPLAY, "game_storage", "profile_data", "save_backup");
        for (String key : protectedKeys) values.put(key, "protected");
        var plan = SettingsResetPlan.capture(values, SettingsResetPlan.Scope.PROFILE, null, false, full);
        check(plan.values().keySet().equals(union), "reset captures only allowlisted launcher choices");
        for (String key : protectedKeys) check(!plan.values().containsKey(key), "protected setting: "+key);
        check(LibraryResetPolicy.keys(LibraryResetPolicy.Scope.LAYOUT).contains(LibraryCoverShape.KEY)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.THEMES).contains(LibraryBackground.WALLPAPER)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).contains(OrientationPolicy.LIBRARY)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).contains(LibraryAccessibility.COLOURBLIND)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).contains(LibraryAccessibility.TRANSPARENCY)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).contains(LibraryOneHanded.KEY)
                && LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).contains(LibraryNoticeDuration.KEY),
                "separate category membership");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
