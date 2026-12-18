# `vita-native` (`develop-v0.15.0`) — Recompilation Edge Cases, Ad-Hoc Networking & Release Engineering Review

This seventh installment examines the subtle technical edge cases of **static binary translation on ARMv7**, **embedded CPython/Zig bootstrap mechanics**, **local ad-hoc / PSN emulation**, and **release/update engineering (`UpdateRelease.java`, `check_release_metadata.py`)**.

## 1. Static Recompilation Accuracy & ARMv7 Edge Cases (`compile_guest.py`, `arm64_site.h`, `arm64_vectors.py`)

### 1.1 Unaligned Memory Access & Exclusive Monitor (`LDREX`/`STREX`) Translation

* **Current Behavior**: PS Vita ARMv7 binaries frequently execute unaligned halfword/word loads (`LDR`/`LDRH` on non-4-byte boundaries) in packed asset parsers and use `LDREX`/`STREX` exclusive load/store pairs for lock-free ring buffers.

* **Optimizations & Improvements**:

  * **Hardware Unaligned Access & Strict Alignment Guard**: Ensure C code emitted by `compile_guest.py` uses `memcpy`-idiom helper macros (`vn_read32_unaligned(addr)`) rather than raw pointer casts (`*(uint32_t*)addr`). In Zig/Clang at `-O2`/`-O3`, 4-byte `memcpy` compiles to a single `LDR W0, [X1]` instruction on ARM64 while completely eliminating Undefined Behavior (`UB`) that causes LLVM's loop vectorizer or alias analyzer to miscompile guest memory reads.

  * **Native ARM64 `LDXR`/`STXR` or CAS Mapping for `LDREX`/`STREX`**: Map ARMv7 `LDREX`/`STREX` pairs to C11 `_Atomic` compare-and-exchange loops (`atomic_compare_exchange_weak`) keyed by reservation address in `guest_module.h` so multi-threaded lock-free queues in games never livelock under high core contention.

### 1.2 Thread-Local Storage (`TPIDRURO` / `MRC p15, 0, Rt, c13, c0, 3`)

* **Current Behavior**: Vita libraries (`SceLibc`, `ScePthread`) read the thread control block pointer via the CP15 user read-only thread ID register (`MRC p15, 0, Rt, c13, c0, 3`).

* **Optimization**:

  * Dedicate a fixed ARM64 callee-saved platform register (such as `X28` via Zig/Clang `-ffixed-x28` or `__thread` TLS pointer cached in `CPUState`) for `TPIDRURO` inside `guest_module.h`. Replacing a C helper function call with a single register read (`mov x0, x28`) removes thousands of call instructions per frame in C++ standard library / allocator hot paths.

### 1.3 C++ Exception Unwinding & `setjmp`/`longjmp` Across Translated Frames

* **Improvement**:

  * Games compiled with Sony's SNC/GCC Vita toolchain occasionally use `setjmp`/`longjmp` or SJLJ (setjmp/longjmp) exception tables. Ensure `compile_guest.py` detects `setjmp` call sites and marks local register variables in enclosing functions `volatile` (or flushes them to `CPUState` prior to the call) so `longjmp` restoration never clobbers register-promoted guest state.

## 2. Embedded CPython & Zig Bootstrap Mechanics (`python_main.c`, `runtime_013.sh`, `experimental_launch.py`)

### 2.1 Zero-Copy Asset Extraction & Bytecode Pre-Compilation (`python_main.c`, `package_android_builder.py`)

* **Current Behavior**: `python_main.c` (\~183 bytes) bootstraps the embedded CPython runtime on Android, and `package_android_builder.py` (\~24.0 KB) packages the Python scripts (`compile_guest.py`, `phase_one.py`, `arm64_flow.py`, `arm64_vectors.py`) and Capstone bindings.

* **Optimizations & Improvements**:

  * **Pre-Compile `.pyc` Bytecode at APK Build Time**: Run `python -m compileall -o 2` inside `package_android_builder.py` and bundle the embedded standard library + Capstone inside a single uncompressed `python3xx.zip` (`zipimport`). This eliminates thousands of small-file `open()`/`stat()` syscalls on Android's scoped storage during CPython startup, cutting `AndroidBuildService` initialization time from $\sim 2.5\text{ s}$ to $< 250\text{ ms}$.

  * **Direct JNI `libpython` Embedding vs. Subprocess Fork**: If `AndroidBuildService` currently spawns `python` / `zig` via `ProcessBuilder`, keep CPython embedded in-process via `python_main.c` (with clean `Py_NewInterpreter` sub-interpreter teardown) so build progress, line-by-line disassembly percentages, and cancellation flags communicate over shared memory rather than stdout pipe parsing.

