# `vita-native` (`develop-v0.15.0`) — Developer Tooling, Trophy Subsystem & UX Interaction Review

This eighth installment examines the remaining specialized subsystems in `vita-native`: **in-app debugging & reverse-engineering tools**, **the trophy & achievement engine (`TrophyCatalog`, `Vita3kTrophyImport`)**, **configuration schema & migration (`SettingsValues`, `transfer_runtime_settings.py`)**, and **next-generation UX flows**.

## 1. Developer Tooling & Reverse-Engineering Workbench (`PatchPlayActivity.java`, `tools/build_debug.py`)

### 1.1 Live HLE Syscall & NID Call Tracer (`guest_module.h`, `tools/build_debug.py`)

* **Current Behavior**: `tools/build_debug.py` (\~14.4 KB) assists with debug builds, and `PatchPlayActivity.java` (\~4.8 KB) launches patched game sessions. When a Vita game fails to boot or hangs mid-load, diagnosing *which* unimplemented or stubbed `sce*` HLE function caused the stall currently requires external logcat inspection.

* **New Feature**:

  * **Ring-Buffer HLE Syscall Flight Recorder**: Add a compile-time or runtime-togglable circular trace buffer (e.g., last 512 `sce*` NID invocations with timestamp, thread ID, arguments `r0`–`r3`, and return value) in `guest_module.h` / `zero_bridge.hpp`. When a crash (`SIGSEGV`) or user-triggered bug report (`BuildFeedback.java`) occurs, dump the last 64 HLE calls straight into `CompatibilityReport.java` so contributors immediately see the exact API sequence leading up to a hang or crash.

### 1.2 Interactive Function Hot-Patching & Live Disassembly Inspector (`PatchPlayActivity.java`, `arm64_flow.py`)

* **New Feature**:

  * **Guest-to-Host Symbol Map Browser**: Export a lightweight compressed symbol table (`symbols.idx`, mapping Vita ARMv7 virtual addresses $\leftrightarrow$ C function names $\leftrightarrow$ `libguest.so` offsets) during `compile_guest.py`. Surface a developer overlay in `PatchPlayActivity` showing the top 10 hottest guest functions by CPU time (sampled via lightweight entry counters or `perf_event_open`), helping patch authors quickly locate game-loop frame-limiter functions without external IDA/Ghidra sessions.

### 1.3 Automated Binary Diff-to-Patch Generator (`tools/patch_wizard.py`, `tools/patch_stack.py`)

* **Improvement**:

  * Extend `tools/patch_wizard.py` (\~13.7 KB) with a `--diff <original_eboot.bin> <modified_eboot.bin>` CLI mode. Many Vita 60 FPS and resolution patches already circulate in the Vita homebrew community as pre-patched `eboot.bin` binaries or VitaCheat `.psv` files. A built-in binary differ + `.psv` cheat parser can automatically extract changed virtual address ranges, populate `"original_bytes"` and `"patch_bytes"`, and emit a valid `patches/schema/v1.json` variant file in seconds.

## 2. Trophy & Achievement Subsystem (`TrophyCatalog.java`, `Vita3kTrophyMerge.java`, `trophy_notification.py`)

### 2.1 Native `TRP` Container Parsing & Offline Trophy Viewer (`TrophyCatalog.java`, `TrophyProgress.java`)

* **Current Behavior**: `TrophyCatalog.java` (\~15.4 KB), `TrophyProgress.java` (\~7.6 KB), `Vita3kTrophyImport.java` (\~6.9 KB), and `Vita3kTrophyMerge.java` (\~4.3 KB) manage trophy metadata, Vita3K imports, and setup-linked trophies (`SetupLinkedTrophyDefinitions.java`).

* **Optimizations & Improvements**:

  * **Direct `TROPHY.TRP` Extraction**: Vita games bundle `sce_sys/trophy/NPWRxxxxx_00/TROPHY.TRP` containing `TROP.SFM` (XML trophy titles/descriptions in all languages), `TROPCONF.SFM`, and `TROP000.PNG`–`TROPxxx.PNG` trophy icons. Parse the `TROPHY.TRP` archive directly inside `TrophyCatalog.java` during game scan so every installed game displays rich localized trophy lists, grade icons (Bronze/Silver/Gold/Platinum), and secret-trophy spoiler toggles natively—even if the user has never used Vita3K.

  * **RetroAchievements / Webhook & Local JSON Export**: Expose an optional local JSON/webhook event hook in `TrophyProgress.java` whenever a trophy unlocks (`AchievementChime`), enabling external frontend launchers (Daijisho, ES-DE, Beacon) to track `vita-native` trophy progress seamlessly.

