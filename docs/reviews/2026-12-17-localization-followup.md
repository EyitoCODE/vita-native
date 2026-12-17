# December 17 review follow-up: German build and patch messages

This addresses the five missing German build resources in [baseline finding 11](2026-12-16/vita-015-review.md), plus selected patched-launch and patch-plan repair messages.

- Build pause, resume, pause failure, CPU temperature and unavailable CPU temperature now have German strings. The CPU format keeps the same numeric precision and does not change sensor handling.
- Patched launch now looks up its fixed verification status, retry and startup messages as localized resources. Patch-plan repair has translated confirmation text and proper singular and plural forms for unreadable or changed files. The original patch selection, file recovery, and launch behavior are unchanged.
- Source CI's existing Python discovery now checks that the default and German XML resources have matching keys, argument positions and conversion types, including quantity-specific formats. The PC host runner also compiles and links the Android resources and compiles the app Java code against API 35.

This is not a full German translation. File-specific lower-level errors and unrelated inline English still need work. Device rendering, per-app locale switching, long text and controller focus have not been verified. No APK was installed or released.
