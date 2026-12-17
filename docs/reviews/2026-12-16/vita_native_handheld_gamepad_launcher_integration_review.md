# `vita-native` (`develop-v0.15.0`) — Handheld Ergonomics, Gamepad-First Navigation & Launcher Integration Review

This twelfth installment focuses on **physical handheld & controller-first user experience**: D-pad navigation across setup and library views (`SetupGuide.java`, `LibraryActivity.java`, `docs/library-controls.md`), **retro-handheld frontend launcher integration** (ES-DE, Daijisho, Beacon, Pegasus), **DualSense & USB/Bluetooth controller hot-plugging (`DualSenseProbe.java`)**, and **virtual input ergonomics (`touch_input.py`, `vitanative_touch_input.h`)**.

## 1. Controller-First Navigation & D-Pad Focus Architecture (`docs/library-controls.md`, `LibraryActivity.java`)

### 1.1 Unbroken Focus Chains Across Setup & Modals (`SetupGuide.java`, `LibraryGrid.java`)

* **Current Behavior**: Dedicated Android gaming handhelds (AYN Odin 2, Retroid Pocket 4/5, Razer Edge, Logitech G Cloud) rely primarily on physical D-pads and face buttons rather than touchscreens. In large programmatically constructed layouts (`LibraryActivity.java` \~248 KB, `AndroidBuildActivity.java` \~52.7 KB), focus traps frequently occur inside scrollable `RecyclerView`/`GridView` containers, custom dialogs (`dialog_background.xml`), and bottom sheets.

* **Optimizations & Improvements**:

  * **Explicit Focus Ring Drawables & `defaultFocusHighlightEnabled`**: Ensure every interactive card in `LibraryGrid.java` (\~1.3 KB) and every button/switch in `LibrarySettings.java` (\~46.8 KB) has `android:focusable="true"` and a high-contrast `StateListDrawable` border (`state_focused="true"` using `BrandColors.java`), so players never lose track of cursor position when navigating with a D-pad or analog stick.

  * **Shoulder-Button (`L1`/`R1`) Tab & Filter Cycling**: Bind `KeyEvent.KEYCODE_BUTTON_L1` and `KeyEvent.KEYCODE_BUTTON_R1` inside `LibraryActivity` to cycle cleanly between library filter tabs (*All Games*, *Built & Ready*, *Needs Build*, *Favorites*) and settings categories, mirroring native PS Vita / PlayStation console UI conventions.

  * **Automatic Focus Restoration on Dialog Dismiss**: Store the previously focused `View` (or `title_id` grid position) before opening `GameDetailSheet` or `BuildPreflight` dialogs and restore focus explicitly in `OnDismissListener` so dismissing a modal never resets D-pad focus back to the top-left toolbar button.

### 1.2 In-Game Quick Menu Chord (`GameHud.java`, `PatchPlayActivity.java`)

* **Improvement**:

  * Support a configurable hardware button chord (e.g., `L3 + R3` or `PS / Guide Button` + `Start`) in `PatchPlayActivity.java` (\~4.8 KB) to toggle the `GameHud.java` (\~15.8 KB) pause/quick-settings overlay without requiring a screen tap—essential when docked to a TV or playing on a handheld with a recessed touchscreen.

## 2. Retro-Handheld Frontend Launcher & Intent Integration (`OnlineLaunch.java`, `PatchLaunchRoute.java`)

### 2.1 Direct-Boot `ACTION_VIEW` / Intent URI Scheme for Frontends

* **Current Behavior**: `PatchLaunchRoute.java` (\~6.7 KB), `PatchLaunchSpec.java` (\~5.1 KB), `PatchLaunchTicket.java` (\~1.0 KB), and `OnlineLaunch.java` (\~1.1 KB) structure how game sessions are launched. Popular Android frontends (EmulationStation Desktop Edition / ES-DE, Daijisho, Beacon, Reset Collection) launch emulators via explicit Android `Intent` extras or `file://` / `content://` URIs.

