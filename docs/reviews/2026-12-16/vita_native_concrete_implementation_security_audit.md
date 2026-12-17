# `vita-native` (`develop-v0.15.0`) — File-by-File Implementation Blueprint, Security Audit & Next-Gen Features

This third audit transitions from architectural analysis to **concrete file-level execution plans**, covering security vulnerabilities, exact Java/Python/C++ refactoring blueprints, power/battery telemetry, and power-user features tailored to the existing modules in `vita-native`.

## 1. Security & Integrity Hardening Audit

### 1.1 Hosted Build Import Validation (`HostedBuildArchive.java`, `HostedBuildStorage.java`)

* **Defensive review**: Confirm imported builds are staged privately and validate filenames, file identity, and content before publication. This was an audit hypothesis, not a confirmed finding.

* **Concrete Remediation**:

  * In `HostedBuildArchive.java`, `FirmwareArchive.java`, and `VitaAddons.java`, enforce canonical path containment before opening any `OutputStream`:

    ```java
    File targetFile = new File(destDir, entry.getName());
    String canonicalDest = destDir.getCanonicalPath() + File.separator;
    String canonicalTarget = targetFile.getCanonicalPath();
    if (!canonicalTarget.startsWith(canonicalDest)) {
        throw new SecurityException("Blocked Zip-Slip entry: " + entry.getName());
    }
    ```

  * Compute a SHA-256 manifest (`build-manifest.sha256`) inside `BuildArchiveIdentity.java` during export and verify every extracted file's digest upon import in `HostedBuildArchive.java`.

### 1.2 JSON Patch Plan Injection & Bounds Validation (`PatchPlans.java`, `PatchPlanStore.java`, `game_patch.py`)

* **Defensive review**: Validate patch ranges and revision identity before any guest-binary modification. This was an audit hypothesis, not a confirmed finding.

* **Concrete Remediation**:

  * Validate every patch offset against the parsed ELF program headers (`PT_LOAD` executable/read-only segment bounds) inside both `tools/game_patch.py` and `PatchPlans.java` before writing bytes.

  * Add a `"max_patch_bytes"` guard in `patches/schema/v1.json` and require `"original_bytes"` verification (expect-before-write) for every patch entry so applying a patch to the wrong game revision fails cleanly instead of silently corrupting machine code.

### 1.3 Network Security & Update Verification (`AppUpdates.java`, `UpdateApkProvider.java`, `network_security.xml`)

* **Concrete Remediation**:

  * In `AppUpdates.java` and `UpdateRelease.java`, verify the SHA-256 checksum of downloaded APK releases against the GitHub Release asset digest (`digest` field in the GitHub Releases API response) before handing the `Uri` to `UpdateApkProvider` for installation.

## 2. File-by-File Refactoring & Code Optimization Specs

### 2.1 Breaking Up `LibraryActivity.java` (248 KB $\rightarrow$ Modular Architecture)

* **Target**: `app/src/main/java/dev/vitanative/library/LibraryActivity.java`

* **Concrete Split Plan**:

  1. `ui/LibraryGridController.java`: Owns `LibraryGrid`, `LibraryVisibility`, cover loading (`CustomCovers`), and `LibraryPlaytime` sorting/filtering.

  2. `ui/GameDetailSheet.java`: Owns per-game actions (`GamePreferences`, `GameFrameRates`, `GpuDrivers`, `PatchPlanStore` selector, `HostedSaves` export/import, and `VitaAddons` DLC manager).

  3. `ui/OnboardingSetupWizard.java`: Encapsulates `SetupGuide`, `FirmwareStore` validation, `Vita3kTrophyImport`, and `Vita3kSetupTrophies`.

  4. `ui/DiagnosticsDialog.java`: Encapsulates `DeviceReport`, `BuildFeedback`, `StorageUsage`, and `CompatibilityReport` export.

### 2.2 Optimizing `VitaDump.java`, `VitaExecutable.java` & `RegionalEditions.java`

* **Target**: `VitaDump.java` (\~6.0 KB) and `VitaExecutable.java` (\~2.3 KB)

* **Optimization**:

  * Parse `param.sfo` using a single `ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)` slice over the exact header size ($20\text{ bytes} + 16 \times \text{entry\_count}$) instead of reading the entire file into heap arrays.

  * Cache parsed `VitaDump` metadata in an in-memory `LruCache<String, VitaDump>` keyed by `(uri, lastModified, fileSize)` to eliminate redundant I/O when scrolling or refreshing the library.

