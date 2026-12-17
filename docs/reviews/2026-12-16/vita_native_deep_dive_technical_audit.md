# `vita-native` (`develop-v0.15.0`) — Deep-Dive Technical Audit & Engineering Blueprint

While the initial review covered macro-architecture and product features, this second audit drills down into the **low-level implementation details** across the four core subsystems: the ARMv7-to-C static recompiler, the JNI/SDL3 native C/C++ runtime layer, the Android storage & lifecycle plumbing, and the patch/testing infrastructure.

---

## 1. Static Recompiler & Codegen (`compile_guest.py`, `arm64_flow.py`, `arm64_vectors.py`)

### 1.1 Control-Flow Graph (CFG) & Indirect Branch Resolution
* **Current Behavior**: `compile_guest.py` (~33.8 KB) and `arm64_flow.py` lift ARMv7/Thumb-2 basic blocks into C functions and rely on dispatch tables/fallbacks when encountering computed jumps (`BX Rm`, `LDR PC, [Rn, Rm, LSL #2]`, or Thumb-2 `TBB`/`TBH` jump tables).
* **Optimizations & Improvements**:
  * **Jump-Table Bounds & Pattern Recovery**: Add dedicated backward-slicing in `arm64_flow.py` for `CMP Rn, #imm` + `ADDLS PC, PC, Rn, LSL #2` and `TBB`/`TBH` patterns so switch-case tables compile into native C `switch` statements rather than expensive runtime address lookups.
  * **Tail-Call & Leaf-Function Optimization**: Detect leaf functions that do not modify `LR` or spill registers to the emulated Vita stack, marking them `static inline __attribute__((always_inline))` or `__attribute__((musttail))` in Clang/Zig to eliminate simulated stack-frame overhead.
  * **Register Promotion to SSA Locals**: Keep hot ARM registers (`R0`–`R3`, `R12`) as local C variables within single-entry basic-block regions rather than reading/writing back to a global `CPUState` struct on every instruction, dramatically improving Zig/LLVM alias analysis and register allocation on ARM64.

### 1.2 NEON & VFP Vector Translation (`arm64_vectors.py`)
* **Current Behavior**: `arm64_vectors.py` (~8.5 KB) translates ARMv7 VFPv3 and Advanced SIMD (NEON) instructions into C equivalents.
* **Optimizations & Improvements**:
  * **Direct `<arm_neon.h>` Intrinsic Mapping**: Emit native ARM64 NEON intrinsics (`uint32x4_t`, `float32x4_t`, `vmlaq_f32`, `vtbl1_u8`) directly for 128-bit Q-register operations instead of scalar element-by-element C loops, yielding an immediate $2\times$–$4\times$ throughput gain in physics and skinning routines.
  * **Denormal / Flush-to-Zero (`FPSCR.FZ`) Alignment**: PS Vita games frequently run with VFP Flush-to-Zero enabled. Emit an explicit `msr fpcr` setup in `guest_loader.c` before entering guest code so ARM64 hardware matches Vita subnormal behavior without software branching per float operation.

### 1.3 Guest Memory & MMIO Access (`padded_view.h`, `guest_module.c`)
* **Current Behavior**: Guest memory accesses go through address translation helpers or padded views (`padded_view.h`).
* **Optimizations & Improvements**:
  * **4 GB Guard-Page Virtual Reservation**: Reserve a contiguous $4\text{ GiB}$ virtual address window via `mmap(..., PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE)` on 64-bit Android and map Vita RAM segments at their exact guest base offsets. This lets translated C code dereference `*(uint32_t*)(guest_base + addr)` with zero bounds checks, using a lightweight `SIGSEGV` handler only for unmapped/hardware-register traps.

---

## 2. Native C/C++ Runtime Bridges (`tools/android/*.h`, `*.hpp`, `*.c`)

