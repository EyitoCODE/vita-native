# December 17 review follow-up: opt-in compatibility context

This addresses the compatibility-report evidence portion of the [v0.15 review backlog](2026-12-16/vita-015-review.md#engineering-backlog) and the older main-branch request for clearer runtime and graphics context.

The base compatibility draft is unchanged. For a hosted game, the preview can optionally include the stock SFO version and prepared game app version, a short hash of the app's packaged native runtime when available, the configured GPU driver (system or custom with the stored ZIP hash prefix), the configured render scale, and the requested guest FPS. The checkbox is off by default. Context is read only when requested, visible before sharing, and removed from the draft when unchecked. No raw logs, ZIPs, filenames, paths, URIs, profile identifiers, or unique device identifiers are added. Neither button submits a report on its own.

These fields describe the currently configured stock game, not settings observed during a test or an assertion about which GPU driver loaded. In-progress game updates do not produce prepared stock metadata. Unknown fields stay unknown. The report does not add performance samples, their age, or sample counts. The original result and failure-phase lines remain unchanged for the community browser.

PC fixtures cover opt-in/out text, safe formatting, fixed result fields, and missing or malformed technical input. Android dialog, share sheet, and GitHub draft handling remain to be checked without posting.
