# `vita-native` (`develop-v0.15.0`) — Supply-Chain Security, Reproducible Builds & Sandboxing Review

This fourteenth installment audits the **software supply chain, cryptographic provenance, and runtime sandboxing** across `vita-native`'s embedded Zig/CPython toolchains, GitHub Actions CI (`patch-catalog.yml`), self-updater (`AppUpdates.java`), and third-party native dependencies (`assets/licenses/components/`).

## 1. Embedded Toolchain & Binary Supply-Chain Provenance (`package_android_builder.py`, `release_arm64.py`)

### 1.1 Cryptographic Verification of Embedded Zig & CPython Payloads (`package_android_builder.py`, `build_lsfg.sh`)

* **Current Behavior**: `tools/package_android_builder.py` (\~24.0 KB), `tools/split_android_runtime.py` (\~16.3 KB), and `tools/build_lsfg.sh` (\~2.6 KB) assemble external native toolchains (Zig compiler binaries, CPython runtime, Capstone libraries, and LSFG binaries) into the Android builder package.

* **Optimizations & Improvements**:

  * **Pinned SHA-256 Lockfile (`toolchain-lock.json`)**: Introduce a version-controlled `toolchain-lock.json` manifest recording the exact upstream URLs, versions, and SHA-256 digests for every downloaded Zig, CPython, Capstone, and prebuilt native dependency. Fail `package_android_builder.py` and `release_checks.py` immediately if any fetched tarball or binary blob deviates from the pinned digest.

  * **Runtime Integrity Check Before Execution (`AndroidBuildService.java`)**: Before invoking extracted Zig or CPython binaries from `getFilesDir()` / `getCodeCacheDir()`, verify a lightweight manifest digest (`toolchain.sha256`) so corrupted flash writes or tampered local files fail cleanly in preflight rather than crashing mid-build with `SIGILL` or `Exec format error`.

## 2. Cryptographic Signing for Community Patches & Catalog Updates (`PatchPlans.java`, `patch_catalog.py`)

### 2.1 Ed25519 Signature Verification via Bundled `monocypher` (`PatchPlans.java`, `patches/catalog.json`)

* **Current Behavior**: `patches/catalog.json` (\~2.0 KB), `patches/schema/v1.json` (\~2.7 KB), `tools/patch_catalog.py` (\~13.6 KB), and `PatchPlans.java` (\~17.5 KB) distribute and apply binary patches (`game_patch.py`) directly to executable guest code. Notably, `monocypher` (which includes fast, tiny Ed25519 signature verification) is already bundled and licensed in `app/src/main/assets/licenses/components/monocypher.txt`!

* **New Feature**:

  * **Signed Official Catalogs & Community Trust Tiers**: Have the `.github/workflows/patch-catalog.yml` CI workflow sign `patches/catalog.json` with an Ed25519 repository signing key (stored in GitHub Secrets), embedding the public verification key in `PatchPlans.java`.

  * Surface a clear trust badge in the UI:

    * **Verified Catalog Patch** (valid Ed25519 signature from `eyitocode/vita-native` CI).

    * **Local / Unverified Custom Patch** (user-imported JSON patch with explicit confirmation prompt before patching `eboot.bin`).

## 3. Native Runtime Sandboxing & Least-Privilege Hardening (`guest_loader.c`, `AndroidManifest.xml`)

### 3.1 Seccomp-BPF & Memory Protection (`W^X`) Hardening for `libguest.so` (`guest_loader.c`, `padded_view.h`)

* **Current Behavior**: `tools/android/guest_loader.c` (\~1.3 KB) dynamically loads `libguest.so` via `dlopen()` into the host Android app process, and `tools/android/padded_view.h` (\~3.6 KB) maps guest memory segments. Because `libguest.so` executes translated game code inside the same Linux UID as the Android app, a guest buffer overflow or malformed game asset could theoretically invoke arbitrary Linux syscalls (`execve`, `ptrace`, `openat` outside game directories).

* **Security Improvements**:

  * **Strict `W^X` (Write XOR Execute) Page Permissions**: Ensure `padded_view.h` and `guest_loader.c` never map guest RAM (`ux0:` heap/stack) with `PROT_EXEC`, and never map `libguest.so` code segments with `PROT_WRITE`. Since `vita-native` uses ahead-of-time static recompilation rather than runtime JIT, executable pages never need write permissions at runtime.

  * **Scoped File-System Path Canonicalization in HLE `sceIoOpen` (`zero_bridge.hpp`)**: In the native HLE `SceIofilemgr` bridge, resolve every Vita path (`ux0:`, `app0:`, `savedata0:`) using `realpath()` / lexical normalization and verify it stays strictly within the active game's sandboxed `ux0/app/<TITLE_ID>`, `ux0/user/00/savedata/<TITLE_ID>`, or `app0` root—blocking any maliciously crafted game save or mod from reading `FirmwareStore` keys or other titles' save data.

### 3.2 `AndroidManifest.xml` Attack Surface Reduction (`AndroidManifest.xml`, `UpdateApkProvider.java`)

* **Audit Findings & Fixes**:

  * Explicitly set `android:allowBackup="false"` (or configure `android:fullBackupContent` / `dataExtractionRules` to exclude multi-gigabyte compiled `libguest.so` and `ShaderCache` directories while backing up lightweight `GamePreferences` and `TrophyProgress`).

  * Verify `UpdateApkProvider.java` (\~3.0 KB) restricts its `<paths>` XML strictly to `cache-path` `updates/` with `android:exported="false"` and `android:grantUriPermissions="true"`.

## 4. Third-Party Dependency Hygiene & License Automation (`assets/licenses/`, `docs/third-party.md`)

### 4.1 Automated License & Vulnerability Audit (`docs/third-party.md`, `check_release_metadata.py`)

* **Current Behavior**: `app/src/main/assets/licenses/components/` tracks 16 third-party component licenses (`bzip2`, `expat`, `fidelityfx`, `hevag`, `imgui`, `kenney-prompts`, `libatrac9`, `libffi`, `monocypher`, `openssl`, `stb_image`, `stb_image_write`, `vitasdk`, `xxhash`, `xz`, plus `sceutils-MIT.txt`), documented in `docs/third-party.md` (\~3.1 KB).

* **Improvements**:

  * **In-App Open-Source Licenses Viewer**: Add an **"Open-Source Licenses"** screen in `LibrarySettings.java` that dynamically enumerates and renders `assets/licenses/components/*.txt` so users can inspect attribution directly inside the APK without needing repository access.

  * **CI License Sync Gate**: Extend `tools/check_release_metadata.py` (\~3.2 KB) to assert that every file in `app/src/main/assets/licenses/components/` is referenced in `docs/third-party.md` and vice versa, preventing documentation drift when upgrading or adding native libraries.