### 2.1 Frame Pacing, Capture & LSFG Integration (`adaptive_frames.hpp`, `bounded_frame_capture.patch`, `NativeBridge.java`)
* **Current Behavior**: `adaptive_frames.hpp`, `frame_stats.h`, and `com.lsfg.android.session.NativeBridge` coordinate frame timing, bounded frame capture, and Lossless Scaling Frame Generation (LSFG).
* **Optimizations & Improvements**:
  * **Android `ASurfaceControl` / `Choreographer` Presentation Timestamps**: Integrate `ASurfaceTransaction_setDesiredPresentTime` (API 33+) inside `window_lifecycle.h` / `adaptive_frames.hpp` so generated frames from LSFG or 60 FPS patches are presented at exact hardware VSYNC intervals, eliminating micro-stutter on variable-refresh-rate (LTPO) displays.
  * **Zero-Copy `AHardwareBuffer` Frame Capture**: Ensure `GameCapture.java` and `bounded_frame_capture` read back screenshots and LSFG history buffers via `AHardwareBuffer` / Vulkan external memory rather than blocking `vkQueueWaitIdle` + host `vkMapMemory` stalls.

### 2.2 Shader & Texture Pipeline (`shader_archive.h`, `texture_decode.h`)
* **Current Behavior**: `shader_archive.h` (~9.2 KB) manages serialized shader caches and `texture_decode.h` (~5.4 KB) handles Vita GXT/PVRTC/ETC1/swizzled texture decoding on CPU.
* **Optimizations & Improvements**:
  * **NEON-Accelerated Morton (Z-Order) Unswizzling**: Vita textures use Morton-order twiddling. Vectorize the bit-interleaving unswizzle loops in `texture_decode.h` using ARM64 NEON `vzip1`/`vzip2` instructions and process large atlases across a persistent C++ worker pool instead of blocking the main render thread on texture upload.
  * **Memory-Mapped `shader_archive.h` Index**: Replace linear header scanning in `shader_archive.h` with an `mmap`-backed open-addressed hash table (keyed by 64-bit `xxhash` of the GXM shader bytecode, leveraging the already-licensed `xxhash` library) for $O(1)$ shader lookup at draw time.

### 2.3 Dynamic Symbol & ABI Hardening (`guest_loader.c`, `guest_module.map`)
* **Current Behavior**: `guest_loader.c` loads compiled guest shared libraries via `dlopen`.
* **Improvements**:
  * **ABI Version Handshake Symbol**: Export a `const uint32_t vitanative_guest_abi_version` symbol in `guest_module.h` and validate it immediately after `dlopen` in `guest_loader.c`. If a user updates the `vita-native` APK and launches an older cached `libguest.so` built against a prior runtime ABI, prompt an automatic incremental rebuild instead of crashing with a symbol mismatch.

---

## 3. Android Application & Storage Architecture (`dev.vitanative.library.*`)

### 3.1 Scoped Storage & SAF Bottlenecks (`VitaNativeStorage.java`, `LibraryFiles.java`)
* **Current Behavior**: `LibraryFiles.java` (~60 KB) and `VitaNativeStorage.java` (~18 KB) handle game discovery, Vita3K imports, VPK/ZIP inspection, and `param.sfo` parsing.
* **Optimizations & Improvements**:
  * **SQLite / Room Metadata Index**: Currently, scanning large game folders re-parses `param.sfo` and directory trees repeatedly. Persist a lightweight SQLite database (`library_index.db`) storing `title_id`, `app_ver`, `region`, `content_size`, `last_modified`, and cached `ICON0.PNG` thumbnails so cold-start library rendering drops under $50\text{ ms}$ even with 100+ titles.
  * **Batch `DocumentFile` Queries via `ContentResolver.query()`**: When scanning SAF trees (`content://`), replace `DocumentFile.listFiles()` (which triggers $N+1$ binder IPC calls per file for `getName()`, `isDirectory()`, `length()`) with a single cursor projection over `DocumentsContract.buildChildDocumentsUriUsingTree(...)`.

