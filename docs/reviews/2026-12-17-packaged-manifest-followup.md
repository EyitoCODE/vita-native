# December 17 review follow-up: generated APK manifest

This addresses the generated Android integration contract in the [v0.15 engineering backlog](2026-12-16/vita-015-review.md#engineering-backlog). The earlier wiring check inspected generated source. APK assembly now also checks the binary manifest that will ship, before DEX packaging or signing. After Java compilation it checks that all declared component classes actually compiled.

The builder's patch dispatcher and patched game must both use the same private patch process; stock game and setup must use the separate game process. The expected library launcher, update provider, build task, and data-sync service keep their existing roles. The check rejects extra components, unexpected intent filters on private components, variant/package mismatches, and missing builder permissions. Launcher-only and hosted non-builder variants have their own smaller component sets. No permissions, process names, activity flags, or runtime arguments were changed.

Synthetic PC tests cover package isolation, a release-shaped manifest, launcher-only and hosted variants, missing activities, incorrect process names, exported state, provider authority, service type, and missing permissions. The existing pinned exporter/SDL wiring check also checks the generated one-use handoff and early exit before SDL loads. These checks do not verify Android process creation, a real game launch, or a signed in-place upgrade. The latter remains parked.

The full PC source suite passed (33 Java suites; 60 Python passed, three platform skips). Both the isolated hosted builder and launcher-only debug APKs passed the new packaging gate and signature verification. The builder also passed the 16 KiB alignment check. Neither APK was installed.
