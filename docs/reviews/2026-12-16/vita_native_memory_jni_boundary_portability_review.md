# `vita-native` (`develop-v0.15.0`) — Memory Footprint, JNI Boundary Overhead, Hybrid Caching & Portability Review

This sixth installment dives into **runtime RAM & address-space efficiency**, **JNI/SDL3 boundary overhead**, **cross-device build portability (`HostedBuild`, `GuestGenerationCache`)**, and **save/profile portability (`UserProfiles`, `tools/legacy/`)**.

## 1. Memory Footprint & Address-Space Optimization

### 1.1 Streaming Disassembly & Chunked C Emission (`compile_guest.py`, `phase_one.py`)

* **Current Behavior**: Large Vita titles (`eboot.bin` binaries of $15\text{ MB}$–$40\text{ MB}$ of `.text` machine code) generate tens of megabytes of intermediate Python AST/instruction objects and C source files during on-device recompilation. On $6\text{ GB}$ or $8\text{ GB}$ RAM Android devices, holding the full Capstone instruction stream and string-joined C buffer in CPython memory simultaneously risks triggering Android's Low Memory Killer (`LMK`).

* **Optimizations & Improvements**:

  * **Generator-Based Streaming Emission**: Refactor `compile_guest.py` (\~33.8 KB) to disassemble and emit one function or basic-block cluster at a time directly to buffered disk streams (`io.BufferedWriter`), calling `gc.collect()` between module partitions so peak Python RSS stays under $180\text{ MB}$ regardless of executable size.

  * **Compact C Identifier & Macro Compression**: Replace verbose emitted C variable/label names (e.g., `block_0x8104a2b0_branch_target`) with compact deterministic tokens (`b_8104a2b0`) and shared inline helpers in `guest_module.h`. This shrinks generated `.c` file sizes on disk by $35\%–45\%$, directly reducing Zig lexer/parser memory and I/O time.

### 1.2 Runtime Texture & Asset Memory Pooling (`texture_decode.h`, `shader_archive.h`)

* **Current Behavior**: Decoding GXT/PVRTC textures on the fly allocates temporary staging buffers per texture upload.

* **Optimizations & Improvements**:

  * **Ring-Buffered Vulkan Staging Arena**: Allocate a single persistent $16\text{ MB}$–$32\text{ MB}$ host-visible, coherent Vulkan staging ring buffer (`VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT`) in `zero_bridge.hpp` / `texture_decode.h` with timeline-semaphore fence tracking, eliminating per-frame `vkAllocateMemory` / `malloc` churn during heavy open-world asset streaming (e.g., *Gravity Rush*).

## 2. JNI & Native Boundary Optimization (`NativeBridge.java`, `zero_bridge.hpp`, `vitanative_touch_input.h`)

### 2.1 Zero-Allocation Hot-Path JNI Calls (`GameHud.java`, `HudSensors.java`, `touch_input.py`)

* **Current Behavior**: Touch events (`vitanative_touch_input.h`), gyro/accelerometer sensor updates (`HudSensors.java`), and HUD telemetry polls (`frame_stats.h`) cross the Java $\leftrightarrow$ C++ JNI boundary at $60\text{ Hz}$–$120\text{ Hz}$.

* **Optimizations & Improvements**:

  * **Shared Direct `ByteBuffer` Telemetry & Input Ring**: Allocate a single $4\text{ KB}$ direct `ByteBuffer` (`ByteBuffer.allocateDirect(...)`) shared between Java (`GameHud`, `HudSensors`, `PatchPlayActivity`) and C++ (`zero_bridge.hpp`, `frame_stats.h`). Java writes touch/gyro state to fixed struct offsets and reads FPS, frame-time, CPU temp, and trophy unlock flags without any per-frame JNI method invocations or object allocations.

  * **`@CriticalNative` Annotations for Scalar Queries**: Annotate pure primitive JNI methods (such as frame-counter or status checks in `NativeBridge.java` and `zero_bridge.hpp`) with `@CriticalNative` / `@FastNative` to bypass JNI transition frame setup and `JNIEnv*` overhead on ART.