### 3.2 Build Pipeline Observability & Resilience (`AndroidBuildService.java`, `BuildAttemptStore.java`)
* **Current Behavior**: `AndroidBuildService` executes multi-stage Python + Zig builds in a foreground service and logs timings to `BuildTimings`.
* **Improvements**:
  * **Checkpointed Stage Resumption**: Persist atomic stage checkpoints (`EXTRACT_DONE`, `LIFT_C_DONE`, `COMPILE_OBJ_DONE`, `LINK_SO_DONE`, `SHADER_WARM_DONE`) in `BuildAttemptStore`. If Android kills the process due to low memory (`LMK`) during Zig compilation, tapping "Resume" restarts directly at `COMPILE_OBJ_DONE` rather than re-extracting and re-lifting the binary.
  * **Memory-Pressure Guard (`onTrimMemory`)**: Hook `ComponentCallbacks2.onTrimMemory` in `AndroidBuildService` to dynamically throttle Zig's parallel job count (`-j1`) when `TRIM_MEMORY_RUNNING_LOW` is signaled, preventing OOM kills on 6 GB–8 GB RAM devices during LTO/linking.

### 3.3 Input & Controller Experience (`DualSenseProbe.java`, `GameHud.java`, `HudSensors.java`)
* **Improvements**:
  * **DualSense Adaptive Triggers & Lightbar Feedback**: `DualSenseProbe.java` already inspects DualSense HID capabilities (`DualSenseSignals.java`). Extend it to set the controller lightbar color to match the Vita trophy tier (`AchievementChime`) on unlock and expose optional trigger resistance curves in `GamePreferences`.
  * **Real-Time Frame-Time Graph & Thermal Pill in `GameHud`**: Alongside FPS (`Gameplay-fps`), render a lightweight 60-sample ring-buffer frame-time sparkline and SoC thermal state indicator (`CpuTemperature` + `HudSensors`) so testers submitting `CompatibilityReport` entries can immediately distinguish CPU-bound bottlenecks from shader/thermal throttling.

---

## 4. Patch System, DevOps & Testing Ecosystem

### 4.1 Patch Engine Expressiveness (`PatchPlans.java`, `game_patch.py`, `schema/v1.json`)
* **Current Behavior**: `patches/schema/v1.json` and `PatchPlans.java` support address-based patches (such as Gravity Rush 60 FPS).
* **New Capabilities**:
  * **Byte-Pattern / AOB (Array of Bytes) Signature Matching**: Extend `v1.json` to support masked hex patterns (e.g., `"pattern": "2D E9 F0 41 ?? ?? 04 46"`) in addition to static virtual addresses. This allows a single patch variant to automatically target multiple regional editions (`RegionalEditions.java`) or game update versions (`1.00`, `1.01`, `1.03`) without manual re-offsetting.
  * **Conditional Patch Toggles & Live Memory Cheats**: Support sub-options inside a single `manifest.json` (e.g., `30 FPS`, `60 FPS`, `Unlocked`, `Disable Dynamic Resolution`) exposed directly as a radio selector in `LibraryActivity`'s game settings sheet.

### 4.2 CI/CD & Release Tooling (`tools/release_checks.py`, `tools/hosted_android.py`)
* **Improvements**:
  * **Deterministic Reproducible Build Verification**: Add a check in `tools/release_checks.py` that compiles the same guest binary twice with `compile_guest.py` and asserts byte-identical C output (`sha256`), guaranteeing that non-deterministic Python `set` iteration order never creeps into generated code or invalidates `GuestGenerationCache`.
  * **Automated Screenshot & UI Regression Harness**: Use `PatchPlayActivity` / `SetupGuide` instrumentation tests on an Android emulator in CI to automatically regenerate up-to-date `docs/screenshots/` (`library.png`, `game-settings.png`, `setup.png`) whenever UI layouts change.
