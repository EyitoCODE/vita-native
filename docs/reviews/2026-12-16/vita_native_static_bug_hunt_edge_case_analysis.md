# `vita-native` (`develop-v0.15.0`) — Static Bug Hunt, Concurrency Risks & Edge-Case Analysis

This eleventh installment performs a **defensive static audit** across the repository's Java concurrency primitives, Python file/subprocess handling, C/C++ memory/alignment macros, and cross-component contracts to surface subtle edge-case bugs before they impact users in production.

## 1. Concurrency, Race Conditions & Lifecycle Bugs in Java (`dev.vitanative.library.*`)

### 1.1 Unsynchronized Shared State Between `AndroidBuildService` and `AndroidBuildActivity`

* **Risk Area**: `AndroidBuildService.java` (\~68.8 KB) and `AndroidBuildActivity.java` (\~52.7 KB) coordinate build progress, pause/resume signals (`vn_build_pause.xml`, `vn_build_resume.xml`), and build timing metrics (`BuildTimings.java`, `BuildAttemptStore.java`).

* **Potential Failure Modes**:

  * **UI Callback Leaks on Activity Rotation**: If `AndroidBuildActivity` registers a progress listener or `BroadcastReceiver` without strictly unregistering in `onStop()`/`onDestroy()`—or if background worker threads invoke `View` mutations after `isFinishing() || isDestroyed()`—configuration changes (attaching a Bluetooth controller or rotating the device) can trigger `WindowManager$BadTokenException` or `NullPointerException`.

  * **Pause/Resume Race During Subprocess Boundaries**: If a user taps **Pause** (`vn_build_pause`) at the exact millisecond CPython (`compile_guest.py`) finishes and `AndroidBuildService` transitions to spawning Zig, a naive boolean `isPaused` flag can be missed unless the stage runner checks a `CountDownLatch` / `ReentrantLock` condition barrier *atomically* between every pipeline phase.

* **Fix**: Expose build state as an immutable `BuildSnapshot` snapshot object backed by an `AtomicReference<BuildSnapshot>` with a thread-safe `CopyOnWriteArrayList<BuildListener>`, and enforce an explicit stage-gate barrier before launching each child stage.

### 1.2 File Descriptor & `ZipInputStream` Leaks on Exception Paths (`LibraryFiles.java`, `VitaDump.java`)

* **Risk Area**: `LibraryFiles.java` (\~60.1 KB), `VitaDump.java` (\~6.0 KB), `CustomCovers.java` (\~5.3 KB), and `StorageCopy.java` (\~2.8 KB) open `ParcelFileDescriptor`, `InputStream`, and `ZipInputStream` handles across SAF `content://` URIs.

* **Potential Failure Modes**:

  * Calling `ContentResolver.openFileDescriptor(uri, "r")` without wrapping the `ParcelFileDescriptor` itself in `try-with-resources` (even if the inner `FileInputStream` is closed) leaks binder file descriptors on certain Android OEM ROMs, eventually triggering `Too many open files` (`EMFILE`) when scanning large 100+ game libraries.

  * `CustomCovers.java` decoding arbitrary user-supplied cover PNG/JPEG files via `BitmapFactory.decodeStream()` without first probing `inJustDecodeBounds = true` and setting `inSampleSize` can throw `OutOfMemoryError` if a user imports a $4096\times 4096$ custom cover image.

## 2. Python Build & Patch Script Edge Cases (`app/src/main/assets/build/`, `tools/*.py`)

### 2.1 Encoding, Path Separator & Subprocess Deadlock Traps (`compile_guest.py`, `hosted_android.py`, `integrate_runtime.py`)

* **Risk Area**: `compile_guest.py` (\~33.8 KB), `tools/hosted_android.py` (\~34.8 KB), `tools/integrate_runtime.py` (\~21.8 KB), and `tools/release_checks.py` (\~21.5 KB).

* **Potential Failure Modes**:

  * **Implicit Locale Encoding in `open()`**: Calling `open(path, "r")` or `open(path, "w")` without explicit `encoding="utf-8"` fails on Windows hosts (where the default codec is `cp1252`) whenever `param.sfo` titles or `patches/catalog.json` entries contain Japanese/CJK characters or Unicode symbols (`™`, `®`, `—`). Enforce `encoding="utf-8", errors="replace"` across all text I/O.

  * **`subprocess.PIPE` Buffer Deadlock**: Invoking Zig or CPython with `stdout=subprocess.PIPE, stderr=subprocess.PIPE` followed by `proc.wait()` before draining pipes will deadlock indefinitely if compiler warnings exceed the OS pipe buffer ($64\text{ KB}$ on Linux/Android). Always stream output incrementally or merge `stderr=subprocess.STDOUT` into a rolling log file.

  * **Unordered Directory Traversal (`os.listdir` / `glob`)**: Iterating over `os.listdir()` without `sorted()` in `patch_catalog.py`, `patch_bundle.py`, or `compile_guest.py` produces non-deterministic JSON catalog ordering and non-reproducible C symbol emission across ext4 vs. F2FS vs. APFS filesystems.

