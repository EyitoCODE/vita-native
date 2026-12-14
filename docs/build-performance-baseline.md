# On-device build timing baseline

Use the separate v0.14 measurement build. Do not optimize until the baseline isolates a repeated hotspot. Do not use a personal profile or change its app state; wait for explicit device testing authorization. Use the same owned Muramasa region/version and input route in a disposable Tab S9 QA environment, no live saves, with firmware already prepared. Keep artifact, Android user/device/OS, storage, starting temperature/charging, worker limits, LTO, shader/pacing/variant and game settings constant. Let the device cool back to the same range.

1. Run three **true cold builds**, each starting with no Ready module, no pre-copied game and empty app object cache. Use independent disposable starting snapshots or an isolated instrumentation package; never wipe a user install just to collect data. Record success/failure and whether optional variants ran. Do not use a Play/Ready shortcut as a timed run.
2. In a separate experiment, preserve cache or existing game copy on an isolated QA starting state but make sure a true compile is required; label reuse clearly and do not fold those numbers into cold-build statistics.
3. Collect only the `VitaBuildTiming` log tag for the QA build attempt; a normal logcat filter is `VitaBuildTiming:I *:S`. Keep historical raw build logs private. One end-of-attempt line reports queue delay separately from active build time and names reached stages. Compiler lines appear in execution order (stock first, then completed optional variants). The outer stock compile/link interval includes compiler-setup overhead and failed ThinLTO work if retried; inner lines only represent successful compiler invocations. `link_workers=0` means no explicit ThinLTO backend worker count, not zero linker threads. Shaders, variants, and other clock buckets are separate; do not add nested compiler timings to the outer total. Firmware stage here means reading/verifying/extracting the prepared ZIP for the build, not downloading it.
4. Compare each phase using all three raw numeric rows, median and min/max. Queue time should not be counted in elapsed build time; named stages plus `other_ms` should equal `build_ms`. Compare cold versus reuse separately and include cache hits, compiled objects, peak workers, and measured link mode. If a run lacks a final line (for example, process kill), mark the run incomplete rather than assigning zero.

## Galaxy Tab S9 baseline, December 13, 2026

Galaxy Tab S9 SM-X710, Android 16, isolated debug app dev.vitanative.perfqa. The Android runtime and toolkit payloads matched the frozen v0.13.0 candidate; only the timing QA build was installed for these runs. Used the same local Muramasa Rebirth North America 1.00 (PCSE00240) game ZIP, prepared firmware ZIP, internal storage and default standard build mode for all runs. Each run started with empty timing-app build storage and no ready module. The tablet was USB powered, starting at 25.9–26.9 °C battery temperature and reporting thermal status 0 at start and subsequent sample. No gameplay was launched.

| Run | Total | Object compile | Guest generation | Link | Peak workers |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 308.665 s | 232.431 s | 65.787 s | 0.209 s | 2 |
| 2 | 247.275 s | 169.092 s | 65.778 s | 0.112 s | 3 |
| 3 | 313.671 s | 234.322 s | 68.247 s | 0.208 s | 2 |
| Median | 308.665 s | 232.431 s | 65.787 s | 0.208 s | 2 |

Every run succeeded, compiled 30 objects with zero cache hits, and recorded zero queue delay. No optional variants ran. Object compilation accounted for 68–75% of the total; linking took under a quarter second. The fastest run reached three workers under the same dynamic policy, but worker count was not independently controlled and may reflect available memory or other conditions.

Next experiment: measure memory headroom, estimated worker reservations and time spent waiting for a worker slot. Compare bounded two-worker and three-worker runs on the Tab S9 before changing the memory guard or worker default. Keep warm-cache experiments separate. No claim about other games, devices, or frame pacing.
