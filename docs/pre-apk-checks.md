# Pre-APK checks

Run these gates on Linux or WSL before packaging the app. They need no PS Vita
games, firmware, saves, keys, emulator data, Android package, or connected device.
The native source comes from the pinned revision in your local nativ-SP Git
checkout. The runner never fetches, pushes, assembles an APK, or calls ADB.

Prerequisites: Git, tar, a C compiler, Python with the pinned exporter's
Capstone dependency, and the matching Android toolchain for the full run.
Use the toolchain's SPIR-V validator or a local command named spirv-val.

~~~sh
python3 -B tools/pre_apk_checks.py \
  --exporter /path/to/nativ-sp \
  --toolchain /path/to/android-toolchain \
  --require-native \
  --out /tmp/vita-preapk-run-001
~~~

For a source-only pass, omit the toolchain and require-native flags. The report
marks the native link as not requested; that does not count as an Android build
pass. Independent SPIR-V validation requires a local validator even on this path:
the shader test is skipped without one, and the runner rejects skipped tests.
Choose a new output directory each run. Look in summary.json for the first failed
stage and its stage log for details. Child failures, zero tests, skips, and
timeouts never count as a pass. On Linux timeouts also stop the command's process
group so an abandoned compiler or fixture cannot keep running.

| Gate | What it catches | What it doesn't prove |
| --- | --- | --- |
| Clean pinned source setup | Missing imports, changed patch anchors, and integration that only works in an already-patched tree. | A different exporter revision works. |
| Indirect Thumb dispatch | A synthetic ELF reaches the real analyzer and C generator; headless emitted C must identify the unseeded target and resolve it with an explicit seed. | The analyzer can infer every indirect call in proprietary games. |
| Shader translation | The real translator must lower a shared nested exit into valid Vulkan SPIR-V and reject a mismatched exit. | Driver rendering, visual fidelity, or hardware frame times. |
| Movie smoke | The real bridge runs direct and callback paths against deterministic media API output, checking READY, PLAY, paced video and PCM, EOF, release, cancellation and unsupported output. | Real vendor codec behavior, A/V sync, or later cutscenes. |
| Compiler queue and cache | An unexpected worker failure is reported with the failing unit and exit code; active siblings are reaped, queued work does not start, and cache failure paths stay covered. | Force-stop recovery across Android process restarts. |
| Android link and ELF | A clean ARM64 split host must link Media NDK, include the movie bridge and have 16 KiB-aligned load segments. | Android installation and gameplay. |

## Catch the next unexpected failure

For each new issue, reduce it to the smallest synthetic case and keep both a
success case and a failure case. Record the first failing stage, input revision
and exact failure marker. Don't require every game to build in order to test
its failure mode.

Next useful gates are interrupted build/cache recovery, app startup without valid
folder grants or network, and graphics counters that fail a controlled scene
when it silently falls back to software. Add them at the lowest layer that can
detect the issue. Keep one final hardware pass for actual codec and driver
output, game controls, and save behavior; don't label host-only evidence as
playability.
