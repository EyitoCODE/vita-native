# Exit to Library removes the stale game card

Normal hosted games use a dedicated Android task so players can resume a paused game from Recents. After a deliberate Exit to Library, that task no longer serves a purpose. The exit path brings up the library after the existing renderer handshake and removes only the exact current task if its base component is the hosted game or setup activity. An unrecognized or shared task uses ordinary finish, so the library task is not removed. Backgrounding and the existing restart handoff are unchanged.

**Verified on RP6 with Downwell in the isolated test app:** Home retained the same game card and live game process. The card reopened the exact same paused activity. Confirming Exit to Library left the library active, removed the dedicated game task from Recents, and ended the game process. Only the QA library card remained. Four host source-rewrite tests passed; the regular app APK hash was unchanged.
