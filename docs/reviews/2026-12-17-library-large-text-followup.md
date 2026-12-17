# Larger system text in the library

At 130% Android font size and above, the library switches from packed filters and the fixed-height cover grid or rail to a single scrollable column. Filters and key actions can wrap and grow. Cards can grow with their title and status. The selected game controls move into the same scroller rather than taking up a fixed part of the display on a short landscape device. Tapping a card scrolls to its selected game action. Up from the primary action can reach Game settings before returning to the selected card. Standard text retains the existing layouts.

The cutoff chooses a layout; it is not used to multiply text pixels. Android still applies its own [system font scaling](https://developer.android.com/about/versions/14/features#non-linear-font-scaling). This does not redesign the setup wizard, runtime HUD, Settings, or build screen.

PC fixtures cover normal and larger font layout selection in portrait and landscape and existing D-pad grid routing. Visual clipping, navigation at the stacked footer, TalkBack, configuration recreation and real 200% font rendering remain to be checked on Android.
