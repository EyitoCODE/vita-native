# December 17 review follow-up: settings source labels

This addresses the effective-settings visibility item in the [v0.15 engineering backlog](2026-12-16/vita-015-review.md#engineering-backlog). Supported runtime and launcher choices now show the selected or inherited value alongside its source. The game screen distinguishes a saved game override from a profile choice or app default, even when both values happen to be the same. The generic choice, numeric, audio, resolution, frame-generation and driver pickers say **Use profile default** where that action removes the same existing game override.

Frame-rate selection remains title-specific and does not inherit a profile value. A setting that is not offered by the current title falls back in the readout to the game's own FPS. The frame-generation row still identifies a saved engine that is unavailable; a source label does not guarantee what hardware can actually run. Dimensions can show a mixed source when only part of a legacy pair was set. Source labels are available in English and German.

The change does not modify stored values, profile reset behavior, or launch settings. PC fixtures exercise default, inherited, explicit, per-title-only and mixed-source classification; Android focus, text layout and launch behavior remain unverified. Reset preview and undo remain outside this pass.
