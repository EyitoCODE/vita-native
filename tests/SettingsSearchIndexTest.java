package dev.vitanative.library;

import java.util.List;

/** Synthetic search fixture for the authorized final candidate. */
public final class SettingsSearchIndexTest {
    public static void main(String[] args) {
        var nested = SettingsSearchIndex.APPEARANCE.stream()
                .map(field -> new SettingsSearchIndex.Hit(field.entry("Fixture"), false))
                .collect(java.util.stream.Collectors.toList());
        require(nested.size() == 10 && nested.stream().map(h -> h.entry().tag()).distinct().count() == 10);
        for (var hit : nested) {
            var entry = hit.entry();
            require(entry.global() && !entry.game() && entry.page() == 1 && entry.section().equals("APP"));
            require(!entry.description().isBlank() && SettingsSearchIndex.search(nested, entry.aliases(), 1).contains(hit));
            require(SettingsSearchIndex.search(nested, entry.aliases(), 2).isEmpty());
        }
        var tags = new java.util.HashSet<>(LibraryAccessibility.keys());
        tags.addAll(LibraryControllerPrompts.keys());
        tags.addAll(LibraryAnimations.keys());
        tags.add(LibraryNavigation.SPEED);
        require(tags.size() == 18);
        for (String key : tags) {
            String tag = "accessibility." + key;
            boolean navigation = key.equals(LibraryNavigation.SPEED) || LibraryControllerPrompts.keys().contains(key);
            require(!SettingsSearchIndex.descriptionForTag(tag).isBlank());
            require(SettingsSearchIndex.manual().stream().filter(e -> e.tag().equals(tag)
                    && e.global() && !e.game() && e.section().equals(navigation ? "CONTROLS" : "APP")
                    && e.page() == (navigation ? 0 : 1)).count() == 1);
        }
        for (String driver : List.of("preference:exact_half", "gpu-driver-picker"))
            require(SettingsSearchIndex.manual().stream().anyMatch(e -> e.tag().equals(driver)
                    && e.section().equals("GRAPHICS") && e.page() == 2));
        for (String tag : List.of("library.theme", "library.scaling", "hud.metrics", "preference:fg_flow",
                "preference:zero_scale", "preference:fg_cuts", "preference:protect_text", "preference:fsr_input", "preference:fsr_sharp")) {
            var rows = SettingsSearchIndex.manual().stream().filter(e -> tag.equals(e.tag()))
                    .collect(java.util.stream.Collectors.toList());
            require(rows.size() == 1 && !rows.get(0).description().isBlank());
            require(rows.get(0).game() != tag.startsWith("library."));
            require(rows.get(0).global() != tag.startsWith("preference:fsr_"));
            require(rows.get(0).page() == (tag.startsWith("preference:fsr_") ? 0 : 1));
        }
        var entries = SettingsSearchIndex.manual().stream().filter(SettingsSearchIndex.Entry::global)
                .map(e -> new SettingsSearchIndex.Hit(e, false)).collect(java.util.stream.Collectors.toList());
        require(SettingsSearchIndex.search(entries, "amoled tint", 1).stream()
                .anyMatch(h -> h.entry().tag().equals("library.theme")));
        var entry = SettingsSearchIndex.runtime("GRAPHICS", 1, "present_mode", "Presentation mode", "Performance");
        var global = new SettingsSearchIndex.Hit(entry, false);
        var game = new SettingsSearchIndex.Hit(entry, true);
        var source = List.of(global, game);
        require(SettingsSearchIndex.search(source,"VSync",0).size()==2);
        require(SettingsSearchIndex.search(source,"vertical sync",1).equals(List.of(global)));
        require(SettingsSearchIndex.search(source,"presentation",2).equals(List.of(game)));
        require(SettingsSearchIndex.search(source,"qzx-no-match",0).isEmpty());
        require(entry.tag().equals("runtime.present_mode"));
        require(entry.description().contains("presented"));
        var library = SettingsSearchIndex.manual().stream().filter(e -> e.section().equals("LIBRARY"))
                .map(e -> new SettingsSearchIndex.Hit(e, false)).collect(java.util.stream.Collectors.toList());
        require(SettingsSearchIndex.search(library, "ongoing vibration", 1).stream()
                .anyMatch(h -> h.entry().tag().equals("library.setting.Progress sounds and vibration")));
        require(SettingsSearchIndex.search(library, "ongoing vibration", 2).isEmpty());

        require(SettingsSearchIndex.manual().stream().anyMatch(x->x.tag().equals("preference:frame_cap_fps") && !x.global() && x.game()));
    }
    private static void require(boolean good) { if (!good) throw new AssertionError("Settings search fixture"); }
}