### 2.2 Asynchronous Trophy Toast Overlay (`GameHud.java`, `tools/trophy_notification.py`)

* **Improvement**:

  * Ensure trophy unlock notifications rendered in `GameHud.java` animate on a dedicated hardware-accelerated `SurfaceView` / `ViewPropertyAnimator` layer decoupled from the guest game's frame rate, queuing rapid multi-trophy unlocks cleanly without blocking the `SceNpTrophy` HLE callback thread.

## 3. Settings Architecture, Migrations & Configuration Portability (`SettingsValues.java`, `RuntimeSettings.java`)

### 3.1 Strongly-Typed Schema & Versioned Settings Migrations (`SettingsValues.java`, `transfer_runtime_settings.py`)

* **Current Behavior**: `SettingsValues.java` (\~7.1 KB), `RuntimeSettings.java` (\~19.2 KB), `LibrarySettings.java` (\~46.8 KB), and `tools/transfer_runtime_settings.py` (\~9.3 KB) manage global and per-game configuration options backed by `runtime-options.json`.

* **Optimizations & Improvements**:

  * **Schema Version & Automated Preference Migration**: Add an explicit `"schema_version"` integer to `SettingsValues.java` and `GamePreferences.java` with sequential idempotent migrators (`migrateV1ToV2()`, etc.). When upgrading across versions (`develop-v0.14` $\rightarrow$ `v0.15` $\rightarrow$ `v0.16`), obsolete keys are cleanly renamed or migrated without resetting user per-game driver choices or frame-rate caps.

  * **Settings Diff & "Modified from Default" Badges**: Highlight non-default settings in `GameDetailSheet` / `RuntimeSettings` with a subtle accent dot (`BrandColors.java`) and a one-tap **"Reset to Recommended Profile"** button, making it effortless for users to revert experimental tweaks when troubleshooting.

### 3.2 Two-Way Settings Sync Between Desktop & Android (`transfer_runtime_settings.py`)

* **Improvement**:

  * Standardize the JSON serialization format between `tools/transfer_runtime_settings.py` and `RuntimeSettings.java` so developers testing a title profile on desktop Linux/Windows `nativ-SP` can drop the exported `runtime-options.json` directly into Android's `VitaNativeStorage` folder with zero manual key translation.

## 4. Next-Generation UX Flows & Lifecycle Polish (`LibraryActivity.java`, `BuildAttempt.java`)

### 4.1 Smart Build Queue & Background Batch Compilation (`AndroidBuildService.java`, `BuildAttemptStore.java`)

* **Current Behavior**: Users with multiple Vita dumps typically build titles one by one, monitoring progress in `AndroidBuildActivity.java` (\~52.7 KB).

* **New Feature**:

  * **"Build All Unbuilt Titles" Batch Queue**: Allow multi-selecting titles in `LibraryActivity` and enqueueing them into `AndroidBuildService` as a sequential FIFO queue (`BuildAttemptStore`). Combined with thermal throttling (`CpuTemperature.java`) and charging-only triggers, users can queue 5–10 games overnight and wake up to a fully compiled native library.

### 4.2 Interactive Onboarding & Zero-Friction Setup Validation (`SetupGuide.java`, `FirmwareLinks.java`)

* **Current Behavior**: `SetupGuide.java` (\~3.3 KB) and `FirmwareLinks.java` (\~1.4 KB) guide users through initial firmware and directory setup.

* **Improvements**:

  * **Step-by-Step Live Checklist with Auto-Detection**: Upgrade `SetupGuide` into a reactive 3-step checklist (*1. Grant Storage Access* $\rightarrow$ *2. Import PS Vita 3.74 Firmware (`PSVUPDAT.PUP`)* $\rightarrow$ *3. Point to Decrypted Games Folder*) that automatically listens for file drops and advances steps with visual green checkmarks and SHA-256 verification feedback.

  * **Actionable Preflight Remediation Cards (`BuildPreflight.java`)**: Instead of generic error strings when `BuildPreflight` fails (e.g., encrypted `eboot.bin`, missing `sce_sys/param.sfo`, low disk space in `BuildFolderSpace.java`), render structured remediation cards showing the exact missing file path, required free megabytes, and a direct button to open the relevant guide or storage cleanup tool.
