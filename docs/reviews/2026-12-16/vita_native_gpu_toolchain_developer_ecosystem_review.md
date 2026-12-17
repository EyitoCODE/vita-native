# `vita-native` (`develop-v0.15.0`) — GPU/Vulkan Pipeline, Zig Toolchain & Developer Ecosystem Review

This fourth installment examines the remaining critical layers of `vita-native`: **Vulkan/Adreno GPU driver orchestration**, **Zig & embedded CPython toolchain mechanics**, **Gradle & release packaging automation**, and **community contributor ergonomics**.

## 1. Vulkan, Adreno Turnip & Frame Generation Pipeline

### 1.1 Custom Adreno Driver Isolation & Capability Probing (`GpuDrivers.java`, `DriverFamilies.java`, `GraphicsPolicy.java`)

* **Current Behavior**: `GpuDrivers.java` (\~6.8 KB) and `DriverFamilies.java` (\~1.7 KB) manage custom Mesa Turnip / Qualcomm Vulkan drivers loaded at runtime, while `GraphicsPolicy.java` (\~3.3 KB) enforces rendering policies.

* **Optimizations & Improvements**:

  * **Pre-Launch Vulkan Extension & Feature Probe**: Before launching the heavy `nativ-SP` SDL3 process, run a lightweight native JNI probe (`vkCreateInstance` + `vkEnumeratePhysicalDevices`) against the selected custom `.so` driver to verify required extensions (`VK_KHR_dynamic_rendering`, `VK_EXT_custom_border_color`, `VK_EXT_vertex_input_dynamic_state`). If a user selects an incompatible Turnip driver for their Adreno generation (e.g., Adreno 6xx vs. 7xx), catch the failure gracefully in Java and fall back to the system Vulkan driver with an actionable toast instead of a native crash.

  * **Per-Driver Shader Cache Namespacing (`ShaderCache.java`)**: Ensure `ShaderCache.java` (\~8.8 KB) isolates shader cache directories by `(title_id, driver_sha256, vk_driver_version)`. Currently, switching Turnip drivers can cause stale driver-specific binary blobs to fail validation or trigger driver bugs.

### 1.2 Lossless Scaling Frame Generation (`FrameGeneration.java`, `lsfg_surface.py`, `NativeBridge.java`)

* **Current Behavior**: `FrameGeneration.java` (\~13.5 KB) and `com.lsfg.android.session.NativeBridge` manage optical-flow frame interpolation (`build_lsfg.sh`).

* **Optimizations & Improvements**:

  * **UI/HUD Exclusion Mask for LSFG**: Frame interpolation often introduces warping artifacts around static HUD elements (health bars, mini-maps, subtitles). Expose a per-game HUD crop/mask rect in `FrameGeneration.java` that passes static screen-edge margins to `NativeBridge` so optical-flow motion vectors ignore fixed overlays.

  * **Adaptive LSFG Bypass Under Native Frame-Rate Drops**: If the underlying guest game drops below $25\text{ FPS}$ (`frame_stats.h`), automatically suspend LSFG interpolation (`NativeBridge`) so GPU compute shaders don't starve the guest renderer of frame-time budget, resuming smoothly once guest FPS recovers.

### 1.3 Display Cutout, External Display & HDMI/DP-Alt Output (`zero_surface.py`, `window_lifecycle.h`)

* **Improvement**: Handhelds (Odin 2, Retroid Pocket, ROG Ally/phones over USB-C) frequently output to $1080\text{p}/4\text{K}$ external monitors. Hook `DisplayManager.DisplayListener` in `PatchPlayActivity.java` and `window_lifecycle.h` so connecting an external display automatically switches the `SurfaceView` aspect ratio to integer-scaled $16:9$ (`1920x1080`) and moves `GameHud` controls to the phone screen as a secondary virtual touchpad/controller.

## 2. Embedded Toolchain & Build Pipeline (`package_android_builder.py`, `generate_guest.sh`)

### 2.1 Slimming the Embedded Zig + CPython Payload (`package_android_builder.py`, `split_android_runtime.py`)

* **Current Behavior**: `package_android_builder.py` (\~24.0 KB) and `split_android_runtime.py` (\~16.3 KB) bundle an on-device CPython interpreter (`python_main.c`) and Zig compiler toolchain inside the APK/runtime assets.

