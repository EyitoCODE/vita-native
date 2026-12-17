# v0.15 contributor integration review

The source baseline is [`64de736`](https://github.com/EyitoCODE/vita-native/commit/64de736e082dc265707a5869eedc647d9d453bfc). All four open pull requests were reviewed. The tested staging commit [`36db4d2`](https://github.com/EyitoCODE/vita-native/commit/36db4d2a095a1f367df9785467a67157d77d0949) was promoted to the v0.15 development branch. The original PR histories and additional conflict-resolved toolbar work were then integrated into this test branch only. This does not publish an APK.

| Pull request | Staged here | Held back |
| --- | --- | --- |
| [#7: Launcher redesign](https://github.com/EyitoCODE/vita-native/pull/7), **stiben7** | Back, Library, Settings and Add/Build icon art; visible focus; a compact launcher menu with labeled Builds and Storage icons; clearer static build warnings and dialog outline. | The older full launcher replacement and the continuously animated backdrop. Keep the current v0.15 grid, D-pad routing, and selection logic. |
| [#8: Hide unavailable catalog titles](https://github.com/EyitoCODE/vita-native/pull/8), **stiben7** | Preserve the optional **My games only** view and add clearer recovery for queued ZIP-only builds, prepared titles and disconnected folders without losing discovery. | Removing titles from the shared catalog based on directory presence. This can hide titles before a first build or while storage is disconnected. |
| [#12: Analyzer bounds](https://github.com/EyitoCODE/vita-native/pull/12), **MrMemeKnight** | Adapt the file-backed module-table checks in the Android-packaged analyzer, preserving normal import and export record forms. | The unrelated cache-limit change and duplicate CI/debug APK workflows. |
| [#13: Library visibility checks](https://github.com/EyitoCODE/vita-native/pull/13), **MrMemeKnight** | Carry the visibility regression scenarios into the existing source suite and test prepared, standalone, pending and disconnected cases. | Global catalog removal and the duplicate visibility-only workflow. The stricter catalog deletion doesn't account for every queued, prepared, or disconnected state supported by v0.15. |

## Before promotion to the development branch

- On the isolated QA app, check the new toolbar in narrow portrait and handheld landscape. Verify navigation to Builds and Storage, larger text, D-pad from a partly filled final row to the game actions and back to the same tile, L1/R1, and Back from title settings.
- With disposable data, check a ZIP-only first build, an installed standalone title with no separate source folder, an empty title directory, and a disconnected/reconnected library folder. Changing the view must not remove titles from the full catalog or leave actions targeting a hidden selection.
- Exercise a regular supported input through the same pinned analyzer path used by Android. No production upgrade or device QA is implied by source CI or by building the isolated APK.