### 2.2 Signal-Safe Native Watchdog & Deadlock Recovery (`window_lifecycle.h`, `guest_loader.c`)

* **Improvement**:

  * Games occasionally deadlock in guest spinlocks or hang during `onPause()` surface destruction (`window_lifecycle.h`, `docs/game-session-pause.md`). Implement a lightweight native watchdog thread in `guest_loader.c` that monitors frame heartbeat timestamps (`frame_stats.h`). If the guest render thread stalls for $> 5\text{ seconds}$ while the activity is backgrounded or paused, cleanly unblock waiting condition variables so Android never triggers an ANR (*Application Not Responding*) dialog.

## 3. Cross-Device Build Portability & Caching (`GuestGenerationCache.java`, `HostedBuild.java`)

### 3.1 Architecture-Independent Intermediate C Cache (`GuestGenerationCache.java`)

* **Current Behavior**: `GuestGenerationCache.java` (\~10.3 KB) caches guest generation artifacts locally, while `HostedBuild.java` (\~9.4 KB) and `tools/hosted_android.py` (\~34.8 KB) support pre-built hosted builds.

* **Optimizations & Improvements**:

  * **Two-Tier Cache Separation (Lifted C vs. Compiled `.so`)**: Separate `GuestGenerationCache` into:

    1. **Portable Lifted C Bundle (`guest-c-<title_id>-<ver>-<lifter_hash>.tar.zst`)**: Pure C code emitted by `compile_guest.py`, which is $100\%$ portable across all ARM64 Android devices and even desktop Linux/macOS `nativ-SP` builds.

    2. **Device-Specific Native Binary (`libguest-<mcpu_hash>.so`)**: Compiled locally via Zig in seconds from the cached C bundle.

  * Distributing or caching the **Portable Lifted C Bundle** bypasses the slow Python/Capstone disassembly and lifting stage completely on user devices while still allowing Zig to compile native `.so` binaries tuned to each user's exact CPU (`-mcpu`) and avoiding trust issues with pre-compiled third-party `.so` binaries.

### 3.2 Zstandard (`zstd`) Compression for Archives & Caches

* **Improvement**: Replace standard DEFLATE `.zip` compression for internal build caches (`GuestGenerationCache`), shader archives (`shader_archive.h`), and save snapshots (`HostedSaves`) with `zstd` (already standard in Zig's stdlib), achieving $\sim 3\times$ faster decompression speeds and $20\%–30\%$ smaller disk footprints on mobile flash storage.

## 4. Multi-User Profiles, Save Portability & Legacy Migration (`UserProfiles.java`, `tools/legacy/`)

### 4.1 Seamless Desktop $\leftrightarrow$ Android Save & Trophy Sync (`HostedSaves.java`, `TrophyCatalog.java`)

* **Current Behavior**: `UserProfiles.java` (\~3.0 KB) manages local user profiles, `HostedSaves.java` (\~19.0 KB) handles save export/import, and `tools/legacy/` contains standalone migration scripts (`migrate_standalone_save.py`, `muramasa_export.py`).

* **New Features**:

  * **In-App Legacy Standalone Save Importer**: Port the save migration logic from `tools/legacy/migrate_standalone_save.py` directly into `HostedSaves.java` so users upgrading from early standalone `nativ-SP` APKs (such as *Muramasa Rebirth* or early test builds) can import their saves directly inside the Android UI without needing Python on a PC.

  * **Per-Profile Save & Trophy Isolation (`UserProfiles.java`)**: Bind `HostedSaves` directories and `TrophyProgress` databases to active `UserProfiles` IDs so multiple players sharing a handheld (or a single user testing speedrun/modded save files vs. clean playthroughs) can switch profiles in one tap without overwriting save slots.

  * **Automated `param.sfo` Save Key & Account ID Re-Signing**: When importing saves shared from another Vita user or Vita3K (`HostedSaves.java`), automatically patch the `ACCOUNT_ID` / user-ID fields inside the save's `param.sfo` to match the active `UserProfiles` ID so Vita games never reject imported saves with *"Corrupted save data / belongs to another user"* errors.