### 2.3 Optimizing `AchievementChime.java` & `AchievementChimePcm.java`

* **Target**: `AchievementChime.java` (\~2.2 KB) and `AchievementChimePcm.java` (\~5.8 KB)

* **Optimization**:

  * Pre-decode/synthesize the PCM buffer once on a background thread and retain a reusable `AudioTrack` in `MODE_STATIC` rather than allocating a new `AudioTrack` and streaming PCM samples on every trophy unlock (`TrophyProgress.java`), reducing trophy pop latency to $< 5\text{ ms}$ with zero audio thread jitter.

### 2.4 Python Tooling Deduplication (`tools/*.py`)

* **Target**: `tools/patch_bundle.py`, `tools/patch_catalog.py`, `tools/patch_pack.py`, `tools/patch_picker.py`, `tools/patch_wizard.py`

* **Optimization**:

  * Extract shared `catalog.json` loading, schema validation (`patches/schema/v1.json`), and variant path resolution into a single `tools/patch_common.py` module, removing duplicated JSON traversal and error-handling boilerplate across the 5 patch CLI scripts.

  * Replace regex/string-slicing edits in `tools/integrate_runtime.py` (\~21.8 KB) and `tools/theme_runtime.py` (\~22.1 KB) with idempotent marker blocks (`// BEGIN VITANATIVE_HOOK:<name>` ... `// END VITANATIVE_HOOK:<name>`) so re-running integration scripts on an already-patched tree is $100\%$ idempotent.

## 3. Advanced Gameplay & Power-User Features

### 3.1 Per-Game Power, Thermal & Frame-Pacing Profiles (`PerformanceOptions.java`, `GraphicsPolicy.java`)

* **Feature**: Extend `GamePreferences.java` and `PerformanceOptions.java` with three one-tap hardware presets per game:

  * **Battery Saver**: Caps guest frame rate to $30\text{ FPS}$ (`GameFrameRates`), lowers internal resolution scale (`GraphicsImageOptions`) to $0.75\times$, and disables LSFG (`FrameGeneration`).

  * **Balanced**: Native $1\times$ Vita resolution ($960 \times 544$) with adaptive frame pacing (`adaptive_frames.hpp`).

  * **Handheld Max / Docked**: $2\times$ internal resolution ($1920 \times 1088$), $60\text{ FPS}$ patch enabled if present in `PatchPlanStore`, and optional LSFG $2\times$ frame interpolation for $120\text{ Hz}$ displays.

### 3.2 Live In-Game Texture Pack & Asset Override Loader (`texture_decode.h`, `VitaAddons.java`)

* **Feature**: Add a `textures/<TITLE_ID>/` override directory hook inside `texture_decode.h`. When a Vita game uploads a texture hashed via `xxhash64`, check if a matching `<hash>.ktx2` or `<hash>.png` exists in the override folder and upload the high-resolution replacement directly to Vulkan, enabling community HD texture packs without modifying game archives.

### 3.3 Native Save-State / Memory Snapshot Experimentation (`guest_module.h`, `zero_bridge.hpp`)

* **Feature**: Because the guest CPU state (`CPUState` registers) and guest RAM live in deterministic memory regions managed by `guest_module.c` and `padded_view.h`, expose an experimental `vitanative_dump_snapshot()` / `vitanative_restore_snapshot()` hook in `zero_bridge.hpp` for single-threaded or paused-frame states, enabling instant hot-reloading during patch development (`PatchPlayActivity.java`).

### 3.4 Automatic Controller Glyph Remapping (`kenney-prompts` + `DualSenseProbe.java`)

* **Feature**: `app/src/main/assets/licenses/components/kenney-prompts.txt` indicates Kenney button prompt assets are already bundled. Detect active controller type (`DualSense` / `DualShock` vs. `Xbox` / `Retroid` / `Odin` ABXY layout) in `DualSenseProbe.java` and dynamically swap on-screen overlay glyphs (`GameHud.java`) to match the user's physical controller buttons.

### 3.5 One-Click "Share Build Recipe" QR / Deep-Link (`BuildSourceInfo.java`, `OnlineLaunch.java`)

* **Feature**: Generate a compact JSON/Base64 "Build Recipe" containing `(title_id, region, app_ver, applied_patch_ids, runtime_options_hash, recommended_gpu_driver)` that users can copy or share on Discord/GitHub. Tapping a recipe link automatically configures `GamePreferences`, selects the matching `PatchPlans`, and prompts for the matching Turnip driver (`GpuDrivers.java`) before building.
