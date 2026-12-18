# Pre-APK checks

Run these gates on Linux or WSL before packaging the app. They need no PS Vita
games, firmware, saves, keys, emulator data, Android package, or connected device.
The native source comes from the pinned revision in your local nativ-SP Git
checkout. The runner never fetches, pushes, assembles an APK, or calls ADB.

Prerequisites: Git, tar, a C compiler, Python with the pinned exporter's
`requirements.txt` (Capstone and PyCryptodome), and the matching Android
toolchain for the full run. For a clean setup, create a Python virtual
environment, extract `requirements.txt` with `git -C /path/to/nativ-sp show
93bf3631a779ec239e2b83d6b92bc3b54a9053b6:requirements.txt`, install those
pins in that environment, and run the checks with its Python. The runner
checks versions/imports and invokes the SPIR-V validator before rewriting or
compiling anything. The validator can come from the toolchain or local PATH.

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

## Check the next hardware capture for silent fallback

For a private QA run with a Vulkan backend, enable RECOMP_GPU_STATS=1, warm
the scene, and export a single session log. Disable the diagnostics after
collecting evidence; the counters are not a production benchmark. Start and
end are the frame numbers of the chosen scene after warmup.

~~~sh
python3 -B tools/check_gpu_fallback.py session.log --start 120 --end 239 --min-frames 60 \
  --require-complete-window
~~~

The checker needs frames with actual GPU work, rejects duplicated or reversed
frame numbers, and with the complete-window option also rejects absent or
truncated frame ranges. It fails by default on software draws, asynchronous skipped
draws, or a structured-branch rejection anywhere in the capture. It reports
counts rather than logging the contents of the user's session. A pass is not
a visual comparison, frame-time test, or a general playability claim.

The host BuildQueueRecoveryTest also kills a separate Java writer with an
incomplete queue record. It verifies both a fresh store and a previously
committed queue hint, and checks that the next safe write succeeds. The
recovered record is only a review hint, not an automatic restart. Android
force-stop behavior still needs an on-device test.

## Catch the next unexpected failure

For each new issue, reduce it to the smallest synthetic case and keep both a
success case and a failure case. Record the first failing stage, input revision
and exact failure marker. Don't require every game to build in order to test
its failure mode.

Next useful gates are Android force-stop during job publication, app startup
without valid folder grants or network, and a controlled GPU capture on the
target hardware. Add them at the lowest layer that can
detect the issue. Keep one final hardware pass for actual codec and driver
output, game controls, and save behavior; don't label host-only evidence as
playability.

The broader `tools/host_checks.py` Java suite also interrupts the real
game-update install sequence after each journal step. It checks repeated
recovery of synthetic internal and linked external game trees, with and
without a previous compiled module. Tests also interrupt recovery itself
during both rollback and committed-update cleanup, then recover again.
The save in each fixture must remain
unchanged. This does not test Android force-stop behavior or physical SD
card removal.

Update-cache host checks use synthetic bytes to cover a failed APK move,
failed persistence of the update pointer, successful replacement, and retry
of the same digest. These verify file order and that the previous update is
retained on failure. They do not exercise Android preference persistence,
the system installer, or the live release feed.
