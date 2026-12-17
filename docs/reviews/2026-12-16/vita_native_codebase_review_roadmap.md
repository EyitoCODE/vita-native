# `vita-native` (`develop-v0.15.0`) — Comprehensive Codebase Review, Optimization & Feature Roadmap

## 1. Repository Overview & Architecture Analysis

`vita-native` (`develop-v0.15.0`) is an Android game library, runtime host, and on-device static recompilation orchestrator built around **Project Nativ** (`nativ-SP`). Rather than emulating the PS Vita's ARMv7 CPU dynamically, it extracts user-supplied decrypted game files and Sony 3.74 firmware modules, translates the ARMv7/Thumb-2/VFP/NEON code into C via an embedded CPython + Capstone pipeline (`compile_guest.py`), and compiles it directly on the Android device into a native ARM64 shared library (`libguest.so`) using an embedded Zig toolchain.

The repository spans four distinct architectural layers:

1. **Android UI & Orchestration (`app/src/main/java/dev/vitanative/library/`)**: A pure-Java, zero-heavy-framework Android frontend handling library management, SAF/All-Files storage (`VitaNativeStorage`, `LibraryFiles`), foreground build services (`AndroidBuildService`), firmware decryption/validation, save management, DualSense probing, and in-game overlays (`GameHud`).
2. **Native C/C++ Runtime Bridges (`tools/android/*.h`, `*.hpp`, `*.c`)**: Low-level JNI and SDL3 hooks (`zero_bridge.hpp`, `guest_loader.c`, `adaptive_frames.hpp`, `shader_archive.h`, `texture_decode.h`, `window_lifecycle.h`) that load compiled guest `.so` modules, manage Vulkan/Adreno driver swapping, pre-cache shaders, and bridge Android touch/controller inputs.
3. **On-Device & Host Build Tooling (`app/src/main/assets/build/`, `tools/*.py`)**: Python scripts handling guest translation (`compile_guest.py`), shader precompilation (`precompile_shaders.py`), runtime integration (`integrate_runtime.py`, `split_android_runtime.py`), and APK builder packaging (`package_android_builder.py`).
4. **Community Patch Ecosystem (`patches/`, `PatchPlans.java`, `patch_*.py`)**: A JSON-schema-validated (`v1.json`) binary/memory patching system with CLI wizards (`patch_wizard.py`), bundling tools, and Android-side plan verification (`PatchPlanStore`).

---

## 2. Architectural & Code Quality Findings (Critical Refactoring Targets)

### 2.1 Monolithic Activity & Service God-Classes
* **Observation**: `LibraryActivity.java` (~248 KB) and `AndroidBuildService.java` (~68 KB) carry an unsustainable concentration of UI rendering, file I/O, state machines, dialog construction, and lifecycle logic.
* **Recommendation**:
  * Decompose `LibraryActivity` into dedicated UI controllers/fragments or view-model delegates (**Library Grid**, **Game Settings Sheet**, **Setup Wizard**, **Trophy Viewer**, **Patch Manager**).
  * Extract `AndroidBuildService`'s pipeline stages (preflight, C translation, Zig compilation, shader pre-warm, artifact verification) into discrete, testable `BuildStage` workers.

### 2.2 Legacy `build.gradle` & Flat Package Structure
* **Observation**: The project relies on manual thread management and raw Java data structures across ~85 classes in a single flat package (`dev.vitanative.library`), while `app/build.gradle` is minimal (424 bytes).
* **Recommendation**:
  * Modularize the Java namespace into clean subpackages: `ui`, `build`, `storage`, `patch`, `runtime`, `trophy`, and `input`.
  * Adopt Kotlin or Java 17+ records/sealed interfaces for immutable state models (`BuildAttempt`, `PatchLaunchSpec`, `Game`).
  * Standardize background execution around bounded `ExecutorService` pools with explicit cancellation tokens rather than ad-hoc threads.

### 2.3 Unautomated Java Test Suite
* **Observation**: The `tests/` directory contains 24 Java test files (`PatchPlansTest.java`, `Vita3kTrophyImportTest.java`, `BuildArchiveTest.java`, etc.) alongside 9 Python `unittest`/`pytest` files, but lacks a standard CI runner for the Java suite.
* **Recommendation**:
  * Wire the Java tests into a proper Gradle `test` sourceSet (JUnit 5 + Robolectric for Android framework stubs).
  * Add a GitHub Actions CI workflow (`ci.yml`) that runs both `pytest` and `./gradlew test` on every pull request alongside `patch-catalog.yml`.

### 2.4 Brittle Line-Number Patches for Upstream Runtime
* **Observation**: `tools/android/android_frame_rates.patch` and `bounded_frame_capture.patch` modify upstream `nativ-SP` sources via raw unified diffs.
* **Recommendation**:
  * Replace brittle line-number `.patch` files with AST/marker-based injection in `integrate_runtime.py` or upstream runtime hooks so minor `nativ-SP` commits do not break builds.

---

## 3. Performance & On-Device Compilation Optimizations

### 3.1 Incremental & Parallel C-to-ARM64 Compilation (`compile_guest.py` & Zig)
* **Bottleneck**: Recompiling generated C files on mobile SoCs is thermally constrained (`CpuTemperature.java`) and CPU-bound.
* **Optimization**:
  * Split generated guest C output into deterministic translation units hashed by function block.
  * Cache compiled `.o` object files in `GuestGenerationCache` keyed by `(compiler_flags, zig_version, source_block_hash)` so rebuilds triggered by applying a `game-patch` or toggling a runtime option only recompile modified translation units and re-link `libguest.so` in seconds rather than minutes.

