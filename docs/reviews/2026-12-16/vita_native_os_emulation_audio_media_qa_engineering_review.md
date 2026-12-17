# `vita-native` (`develop-v0.15.0`) — PS Vita OS/HLE Fidelity, Audio/Video Pipelines & QA Engineering Review

This fifth installment targets the remaining pillars of the `vita-native` stack: **PlayStation Vita OS/kernel module HLE accuracy**, **ATRAC9/HEVAG audio & hardware video decoding**, **comprehensive unit/integration testing**, and **end-user UX/accessibility polish**.

## 1. PS Vita OS / Firmware HLE & Kernel Compatibility (`FirmwareStore.java`, `runtime-options.json`)

### 1.1 Firmware Module Dependency & NID Resolution Diagnostics (`FirmwareArchive.java`, `phase_one.py`)

* **Current Behavior**: `FirmwareStore.java` (\~10.3 KB) and `FirmwareArchive.java` (\~7.3 KB) extract Sony 3.74 PUP firmware modules, while `phase_one.py` (\~11.0 KB) and `compile_guest.py` resolve imported NIDs (Numeric IDs) against `nativ-SP` HLE libraries and `sceutils`.

* **Optimizations & Improvements**:

  * **Pre-Build Missing NID Audit Report**: During `phase_one.py` / `BuildPreflight`, cross-reference every imported NID in the game's `eboot.bin` and `sce_module/*.suprx` files against the exported symbol table of the target `nativ-SP` runtime (`guest_module.map`). If critical HLE functions (e.g., `SceNet`, `SceNpTrophy`, `SceCamera`, `SceLocation`) are stubbed or missing, surface a clear pre-build compatibility warning in `BuildPreflight.java` instead of failing at runtime.

  * **Selective `.suprx` Firmware Module Loading**: Many Vita games bundle game-specific `.suprx` plugins (e.g., `libfios2.suprx`, `libult.suprx`, `razor_hud.suprx`). Add automated `.suprx` dependency discovery in `prepare_game.py` (\~10.5 KB) so bundled game PRX modules are lifted alongside `eboot.bin` into a unified `libguest.so` or loaded via `guest_loader.c` with proper cross-module relocation.

### 1.2 Threading, Futex & Kernel Synchronization (`zero_bridge.hpp`, `runtime-options.json`)

* **Current Behavior**: `runtime-options.json` (\~25.3 KB) exposes extensive runtime configuration flags for `nativ-SP`.

* **Optimizations & Improvements**:

  * **Linux `futex` / `eventfd` Backing for Vita Kernel Primitives**: Ensure `SceKernelThreadMgr` semaphores, event flags (`SceKernelEventFlag`), and lightweight mutexes (`sceKernelLockLwMutex`) map directly to Linux `FUTEX_WAIT_PRIVATE` / `FUTEX_WAKE_PRIVATE` in `zero_bridge.hpp` rather than coarse `pthread_mutex_t` + condition variable broadcasts, eliminating lock contention in multi-threaded engines (PhyreEngine, Unity Vita, MT Framework).

  * **Configurable Main-Thread Core Pinning (`sched_setaffinity`)**: On big.LITTLE / tri-cluster Android SoCs (e.g., Snapdragon 8 Gen 2/3/Elite with $1\times \text{Prime} + 4\times \text{Performance} + 3\times \text{Efficiency}$ cores), pin the primary Vita render/main thread to a Prime/Performance core (`CPU_SET`) via `zero_bridge.hpp` while keeping background audio/IO threads off the Prime core.

## 2. Audio & Multimedia Decoding Pipelines (`libatrac9`, `hevag`, `AchievementSoundSettings.java`)

### 2.1 Zero-Latency Audio Output (`AAudio` / `Oboe` Integration)

* **Current Behavior**: Audio decoding relies on `libatrac9` and `hevag` (licensed in `assets/licenses/components/`), bridged through SDL3 audio on Android.

* **Optimizations & Improvements**:

  * **Exclusive Low-Latency `AAudio` Stream (`AAUDIO_PERFORMANCE_MODE_LOW_LATENCY`)**: Configure the Android audio backend in `integrate_runtime.py` / `zero_bridge.hpp` to request `AAudio` low-latency mode with burst-size buffer alignment (`AAudioStream_getFramesPerBurst`), cutting Vita BGM/SFX latency from $\sim 80\text{ ms}$ down to $< 15\text{ ms}$.

  * **Background Audio Focus & Bluetooth Headset Routing**: Register an `AudioManager.OnAudioFocusChangeListener` and `AudioDeviceCallback` in `PatchPlayActivity.java` so incoming phone calls pause the Vita session cleanly (`docs/game-session-pause.md`) and connecting/disconnecting Bluetooth earbuds seamlessly re-initializes the audio stream without hanging `sceAudioOutOutput`.