### 2.2 Zig Global Cache (`ZIG_GLOBAL_CACHE_DIR`) & Linker Optimization (`generate_guest.sh`)

* **Optimization**:

  * Point `ZIG_GLOBAL_CACHE_DIR` explicitly to `getCacheDir()/zig-cache` (which is excluded from Android Auto Backup and scoped-storage media scans) and pass `--gc-sections -s` when building release `libguest.so` binaries (preserving debug symbols in a separate sidecar `.sym` file for crash symbolication), reducing final `libguest.so` size by $40\%–60\%$.

## 3. Networking, Ad-Hoc Multiplayer & Online Services (`OnlineLaunch.java`, `network_security.xml`)

### 3.1 Local Ad-Hoc Multiplayer over LAN / Wi-Fi Direct (`OnlineLaunch.java`)

* **Current Behavior**: `OnlineLaunch.java` (\~1.1 KB) and `app/src/main/res/xml/network_security.xml` (\~429 bytes) configure online launch parameters and network security policies.

* **New Features**:

  * **UDP Broadcast Tunnel for PSP/Vita Ad-Hoc (`SceNetAdhoc`)**: Many iconic Vita titles (*Soul Sacrifice Delta*, *Freedom Wars*, *Toukiden Kiwami*, *God Eater 2*) rely on local Ad-Hoc Wi-Fi (`SceNetAdhoc` / `SceNetAdhocMatching`). Bridge `SceNetAdhoc` calls in `zero_bridge.hpp` to standard IPv4 UDP multicast/broadcast packets on a configurable LAN port (compatible with XLink Kai / Vita3K Ad-Hoc framing) so two Android devices on the same Wi-Fi hotspot can play local co-op seamlessly.

  * **Offline PSN / `SceNp` Mock Responder**: Games that block boot or hang on "Signing in to PlayStation Network" (`SceNpManager`, `SceNpAuth`) can stall indefinitely. Add an optional **"Offline PSN Stub"** toggle in `RuntimeSettings.java` that immediately returns `SCE_NP_ERROR_OFFLINE` or a synthetic local ticket (`UserProfiles.java`), allowing offline single-player modes to proceed without network timeouts.

## 4. Release Engineering, Versioning & Telemetry (`UpdateRelease.java`, `check_release_metadata.py`, `TODO.md`)

### 4.1 Delta APK Updates & ABI-Split Release Artifacts (`UpdateRelease.java`, `release_arm64.py`)

* **Current Behavior**: `UpdateRelease.java` (\~4.4 KB), `AppUpdates.java` (\~14.9 KB), and `tools/release_arm64.py` (\~3.7 KB) manage GitHub release checking and ARM64 packaging.

* **Improvements**:

  * **Split "Lite Runtime" vs. "Full Builder" Release Channels**: Because the embedded Zig + CPython builder toolchain accounts for the bulk of the APK size, publish two coordinated artifacts in `release_arm64.py` and surface them in `AppUpdates.java`:

    1. **`vita-native-player-arm64.apk`** ($\sim 25\text{ MB}$): Lightweight runtime player for users importing pre-built `HostedBuild` packages or updating the UI/runtime without re-downloading Zig.

    2. **`vita-native-builder-arm64.apk`**: Full standalone on-device compiler bundle.

  * **Automated Changelog & `TODO.md` / `check_release_metadata.py` Sync**: Extend `tools/check_release_metadata.py` (\~3.2 KB) to verify that `app/build.gradle` `versionName`, `recompa.json` metadata, `docs/releasing.md` version tags, and `patches/catalog.json` schema versions are strictly synchronized before tagging any release.

### 4.2 Interactive Built-In Documentation & Troubleshooting Viewer (`SetupGuide.java`, `docs/*.md`)

* **Improvement**:

  * The repository already contains thorough user guides (`docs/building.md`, `docs/shader-caching.md`, `docs/dualsense-touchpad-qa.md`, `docs/vita3k-trophy-import.md`). Bundle stripped-down Markdown/HTML versions of key troubleshooting guides into `app/src/main/assets/help/` and link directly to the relevant section when `BuildPreflight` or `FirmwareStore` reports a setup error (e.g., tapping *"Why did eboot.bin fail?"* opens the exact section explaining decrypted vs. encrypted dumps).