* **Optimizations & Improvements**:

  * **Strip Unused Zig Target Backends & Stdlib Modules**: Ensure `package_android_builder.py` prunes non-`aarch64-linux-android` target headers, Windows/macOS libc stubs, and unused Zig stdlib packages (`std.crypto`, `std.http`, `std.net`) from the embedded Zig archive. This can shrink APK/builder storage footprint by $35\%–50\%$ and dramatically accelerate first-time extraction (`BuildFolderSpace.java`).

  * **Pre-Compiled C Runtime Header PCH (`guest_module.pch`)**: Generate a Clang/Zig precompiled header (`.pch`) for `guest_module.h`, `padded_view.h`, and `<arm_neon.h>` once during setup (`runtime_013.sh`), avoiding re-parsing tens of thousands of lines of system headers for every translated guest C unit.

### 2.2 Zig Compiler Flag Tuning for Mobile SoCs (`generate_guest.sh`, `compile_guest.py`)

* **Optimization**:

  * Detect the host Android device's exact ARMv8/ARMv9 microarchitecture via `/proc/cpuinfo` or `getauxval(AT_HWCAP)` (e.g., `dotprod`, `fp16`, `lse` atomics, `sve2`) and pass targeted `-mcpu` flags (e.g., `-mcpu=cortex_x4` or `-mcpu=generic+lse+dotprod+fp16`) to Zig instead of generic baseline `aarch64`, unlocking hardware LSE atomic instructions for Vita mutex/thread synchronization primitives.

  * Use `-O2` (or `-O3` only for hot inner loops identified via static call-graph depth in `compile_guest.py`) rather than blanket `-O3` across cold initialization functions, cutting on-device compilation time by $\sim 30\%$ with virtually identical runtime FPS.

## 3. Gradle, Manifest & Android Platform Modernization

### 3.1 `app/build.gradle` & `AndroidManifest.xml` Hardening

* **Current Behavior**: `app/build.gradle` is minimal (424 bytes) and `AndroidManifest.xml` (2,465 bytes) configures activities and permissions.

* **Concrete Improvements**:

  * **Baseline Profiles & R8 Full-Mode**: Add an Android Baseline Profile (`baseline-prof.txt`) covering cold launch into `LibraryActivity` and `PatchPlayActivity`, and enable R8 minification with explicit `-keep` rules for JNI entry points (`com.lsfg.android.session.NativeBridge`, `dev.vitanative.library.*`), speeding up Java startup and reducing DEX size.

  * **Predictive Back Gesture & Edge-to-Edge Compliance**: Implement `OnBackPressedCallback` across `LibraryActivity` and `PatchPlayActivity` (preventing accidental mid-game exits from swipe-back gestures by requiring a double-back toast confirmation) and enforce `WindowInsetsControllerCompat` immersive sticky mode during gameplay.

  * **WorkManager / Foreground Service Type Declaration**: Explicitly declare `android:foregroundServiceType="dataSync|specialUse"` on `AndroidBuildService` in `AndroidManifest.xml` so Android 14/15+ devices never throw `MissingForegroundServiceTypeException` when compiling games in the background.

## 4. Community & Contributor Ecosystem (`patches/`, `CONTRIBUTING.md`, `TODO.md`)

### 4.1 Interactive In-App Memory Scanner & Patch Authoring (`patch_wizard.py` $\rightarrow$ Android UI)

* **Current State**: Creating a 60 FPS or resolution patch currently requires running `tools/patch_wizard.py` on a desktop PC (`patches/README.md`).

* **New Feature**: Port a lightweight version of `patch_wizard.py` directly into `PatchPlayActivity` / `GameHud`: allow power users to search guest RAM for target integers/floats (e.g., `30`, `60`, `960`, `544`), test live memory pokes in real time, and export a schema-valid `patches/games/<slug>/<patch>/manifest.json` + variant JSON ready to submit as a GitHub Pull Request (`FEEDBACK-TEMPLATE.md`).

### 4.2 Automated Game Compatibility Matrix Generator (`patches/feedback.json`, `CommunityReports.java`)

* **Current State**: `CommunityReports.java` (\~8.7 KB) and `patches/feedback.json` track community feedback.

* **New Feature**: Add a GitHub Action workflow alongside `patch-catalog.yml` that aggregates validated `CompatibilityReport` submissions by `title_id` and `app_ver`, automatically generating a searchable `COMPATIBILITY.md` table (Playable / In-Game / Bootable / Needs Patch) with recommended runtime settings (`runtime-options.json`) and Turnip driver versions.

### 4.3 Vita3K Seamless Migration Assistant (`Vita3kTrophyImport.java`, `HostedSaves.java`, `VitaAddons.java`)

* **Enhancement**: Unify `Vita3kTrophyImport`, save import (`HostedSaves`), and DLC/update (`GameUpdate`, `VitaAddons`) detection into a single **"Import from Vita3K Folder"** one-click action. When pointed at an existing `ux0:` directory, it automatically imports the decrypted game, patches/updates, DLCs (`addcont`), existing save data, and trophy progress in one transaction.
