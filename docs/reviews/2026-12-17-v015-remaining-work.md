# v0.15 remaining work after the PC review pass

The [consolidated engineering backlog](2026-12-16/vita-015-review.md#engineering-backlog) contains 31 workstreams, not 31 release blockers. Some combine several distinct ideas. This is a prioritization of the current local v0.15 code, not a change in release scope or approval.

## Practical PC follow-ups (complete)

1. **Storage (PC work complete):** [advisory staging and recovery estimates](2026-12-17-build-storage-followup.md) identify known overlap and unknown final sizes without changing installs or relocation.
2. **Library (PC work complete):** the [Region filter and edition labels](2026-12-17-region-filter-followup.md) leave titles, saves, and installed versions separate.
3. **Controllers (PC work complete):** [conflict previews and the capability readout](2026-12-17-controller-mapping-followup.md) are in place. Actual touchpad and reconnect behavior remains device work.
4. **Distribution (PC work complete):** the [release handoff and recovery runbook](../release-recovery.md) separates freezing, verification, publication, and recovery without uninstalling. Signing and upload are not authorized by these notes.
5. **App structure (PC work complete):** [library row selection](2026-12-17-library-selection-followup.md) now has regression coverage independent of activity navigation. No additional PC review work is on this shortlist.

## Isolated smoke and signed RP6 recovery completed

The [Tab S9 QA smoke](2026-12-17-isolated-v015-android-smoke.md) covered setup, region filtering, save export/re-import, controller-preview cancellation using an injected input, and exact cold/warm launcher links. It used only the separately signed test package.

Thirteen workstreams now have substantial local code or a PC-verified slice: saves, updates, patch UX, build diagnostics, settings, runtime templates, runtime integration, diagnostics, caches, trophies, frontends, accessibility, and compatibility. This does not mean every suggestion in those rows is done. Group the affected checks on one candidate when approved, following [the test handoff](../../TESTING.md). Include save/backup byte preservation, storage grants, game launch and patch separation, controller/focus/TalkBack, and the signed upgrade on a spare device. The [signed RP6 recovery test](2026-12-17-rp6-signed-upgrade.md) verified that correcting the stock module name restored Muramasa Play with saves and settings preserved. Direct v0.14.0 upgrade to the exact corrected APK, the live updater, and skipped gameplay checks remain unverified.

## Thirteen longer-term workstreams

Compiler dependency layout, worker calibration, ARM64 differential testing, dispatch optimization, shaders, Vulkan, texture memory, frame generation, broader HUD work, audio timing, settings portability, save sync, and save-state/local multiplayer research. Prioritize using measured results and do not make these automatic v0.15 release requirements.