* **New Features**:

  * **Standardized External Launch Intent Contract**: Expose an exported `<intent-filter>` on `PatchPlayActivity` (or a lightweight `ExternalLaunchRouterActivity` trampoline) accepting:

    * `ACTION_VIEW` with a `vitanative://launch/<TITLE_ID>` URI or a direct `.vpk` / `eboot.bin` / `param.sfo` URI.

    * String extra `org.vita3k.emulator.TITLE_ID` / `dev.vitanative.TITLE_ID` for drop-in compatibility with existing ES-DE and Daijisho Vita launcher configs.

  * **Auto-Trigger Build Flow on Unbuilt External Launch**: If an external frontend launches a valid `TITLE_ID` that is indexed in `LibraryFiles` but not yet compiled (`libguest.so` missing), route directly into `AndroidBuildActivity` with an `auto_launch_after_build = true` flag so the game compiles and boots seamlessly with zero extra user prompts.

## 3. DualSense, Controller Hot-Plug & Mapping Resilience (`DualSenseProbe.java`, `DualSenseSignals.java`)

### 3.1 Controller Disconnect/Reconnect & Multi-Pad Slot Assignment (`DualSenseProbe.java`)

* **Current Behavior**: `DualSenseProbe.java` (\~6.7 KB) and `DualSenseSignals.java` (\~1.1 KB) probe Sony DualSense controller features (`docs/dualsense-touchpad-qa.md`), while SDL3 handles low-level controller input in the native runtime.

* **Optimizations & Improvements**:

  * **`InputManager.InputDeviceListener` Hot-Plug & Auto-Pause**: Register an `InputDeviceListener` in `PatchPlayActivity.java`. If the active primary Bluetooth controller disconnects mid-gameplay (low battery or sleep timeout), automatically pause the Vita game session (`docs/game-session-pause.md`) and display a *"Controller Disconnected — Reconnect or Tap to Continue"* banner so the player doesn't lose progress in action games.

  * **DualSense Touchpad Click & Two-Finger Zone Mapping**: On DualSense controllers, map left-half vs. right-half touchpad clicks (`docs/dualsense-touchpad-qa.md`) to configurable Vita Front Touch vs. Rear Touchpad zones, and add a deadzone/sensitivity slider for DualSense gyro aiming (`HudSensors.java`) in `GamePreferences.java`.

  * **Handheld Built-In Controller vs. External Docked Pad Priority**: When a handheld is docked to a TV and an external DualSense/Xbox controller connects, prioritize the external controller as Port 1 (`SceCtrl` port 0) so the user isn't forced to walk over to the docked handheld to press buttons.

## 4. Touchscreen Virtual Controls & Ergonomic Overlays (`touch_input.py`, `vitanative_touch_input.h`)

### 4.1 Context-Aware Virtual Overlay Auto-Hide & Opacity Profiles (`GameHud.java`)

* **Current Behavior**: `tools/android/touch_input.py` (\~4.8 KB) and `tools/android/vitanative_touch_input.h` (\~738 bytes) route Android touch events into the Vita touch subsystem.

* **New Features**:

  * **Auto-Hide Virtual Controls When Physical Gamepad Detected**: Automatically fade out on-screen virtual buttons in `GameHud.java` whenever a physical `InputDevice` with `SOURCE_GAMEPAD` / `SOURCE_JOYSTICK` sends an input event, and fade them back in on screen touch (with an override lock in `GamePreferences` for games like *Gravity Rush* or *Tearaway* where players want hybrid physical buttons + touch gestures).

  * **Rear Touchpad Toggle Pill & Edge-Swipe Gesture**: Because the PS Vita had a physical rear capacitive touchpad (`SCE_TOUCH_PORT_BACK`), provide a compact floating toggle pill in `GameHud` that switches screen touches between **Front Touch** and **Rear Touch** (or dedicates the upper-left/upper-right screen corners to Rear Touch L2/R2) with subtle visual ripple feedback.
