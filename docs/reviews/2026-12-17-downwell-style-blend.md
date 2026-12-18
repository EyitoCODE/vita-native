# Downwell: Style Select text is painted as boxes

## Reproduction and scope

RP6, Downwell (US, `PCSE00873`), linked read-only Vita3K source. Vita3K displays the same Style Select screen legibly. Vita Native showed white rectangles plus a red shadow instead of menu glyphs. No font or firmware replacement is necessary for this case.

The failing draw was reproduced from a real RP6 frame. Its RGBA atlas contains valid glyph coverage (26 opaque and 23 transparent texels in the first 7×7 S). The draw enables alpha ADD and specifies SRC_ALPHA and ONE_MINUS_SRC_ALPHA for both channels, but sets the RGB operation to NONE. The pinned runtime treated RGB NONE as passthrough (ONE/ZERO) even here, so the RGB of the entire texture rectangle reached the framebuffer.

[Vita3K's Vulkan blend setup](https://github.com/Vita3K/Vita3K/blob/master/vita3k/renderer/src/vulkan/creation.cpp#L255-L292) retains the RGB factors when alpha blending is enabled and [maps NONE to ADD in that state](https://github.com/Vita3K/Vita3K/blob/master/vita3k/renderer/src/vulkan/gxm_to_vulkan.cpp#L62-L108). The [God of War Android port](https://github.com/luisxl15/GOD-OF-WAR-HD-COLLECTION-ANDROID-PORT/blob/301e251cb6c5bf17d2bc64b304e90c7a90e39e12/runtime/vitart/gxm_vk.cpp#L978-L995) also sets RGB and alpha state separately; no direct fix for Downwell was found there. [Soul Sacrifice Delta](https://github.com/vita-recomps/ss-delta/blob/main/docs/decisions.md) uses actual guest font modules, not an alternative that accounts for the visible atlas and rectangles in this trace.

## Change and regression boundary

Change only the matching US title, exact vertex and fragment shader fingerprints and sizes, full RGBA mask, and exact captured blend state. Apply the correction before either graphics backend; keep the original alpha factors. Do not make a global change: other draws, including the pinned renderer's Unit 13 SSAO handling, have different expectations. Do not claim other Downwell releases or unrelated glyph problems are fixed.

Two host regression tests exercise the match and nonmatches. A controlled one-byte replay of the captured draw recovered the white S and its red shadow (1,286 changed pixels for the whole draw). The raw graphics capture and derived capture are private test artifacts and are not shipped.

## Verification

The patched PC renderer, replaying the unmodified capture as PCSE00873, exactly matched the one-byte corrected reference. Replaying those identical bytes as a different title exactly matched the original output, including the original boxes.

Rebuilt the ARM64 runtime, checked the prior exported symbols remain available, and installed an aligned, same-debug-signer APK over the isolated RP6 QA app. It cold-launched the existing Downwell guest without a game rebuild. Its Style Select screen rendered “STYLE SELECT,” “USUAL STYLE,” “standard,” and “select” as readable text, with the red shadow intact. The regular app APK hash was unchanged. This is not a full game or broader compatibility pass.
