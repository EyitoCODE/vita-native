# Quick Settings: explicit Save and responsive text

The Project Nativ drawer keeps its existing style. On wider screens it uses slightly larger type; on narrow screens the labels stack above their controls, long text wraps, and tabs and choice rows reflow. The original desktop menu and isolated-patch settings dialog are unchanged.

The bottom-left Save button includes a drawn disk icon and appears when the player has pending changes. Native controls can preview changes in the current session without writing them to the game preferences. Save persists them, updates the existing HUD when its mode changed, and offers Restart now / Restart later after a saved language change. Ordinary background preference writes do not commit a pending preview. An unsuccessful save leaves the pending change available to retry.

Host verification exercised four viewport widths (320, 560, 800 and 1280) and confirmed Save-only persistence even after a failed write and a separate background write. The native runtime and same-signer Android test APK compiled. On the RP6 Downwell test app, the clean screen had no Save button; changing volume revealed it, and the setting persisted only after tapping it. The same check passed for the FPS overlay and game language. The language prompt opened only after Save. Volume, overlay and language were restored to their starting values.
