# Vita Native

Vita Native is a planned Android library and local build workflow for supported PS Vita games. Muramasa Rebirth US (`PCSE00240`, version 1.00) is the first test title. Its private RP6 build has verified physical and touch controls, music, repeated save/load, and a 30 FPS gameplay baseline.

## First milestone

1. Use the existing Project Nativ PC-assisted ARM64 build. Give each library entry a title ID, build status, and installed target. Keep saves associated with the title.
2. After a successful install, offer **Pin Android shortcut**, **Export .psvita shortcut**, or both. Keep those actions available from the game's detail screen.
3. Test both shortcuts against the same installed native build on the RP6. Confirm that ES-DE groups the file under **PlayStation Vita** and uses the Vita Native launch command. If a build is missing, open its library entry with a clear install or rebuild action.
4. Add a second supported title before expanding to on-device builds.

## Shortcuts

- **Android** uses the launcher’s pinned shortcut API where supported. The shortcut passes a validated title ID to Vita Native, which resolves it against its installed library.
- **ES-DE** exports a plain UTF-8 text file named for the game, such as `Muramasa Rebirth.psvita`, containing `PCSE00240` on one line. The user selects the frontend's `ROMs/psvita` folder with Android's directory picker. ES-DE's default Vita command opens Vita3K. Vita Native needs its own alternate emulator entry to route the same title ID to the native build. Other frontends will be tested separately.

[Android pinned shortcuts](https://developer.android.com/reference/android/content/pm/ShortcutManager.html) · [ES-DE PlayStation Vita setup](https://docs.es-de.org/userguide/)

## Interface

Start with a controller-first, PS4-inspired horizontal library and a separate utility row for settings and storage. Use an original color palette, typography, icons, motion, and layout proportions. Each game tile opens a detail screen with Play, Build, and Shortcuts. The D-pad and touch must work through the same actions, with a visible focus indicator and Back returning to the previous game tile. Keep navigation independent of the theme so other console-inspired themes can be added later.

Peanuts Native's library on the RP6 informed the quick Continue entry and the grouping of Find, Sort, View, and Settings. Its frontend documentation is also a reference for using one launch entry point for both shortcuts.

## Credits

- [Project Nativ](https://github.com/TheLostPantheon/nativ) and [nativ-SP](https://github.com/Luufen/nativ-SP) provide the Vita recompilation and Android export foundation.
- [Peanuts Native](https://github.com/igawa6/peanuts-native) inspired the library, build workflow, and [shortcut design](https://github.com/igawa6/peanuts-native/blob/main/peanuts/docs/LAUNCHERS.md).
- [Vita3K](https://github.com/Vita3K/Vita3K) is the compatibility reference.

Document reused source and its applicable license and notices before incorporating it. User game files, firmware, keys, saves, and generated game builds stay local.