### 2.2 Arithmetic & Bit-Shift Edge Cases in ARMv7 Lifter (`compile_guest.py`, `arm64_vectors.py`)

* **Potential Failure Modes**:

  * **Undefined Behavior on 32-Bit Shifts in C**: In ARMv7, register-controlled shifts (`LSL r0, r1, r2` where `r2 >= 32`) have well-defined architectural semantics (e.g., `LSL` by 32 yields `0`, `ASR` by $\ge 32$ yields `0` or `0xFFFFFFFF`). In C, `uint32_t x << 32` is **Undefined Behavior**, which Clang/Zig optimizes aggressively in ways that corrupt guest arithmetic. Audit `compile_guest.py` to guarantee all variable shifts go through masked/branched helpers (`vn_lsl32(val, shift & 0xFF)`).

  * **Thumb-2 `IT` (If-Then) Block Boundary Splitting**: Ensure basic-block splitting in `arm64_flow.py` never splits an `IT` conditional block across two separate C labels or targets an instruction *inside* an `IT` block without clearing the IT state flags, which otherwise causes mispredicated instructions on recovery.

## 3. Native C/C++ Runtime & Shader Cache Edge Cases (`tools/android/*.h`, `*.hpp`, `*.c`)

### 3.1 `shader_archive.h` Corruption & Version Skew Recovery

* **Risk Area**: `tools/android/shader_archive.h` (\~9.2 KB) and `ShaderCache.java` (\~8.8 KB).

* **Potential Failure Modes**:

  * **Partial Write on Crash**: If the game crashes mid-shader-compilation while appending to the shader archive on disk, a trailing truncated entry can cause subsequent launches to read garbage SPIR-V lengths and fail or crash during `vkCreateShaderModule`.

  * **Fix**: Write each archive record with a trailing CRC32/xxhash64 footer and `magic_end` sentinel; during `shader_archive.h` startup load, validate records sequentially and automatically truncate (`ftruncate`) at the last valid sentinel instead of discarding the entire cache.

### 3.2 `bounded_frame_capture.patch` & `frame_stats.h` Integer Overflow on Long Sessions

* **Risk Area**: `tools/android/frame_stats.h` (\~2.1 KB) and `tools/android/adaptive_frames.hpp` (\~3.9 KB).

* **Potential Failure Modes**:

  * Ensure all nanosecond monotonic timestamps (`CLOCK_MONOTONIC`) use `uint64_t` / `int64_t` (`steady_clock`) rather than `uint32_t` microsecond counters, which wrap around every $\sim 71.5\text{ minutes}$ and can cause frame-pacing stalls or divide-by-zero FPS spikes during multi-hour RPG sessions.

### 3.3 `vitanative_touch_input.h` Multi-Touch Pointer ID Out-of-Bounds Guard

* **Risk Area**: `tools/android/vitanative_touch_input.h` (\~738 bytes) and `tools/android/touch_input.py` (\~4.8 KB).

* **Fix**: PS Vita front and rear touch panels support up to 6 and 4 simultaneous touch points respectively (`SCE_TOUCH_MAX_REPORT = 8`), whereas Android `MotionEvent` can report 10+ simultaneous pointers (or palm touches). Clamp incoming pointer indices strictly to `[0, SCE_TOUCH_MAX_REPORT - 1]` inside `vitanative_touch_input.h` to prevent stack/array out-of-bounds writes when resting palms on tablet screens.

## 4. High-Leverage Quick-Win Checklist (Under 1 Day Each)

1. **Enforce `sorted()` on all directory scans** in `tools/patch_catalog.py`, `tools/patch_bundle.py`, and `compile_guest.py` for byte-identical deterministic outputs.

2. **Add `inJustDecodeBounds` downsampling** in `CustomCovers.java` to cap decoded cover bitmaps at $512\times 512$ `RGB_565`/`ARGB_8888`, saving $\sim 15\text{ MB}$–$40\text{ MB}$ of Java heap on large libraries.

3. **Clamp multi-touch report counts** to `SCE_TOUCH_MAX_REPORT` in `vitanative_touch_input.h`.

4. **Add `encoding="utf-8"`** to every `open()` and `Path.read_text()`/`write_text()` call across `tools/*.py` and `compile_guest.py`.

5. **Add CRC/sentinel truncation recovery** to `shader_archive.h` so interrupted sessions never corrupt accumulated shader caches.