### 3.2 Thermal-Aware Throttling & Dynamic Core Scaling
* **Bottleneck**: Sustained multi-core Zig compilation triggers thermal throttling or OS kills on fanless phones and handhelds.
* **Optimization**:
  * Dynamically adjust Zig's `-j` worker thread count in real time based on `CpuTemperature` and Android's `PowerManager.getCurrentThermalStatus()`:
    * `THERMAL_STATUS_MODERATE` $\rightarrow$ drop to efficiency cores / half thread count.
    * `THERMAL_STATUS_SEVERE` $\rightarrow$ automatically pause compilation (`vn_build_pause`) until temperatures recover.

### 3.3 Zero-Copy Storage & Random-Access Archive Inspection
* **Bottleneck**: `StorageCopy.java` and `StreamReads.java` handle large game archives and firmware extractions sequentially.
* **Optimization**:
  * Enforce `FileChannel.transferTo` / `Os.sendfile` for internal file moves.
  * Use `ZipFile` random-access central directory reads instead of sequential `ZipInputStream` scans when verifying `eboot.bin` headers or extracting single `param.sfo` / `ICON0.PNG` metadata.
  * Pre-allocate disk space via `Os.posix_fallocate` during `BuildPreflight` to fail fast before long compilations begin.

### 3.4 Driver-Keyed SPIR-V & `VkPipelineCache` Warmup
* **Bottleneck**: First-run shader compilation stutter on Adreno/Turnip and Mali GPUs.
* **Optimization**:
  * Bundle device-driver-tagged SPIR-V / Vulkan pipeline caches (`VkPipelineCache`) alongside exported build ZIPs (`BuildArchiveIdentity`), keyed by `VkPhysicalDeviceProperties.pipelineCacheUUID` and Adreno Turnip driver version (`GpuDrivers.java`), eliminating shader compilation stutter when users share or restore builds on identical hardware.

---

## 4. High-Impact New Features

### 4.1 Unified Online Title-Profile & Patch Catalog Sync
* **Current State**: Title profiles (`title.json`, `launch.txt`, `data.txt`) and patches (`patches/catalog.json`) are split between build-time assets and manual JSON updates.
* **Proposal**: Add an in-app **Online Compatibility & Patch Catalog Sync** (mirroring `AppUpdates.java`) that fetches signed `catalog.json` updates, new title profiles, and community frame-rate/widescreen patches directly from GitHub without requiring a full APK update.

### 4.2 Automated `eboot.bin` FSELF/SELF Unpacking Fallback
* **Current State**: `BuildPreflight` currently rejects encrypted or FSELF-wrapped Vita executables (`eboot.bin`) dumped directly from a Vita without Vita3K decryption.
* **Proposal**: Integrate FSELF header stripping and leverage the already-included `monocypher` / firmware key infrastructure (`build_firmware_crypto.py`) to unpack standard NPDRM-free FSELF containers automatically during preflight.

### 4.3 Per-Game Virtual Controller & Back-Touch Mapper
* **Current State**: `touch_input.py` and `vitanative_touch_input.h` bridge touch inputs, and `DualSenseProbe` detects PlayStation controllers.
* **Proposal**: Add an in-game visual overlay editor in `GameHud` allowing users on touchscreen-only phones to map Vita rear-touchpad zones, L2/R2 triggers, and gyro-to-stick emulation, with exportable JSON controller profiles per `title_id`.

### 4.4 Rolling Delta Save Snapshots & Cloud/WebDAV Sync
* **Current State**: `HostedSaves.java` manages manual save backups and ZIP exports.
* **Proposal**: Implement rolling auto-save slots (rotating the last 5 timestamps before each game launch) and optional WebDAV / Syncthing-friendly folder mirroring so players can sync native Vita saves seamlessly between Android handhelds and desktop Project Nativ builds.

### 4.5 In-App Native Crash Symbolication & Diagnostic Bundle
* **Current State**: `BuildFeedback.java` and `DeviceReport.java` generate compatibility reports, but native runtime crashes lack guest-address mapping.
* **Proposal**: Catch native `SIGSEGV`/`SIGABRT` signals in `guest_loader.c` via `sigaction`, capture the faulting ARM64 PC offset relative to the `libguest.so` base address, map it back to the original Vita ARMv7 function address using `compile_guest.py`'s symbol map, and attach it automatically to `CompatibilityReport`.

---

## 5. Security, Reliability & Developer Experience

### 5.1 Archive Path-Traversal Sanitization & Build Trust Warnings
* **Risk**: `PatchPlans.java` parses JSON patch definitions and `HostedBuildArchive` imports external build ZIPs containing executable `.so` code.
* **Fix**:
  * Enforce strict canonical path validation (`!entryCanonicalPath.startsWith(destCanonicalPath)`) on every `ZipEntry` across `FirmwareArchive`, `HostedBuildArchive`, and `VitaAddons`.
  * Display an explicit security warning when importing pre-compiled `.so` build archives from unverified third-party sources.

### 5.2 Automated Localization Parity Checks
* **Risk**: The repository maintains English (`values/strings.xml`) and German (`values-de/strings.xml`), which can drift out of sync across releases.
* **Fix**: Extend `tools/check_release_metadata.py` to fail CI if any string key in `values/strings.xml` is missing or contains mismatched format specifiers (`%1$s`, `%2$d`) in `values-de/strings.xml`.

### 5.3 Headless CLI End-to-End Recompilation Smoke Test
* **Risk**: Regressions in ARMv7 instruction lifting (`arm64_flow.py`, `arm64_vectors.py`, `compile_guest.py`) can go undetected without running a full APK build.
* **Fix**: Add a synthetic minimal ARMv7 ELF fixture to `tests/` that runs end-to-end through `compile_guest.py` $\rightarrow$ C generation $\rightarrow$ Zig compilation in CI, verifying binary output and symbol exports on every commit.
