# `vita-native` (`develop-v0.15.0`) — Power Management, Battery Telemetry & Background Scheduling Review

This thirteenth installment examines **energy efficiency, thermal budgets, wake-lock discipline, and Android background execution constraints** across `AndroidBuildService.java`, `CpuTemperature.java`, `HudSensors.java`, and the native `nativ-SP` render/simulation loop.

## 1. Background Build Service & Wake-Lock Discipline (`AndroidBuildService.java`, `BuildAttemptStore.java`)

### 1.1 Scoped `PARTIAL_WAKE_LOCK` & Wi-Fi Lock Management (`AndroidBuildService.java`)

* **Current Behavior**: `AndroidBuildService.java` (\~68.8 KB) runs multi-minute Python + Zig compilation jobs in the background (`vn_build_pause.xml`, `vn_build_resume.xml`). When the user turns off the Android screen during a long compile, aggressive OEM power managers (Samsung Freecess, Xiaomi MIUI/HyperOS, OnePlus OxygenOS) can suspend CPU cores or throttle background threads to near-zero frequency unless a proper wake lock is held.

* **Optimizations & Improvements**:

  * **Timeout-Bounded `PARTIAL_WAKE_LOCK` per Stage**: Acquire `PowerManager.PARTIAL_WAKE_LOCK` with a deterministic per-stage safety timeout (e.g., `15 * 60 * 1000L` ms) inside `AndroidBuildService.onStartCommand()` and release it strictly inside a `finally` block when the build queue empties, pauses (`vn_build_pause`), or encounters an error—preventing runaway battery drain if a child process hangs.

  * **Charging-Only & Battery-Floor Guardrails (`BuildPreflight.java`)**: Before starting a full multi-minute Zig build, check `BatteryManager.EXTRA_LEVEL` and `EXTRA_PLUGGED` in `BuildPreflight.java` (\~1.4 KB). If battery is $< 20\%$ and unplugged, surface a non-blocking warning offering **"Build Now Anyway"** or **"Queue Until Charging"** (listening via `Intent.ACTION_POWER_CONNECTED` / `WorkManager` `Constraints.setRequiresCharging(true)`).

### 1.2 Android 14/15 `dataSync` Foreground Service Timeout Compliance

* **Current Behavior**: Starting in Android 14 (`targetSdk 34+`) and enforced strictly in Android 15, `FOREGROUND_SERVICE_TYPE_DATA_SYNC` services are capped at a cumulative 6 hours within a 24-hour window before `Service.onTimeout()` is invoked by the OS.

* **Fix**:

  * Override `onTimeout(int startId, int fgsType)` in `AndroidBuildService.java` to gracefully checkpoint the active build stage (`BuildAttemptStore.java`), flush open C/object buffers, post a user-visible notification (*"Build paused due to system background limit — tap to resume"*), and call `stopSelf()` cleanly rather than letting Android crash the process with `RemoteServiceException`.

## 2. Runtime Battery Telemetry & Idle Power Savings (`CpuTemperature.java`, `HudSensors.java`, `adaptive_frames.hpp`)

### 2.1 Real-Time Wattage, Current (`mA`) & SoC Thermal Headroom in `GameHud`

* **Current Behavior**: `CpuTemperature.java` (\~1.7 KB) reads thermal zone sensors and `HudSensors.java` (\~3.7 KB) exposes device sensor metrics to `GameHud.java` (\~15.8 KB).

* **New Features**:

  * **Battery Power Draw (`mW` / `mA`) & Estimated Playtime Remaining**: Query `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` and `EXTRA_VOLTAGE` in `HudSensors.java` (averaging over a 10-sample moving window) to display live system power draw in Watts (e.g., `4.2 W`) and estimated remaining battery hours inside `GameHud` and `CompatibilityReport.java`. This gives handheld testers immediate visibility into the battery cost of $60\text{ FPS}$ patches, $2\times$ resolution scaling, or LSFG frame generation.

  * **Multi-Zone Thermal Aggregation (`CpuTemperature.java`)**: Extend `CpuTemperature.java` to inspect `/sys/class/thermal/thermal_zone*/type` for `cpu`, `gpu`, `skin` / `quiet-therm`, and `battery` zones rather than relying on a single hardcoded `thermal_zone0` index (which on some Snapdragon SoCs reports an unused modem or camera sensor).

### 2.2 Menu & Pause-Screen Frame-Rate Throttling (`adaptive_frames.hpp`, `docs/game-session-pause.md`)

* **Optimization**:

  * When the `GameHud` pause menu is open (`docs/game-session-pause.md`) or the Vita game is sitting in a static 2D visual-novel/menu screen with zero controller/touch input for $> 10\text{ seconds}$, dynamically drop the host presentation cadence in `adaptive_frames.hpp` (\~3.9 KB) from $60/120\text{ Hz}$ down to $15\text{–}20\text{ Hz}$ (and suspend LSFG optical flow), cutting idle GPU/display power consumption by up to $55\%$ on handhelds.

## 3. Storage Wear & Flash I/O Reduction (`GuestGenerationCache.java`, `ShaderCache.java`)

### 3.1 Minimizing Write Amplification on Mobile UFS/eMMC Flash

* **Optimization**:

  * **In-Memory `tmpfs` / Cache Staging for Ephemeral `.c` and `.o` Intermediates**: During `AndroidBuildService` compilation, write transient preprocessed/assembly intermediates to a compact staging directory cleaned immediately upon `libguest.so` linking, rather than syncing thousands of temporary files to persistent storage.

  * **Debounced `SharedPreferences` & JSON Metadata Writes**: Batch rapid updates to `LibraryPlaytime.java` (\~2.8 KB) and `TrophyProgress.java` (\~7.6 KB) so playtime counters flush to disk at most once every $60\text{ seconds}$ and on `onPause()`, preventing unnecessary flash write cycles every frame/second during gameplay.