### 2.2 Hardware-Accelerated `SceAvPlayer` / H.264 Cutscene Decoding (`MediaCodec`)

* **Current Behavior**: Vita games use `SceAvPlayer` / `SceVideodec` for `.mp4` / `.usm` intro cinematics and cutscenes.

* **Improvement**:

  * Bridge `SceVideodec` H.264 bitstream buffers directly to Android's native NDK `AMediaCodec` (`video/avc`) outputting onto a Vulkan-importable `AHardwareBuffer` (`VK_ANDROID_external_memory_android_hardware_buffer`), enabling smooth $1080\text{p}$ hardware video playback with near-zero CPU usage and eliminating black-screen hangs on FMV-heavy JRPGs and visual novels.

## 3. Testing, Quality Assurance & Observability (`tests/`, `TESTING.md`, `tools/build_debug.py`)

### 3.1 Expanding Test Coverage Across Untested Core Modules

* **Current Observation**: While `tests/` includes 24 Java tests and 9 Python tests, critical high-complexity classes lack dedicated unit tests:

  * `LibraryFiles.java` (60.1 KB) — VPK/ZIP/folder scanning and `param.sfo` edge cases.

  * `LibrarySettings.java` (46.8 KB) & `RuntimeSettings.java` (19.3 KB) — `runtime-options.json` serialization and migration.

  * `AndroidBuildService.java` (68.8 KB) — state transitions, pause/resume (`vn_build_pause`/`vn_build_resume`), and error recovery.

  * `TrophyProgress.java` (7.6 KB) & `SetupLinkedTrophyDefinitions.java` (5.7 KB) — trophy unlock state machines.

* **Concrete Recommendations**:

  * Add property-based / fuzz tests in `tests/test_compile_guest.py` feeding random valid ARMv7 and Thumb-2 encodings (generated via Capstone/Keystone) through `compile_guest.py` to verify that C syntax generation never emits uncompilable expressions or undefined shift widths (`<< 32`).

  * Add golden-file regression tests for `runtime-options.json` (`app/src/main/assets/runtime-options.json`, 25.3 KB) to ensure every option key documented in `runtime-options.json` has valid UI bindings in `RuntimeSettings.java` and localized strings in `values/strings.xml`.

### 3.2 Structured Telemetry & Build Profiling (`BuildTimings.java`, `docs/build-performance-baseline.md`)

* **Improvement**:

  * Export machine-readable Chrome Tracing (`trace_event.json`) timelines from `BuildTimings.java` (covering extraction, Capstone disassembly, C emission, Zig compilation per translation unit, and linking). Developers can drop the trace directly into `ui.perfetto.dev` to pinpoint exact bottlenecks on different Android devices.

## 4. User Experience, Accessibility & Front-End Polish (`LibraryActivity.java`, `values/strings.xml`)

### 4.1 Library Organization, Collections & Metadata Enrichment

* **New Features**:

  * **Custom Collections & Smart Filters**: Allow users to filter `LibraryGrid.java` by *Ready to Play (Built)*, *Needs Build*, *60 FPS Patch Available*, *Playtime*, or custom user tags (e.g., *Favorites*, *JRPGs*, *Completed*).

  * **Dynamic LiveArea Background & Sound Preview**: Vita games ship `PIC0.PNG` (background art), `ICON0.PNG` (bubble icon), and occasionally `SND0.AT9` (LiveArea theme music) inside `sce_sys/`. Render `PIC0.PNG` as a blurred ambient backdrop inside `GameDetailSheet` and optionally play `SND0.AT9` via `libatrac9` when inspecting a title.

### 4.2 Accessibility, TV / Launcher Mode & Gamepad Navigation (`library-controls.md`)

* **Improvements**:

  * **Full D-Pad / Controller Navigation & Leanback Support**: Ensure every dialog, setup step (`SetupGuide.java`), and settings toggle in `LibraryActivity` has explicit `nextFocusUp/Down/Left/Right` and clear focus-ring drawables so Android handhelds (Odin, Retroid, Razer Edge) and Android TV devices never require touching the screen to navigate menus.

  * **Storage Cleanup & Orphaned Artifact Sweeper (`StorageUsage.java`)**: Add a one-tap **"Reclaim Space"** utility in `StorageUsage.java` that identifies and safely deletes intermediate build directories (`*.c`, `*.o` workdirs after `libguest.so` is packaged), orphaned shader caches for uninstalled titles, and superseded firmware archives while preserving saves and trophies.
