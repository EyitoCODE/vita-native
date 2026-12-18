# Finish the library tile and toolbar follow-up

The earlier redesign shipped in the RP6 preview, but the click path still selected a card and moved focus to a Play/Build footer. The footer was still present, the Column layout was still selectable, and the toolbar order differed from the requested order.

- Tap invokes the existing launch/build route for the exact game. No ready game needs a second tap. A yellow-check game opens Build setup, not an automatic build. Long press and controller Y/Menu open per-game settings where supported; accessibility actions keep their labels.
- Remove the bottom selected title, Settings and Play/Build bar. D-pad focus stays on the last row at the bottom. Retire Column; existing Column selections fall back to Grid without touching user data.
- Toolbar: Settings, Add/Build, Filter and sort, Search, View, Navigation. Keep Continue with the last game's artwork, title/brand, game status marks, and sort and search options from the previous redesign.

**Verified on the isolated RP6 test app:** the library shows the new toolbar and no footer; the view picker lists Grid, Row, Compact, Carousel and Covers only. Long-press opened Downwell’s Game settings, and a single tap after returning launched Downwell directly. A yellow-check title opened Build setup, and Back returned to the library. Both Java library/layout host suites passed. The regular APK was unchanged. No phone-portrait or physical-controller pass in this change.
