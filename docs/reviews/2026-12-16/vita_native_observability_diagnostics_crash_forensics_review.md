# `vita-native` (`develop-v0.15.0`) — Observability, Structured Diagnostics & Crash Forensics Review

This sixteenth installment focuses on **production observability, self-diagnosing build/runtime pipelines, structured log aggregation, and deterministic crash forensics** across `DeviceReport.java`, `BuildFeedback.java`, `CompatibilityReport.java`, and `guest_loader.c`.

## 1. Unified Diagnostic Bundle & Privacy-First Telemetry (`DeviceReport.java`, `BuildFeedback.java`)

### 1.1 One-Click Compressed Diagnostic Archive (`DeviceReport.java`, `CompatibilityReport.java`)

* **Current Behavior**: `DeviceReport.java` (\~6.4 KB), `BuildFeedback.java` (\~5.3 KB), and `CompatibilityReport.java` (\~3.0 KB) assemble textual device and build reports. When users encounter a compilation failure in `AndroidBuildService` or a rendering glitch in `PatchPlayActivity`, critical context is often scattered across Android Logcat, Zig `stderr`, CPython tracebacks, and `runtime-options.json`.

* **New Feature**:

  * **Structured `vitanative-diag-<TITLE_ID>-<timestamp>.zip` Exporter**: Package a sanitized diagnostic bundle containing:

    1. `device.json`: SoC model (`Build.HARDWARE` / `SOC_MODEL`), Android API level, RAM capacity, Vulkan driver vendor/version (`GpuDrivers.java`), and active Turnip driver SHA-256.

    2. `build-attempt.json`: Stage timings (`BuildTimings.java`), compiler flags, and the last 200 lines of CPython/Zig output (`BuildAttempt.java`).

    3. `runtime-effective.json`: Merged global + per-game `RuntimeSettings` and active `PatchPlans` IDs.

    4. **Automatic PII Redaction**: Strip user-specific SAF external storage paths (`/storage/emulated/0/...` $\rightarrow$ `<EXT_STORAGE>/...`) and account IDs before exporting so reports are safe to attach directly to public GitHub issues (`patches/FEEDBACK-TEMPLATE.md`).

### 1.2 In-App Logcat Ring Buffer & Filterable Console (`AndroidBuildActivity.java`)

* **Improvement**:

  * Capture tagged native & Java log lines (`VitaNative`, `NativSP`, `ZigBuild`, `GuestLoader`) in an in-memory bounded ring buffer ($2,048$ lines) accessible via a **"View Session Log"** sheet in `DiagnosticsDialog`. Users on non-rooted phones without ADB access can filter by `ERROR`/`WARN` and copy stack traces in one tap.

## 2. Deterministic Crash & Hang Forensics (`guest_loader.c`, `zero_bridge.hpp`)

### 2.1 Signal Handler with Alternate Signal Stack (`sigaltstack`) (`guest_loader.c`)

* **Current Behavior**: `tools/android/guest_loader.c` (\~1.3 KB) loads `libguest.so` and transfers execution to recompiled guest code. If guest code overflows its stack or dereferences an unmapped guest pointer (`SIGSEGV`), standard signal handlers fail to run if the thread's stack pointer (`SP`) is corrupted.

* **Improvements**:

  * **Dedicated `sigaltstack` Crash Handler**: Allocate a dedicated $32\text{ KB}$ alternate signal stack per native worker thread via `sigaltstack()` in `guest_loader.c` / `zero_bridge.hpp`.

  * **Async-Signal-Safe Mini-Dump (`crash.bin`)**: Inside the `SIGSEGV`/`SIGILL`/`SIGABRT` handler, use only async-signal-safe syscalls (`open`, `write`, `fsync`, `close`) to persist the faulting signal code, fault address (`si_addr`), ARM64 `ucontext_t` general-purpose registers (`X0`–`X30`, `PC`, `SP`), `libguest.so` load bias (`dl_iterate_phdr`), and the circular HLE syscall trail. On next app launch, `LibraryActivity` detects `crash.bin` and offers a one-tap **"Submit Crash Report"** prompt.

### 2.2 Guest Infinite-Loop & Frame-Stall Detector (`frame_stats.h`)

* **Improvement**:

  * Track monotonic frame counters (`frame_stats.h`) and audio buffer submission timestamps. If audio continues playing (`sceAudioOutOutput` advancing) while video frames freeze for $> 8\text{ seconds}$, flag a **GPU/Swapchain Stall** distinct from a **CPU Deadlock** in `CompatibilityReport.java` so triage maintainers immediately know whether to investigate Vulkan sync primitives or guest threading.

## 3. Recompiler Diagnostics & Differential Testing (`tools/build_debug.py`, `tests/test_compile_guest.py`)

### 3.1 Side-by-Side QEMU / Unicorn Reference Execution Harness (`tests/test_compile_guest.py`)

* **New Feature**:

  * Add an optional developer verification harness in `tools/build_debug.py` (\~14.4 KB) that executes small isolated ARMv7/Thumb-2 basic blocks under both **Unicorn Engine** (reference ARMv7 emulator) and the C output of `compile_guest.py`, asserting identical post-execution register (`R0`–`R12`, `SP`, `LR`) and `NZCV` flag states. This catches subtle carry/overflow flag translation bugs (`SBC`, `RSB`, `ASR` carry-out) automatically during development.
