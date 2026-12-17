# v0.15 PC diagnostics and update review

This is a source follow-up to the [December 16 review archive](2026-12-16/README.md), not a device test or a release. The earlier [recovery follow-up](2026-12-17-recovery-followup.md) still tracks the separate patch, cache, and queue checks.

| Review item | Addressed in source | Still to verify |
| --- | --- | --- |
| Baseline #10: an offline update check used up the one-day interval | Foreground update cadence now tracks attempts separately from successful feed reads. A failure can be retried after a 30-minute cooldown when the library returns to the foreground; success retains the 24-hour interval. Automatic checks stay opt-in. Manual checks, install confirmation, package identity, and verification are unchanged. | Host schedule tests cover failure, success, clock rollback, and an upgrade from preferences that contain an attempt only. Verify on Android with network disconnected then restored. No new background scheduler. |
| Observability review: compatibility drafts need better context | The preview adds an app version distinct from game revision and an explicit user-selected Build, Launch, or Unknown phase for failed reports. Existing result labels still work in the community browser. The app does not read logs for this draft, attach files, or post on its own. | Host summary tests cover the accepted field shape and unknowns. Verify Android preview, Cancel, Share, and GitHub draft UI without submitting a test report. |
| Baseline #7: missing low-FPS measurements looked like zero | The legacy HUD CSV keeps its column names, but 1% and 0.1% lows are blank until their respective windows have enough samples. This fixes missing-value reporting only. | Synthetic tests cover threshold boundaries and formatting. Long active stall accounting and lifecycle gaps still need separate work. Use chronological guest timestamps for guest analysis; do not use them as display presentation evidence. |

The [library-artwork follow-up](2026-12-17-library-artwork-followup.md) measures embedded icon work in a PC model. Full Android library and provider measurements are still open. The production-signed upgrade remains parked.
