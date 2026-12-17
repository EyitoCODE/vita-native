# `vita-native` (`develop-v0.15.0`) — Localization, Visual Design System & Plugin Extensibility Review

This ninth installment explores the remaining cross-cutting concerns across `vita-native`: **internationalization & localization architecture (`values-de/strings.xml`, `locales.xml`)**, **UI theming & adaptive design (`BrandColors.java`, `styles.xml`)**, **fault-tolerant file & archive recovery (`GameUpdateRecoveryTest.java`)**, and **modular plugin/addon architecture (`VitaAddons.java`, `recompa.json`)**.

## 1. Internationalization, Localization & Typography (`values/strings.xml`, `values-de/strings.xml`, `locales.xml`)

### 1.1 Per-App Language Picker & Pluralization Rules (`res/xml/locales.xml`)

* **Current Behavior**: The repository supports English (`values/strings.xml`, \~16.5 KB) and German (`values-de/strings.xml`, \~17.8 KB) with `res/xml/locales.xml` (\~197 bytes) configured for Android 13+ per-app language preferences.

* **Improvements**:

  * **In-App Language Selector Fallback for Android 12 and Below**: Expose a language dropdown inside `LibrarySettings.java` backed by `AppCompatDelegate.setApplicationLocales(...)` so users on Android 10–12 handhelds (such as older Retroid or Odin devices) can switch between English, German, and future community translations without needing Android 13's system settings menu.

  * **Proper `<plurals>` Resources for Counts & Timings**: Replace manual string concatenation or singular/plural workarounds (e.g., `"1 trophy"` vs. `"5 trophies"`, `"1 patch"` vs. `"3 patches"`, `"1 minute remaining"`) with Android `<plurals>` blocks in `strings.xml` so languages with complex plural rules (Polish, Russian, Japanese, French) translate cleanly.

### 1.2 Weblate / Crowdin Community Translation Pipeline

* **Improvement**:

  * Add a `.weblate` or `crowdin.yml` configuration file at the repository root alongside a CI check in `tools/check_release_metadata.py` that validates XML escaping (`\'`, `\"`), positional format arguments (`%1$s`), and non-empty translations before merging community localization PRs.

## 2. Visual Design System, Theme Engine & Handheld Ergonomics (`BrandColors.java`, `styles.xml`, `docs/branding/`)

### 2.1 Unified Design Tokens & OLED Pure-Black Mode (`BrandColors.java`, `res/values/styles.xml`)

* **Current Behavior**: `BrandColors.java` (\~629 bytes), `res/values/styles.xml` (\~1.3 KB), `res/drawable/dialog_background.xml`, and `docs/branding/` (`logo.svg`, `banner.svg`) define the app's visual styling.

* **Optimizations & Improvements**:

  * **Semantic Theme Tokens & True OLED Dark Theme**: Consolidate hardcoded hex color values in `LibraryActivity.java`, `AndroidBuildActivity.java`, and `GameHud.java` into semantic theme attributes (`?attr/vnSurfaceCard`, `?attr/vnAccentPrimary`, `?attr/vnStatusSuccess`, `?attr/vnStatusWarning`) inside `styles.xml`, and offer a **"Pure Black (OLED)"** theme toggle that saves power on OLED Vita-successor handhelds (Odin 2 Portal, Retroid Pocket 5, AYANEO Pocket EVO).

  * **Dynamic Cover-Art Palette Extraction**: Extract dominant/vibrant accent colors from each game's `ICON0.PNG` or `PIC0.PNG` (using lightweight pixel quantization in `CustomCovers.java`) to tint the game's detail sheet header and build progress bar (`AndroidBuildActivity.java`), echoing the native PlayStation Vita LiveArea experience.

### 2.2 Handheld Screen Aspect Ratio & DPI Scaling Resilience (`LibraryGrid.java`)

* **Improvement**:

  * Android gaming handhelds span unusual resolutions and densities (e.g., $720\times 720$ $1:1$ square screens, $1280\times 720$ landscape, $1920\times 1080$, and $2560\times 1440$). Upgrade `LibraryGrid.java` (\~1.3 KB) to calculate column counts and card aspect ratios dynamically from `WindowMetrics` physical `dp` width and orientation rather than fixed column counts, preventing clipped cover art or cramped text on square/compact screens.

## 3. Data Integrity, Atomic Writes & Crash-Resilient Storage (`GameUpdate.java`, `StorageCopy.java`)

### 3.1 Atomic Write-and-Rename Transactions (`SettingsValues.java`, `BuildAttemptStore.java`, `TrophyProgress.java`)

* **Current Behavior**: `GameUpdateRecoveryTest.java` (\~4.9 KB) and `StorageCopyTest.java` (\~5.7 KB) test recovery and copy operations, while multiple stores persist JSON/properties state (`BuildAttemptStore`, `PatchPlanStore`, `TrophyImportStore`).

* **Optimizations & Improvements**:

  * **Unified `AtomicFileWriter` Utility**: Standardize all JSON, `.properties`, and save-metadata writes across `BuildAttemptStore`, `PatchPlanStore`, `TrophyProgress`, `GamePreferences`, and `UserProfiles` around a single `AtomicFileWriter` helper (`write to <file>.tmp` $\rightarrow$ `FileChannel.force(true)` `fsync` $\rightarrow$ `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`). This eliminates zero-byte or truncated JSON corruption if the device loses battery or crashes mid-write.

  * **Automatic Rollback Snapshot on Game Update (`GameUpdate.java`)**: Before `GameUpdate.java` (\~5.9 KB) applies a game update patch (`app_ver` upgrade) over an existing installation, snapshot the previous `eboot.bin` and `param.sfo` metadata so failed or incompatible updates can roll back cleanly in one tap without requiring the user to re-dump the base game.

## 4. Modular Plugin, Addon & Metadata Architecture (`VitaAddons.java`, `recompa.json`, `GameDataStorage.java`)

### 4.1 Standardized Title Metadata & Addon Manifest (`recompa.json`, `VitaAddons.java`, `GameDataStorage.java`)

* **Current Behavior**: `recompa.json` (\~638 bytes) defines recompilation project metadata at the repository root, while `VitaAddons.java` (\~10.2 KB) and `GameDataStorage.java` (\~10.8 KB) manage DLCs, updates, and game data directories.

* **New Features**:

  * **Per-Game `recompa.json` Override Manifest**: Allow advanced users and modders to place a `recompa.json` sidecar file inside any game's folder (`VitaNativeStorage`) to declare custom heap sizes, stack sizes, overridden HLE module bindings, or custom entry-point hooks (`guest_module.h`) without modifying global app assets.

  * **DLC & Update Conflict Visualizer (`VitaAddons.java`)**: In `GameDetailSheet`, display a structured tree of installed base game (`app/`), official patches (`patch/`), and DLC packages (`addcont/<CONTENT_ID>`) with version badges, disk sizes (`StorageUsage.java`), and individual enable/disable toggles—flagging region mismatches immediately (e.g., an EU DLC installed over a US `PCSE` base title via `RegionalEditions.java`).

### 4.2 Extensible Post-Build Hook Pipeline (`generate_guest.sh`, `tools/patch_stack.py`)

* **New Feature**:

  * Support an optional user `hooks/` directory in `AndroidBuildService` where custom C header snippets or linker scripts (`guest_module.map`) can be injected during the Zig compilation phase. This lets homebrew developers and modders write custom C hooks (e.g., widescreen FOV overrides, custom camera controls, or telemetry loggers) that compile directly into `libguest.so` alongside the statically recompiled Vita code.
