# `vita-native` (`develop-v0.15.0`) — Accessibility, Visual Ergonomics & Inclusive HUD Review

This fifteenth installment completes the final remaining domain across `vita-native`: **Android accessibility compliance (TalkBack, Switch Access, dynamic font scaling)**, **visual contrast & color-blind safe status indicators (`BrandColors.java`, `GameHud.java`)**, **ergonomic touch-target sizing on compact screens**, and **inclusive audio/visual feedback**.

## 1. Screen-Reader & Switch Access Semantics (`LibraryActivity.java`, `AndroidBuildActivity.java`)

### 1.1 Meaningful `contentDescription` & State Announcements (`LibraryGrid.java`, `AndroidBuildActivity.java`)

* **Current Behavior**: `LibraryActivity.java` (\~248 KB) and `AndroidBuildActivity.java` (\~52.7 KB) construct rich custom views programmatically—including game cover tiles (`CustomCovers.java`), build progress indicators, pause/resume icons (`vn_build_pause.xml`, `vn_build_resume.xml`), and status pills. Programmatically built `ImageView` and `LinearLayout` cards frequently omit `contentDescription` or accessibility state roles, causing Android TalkBack and Switch Access to announce *"Unlabeled button"* or skip game cards entirely.

* **Improvements**:

  * **Rich Composite Card Descriptions in `LibraryGrid.java`**: Set `importantForAccessibility="yes"` on each game card root container and synthesize a concise spoken label combining title, build status, and playtime—for example: *"Gravity Rush, Built and Ready, 12 hours played, Double-tap to play or hold for options"*.

  * **Dynamic Accessibility Labels on Toggle Drawables**: Whenever `AndroidBuildActivity` swaps `vn_build_pause.xml` and `vn_build_resume.xml`, update `View.setContentDescription(...)` dynamically between `R.string.cd_pause_build` and `R.string.cd_resume_build`, and emit `announceForAccessibility()` on major build stage transitions (*"Stage 2 of 4: Compiling native ARM64 library"*).

### 1.2 Live-Region Throttling for Rapid Telemetry (`GameHud.java`, `AndroidBuildActivity.java`)

* **Improvement**:

  * Ensure high-frequency updating `TextView` elements (such as live FPS counters in `GameHud.java` or elapsed build timers in `AndroidBuildActivity.java`) do **not** use `ACCESSIBILITY_LIVE_REGION_POLITE`, which otherwise floods TalkBack's speech queue every second. Reserve live regions strictly for discrete alerts (e.g., thermal throttling warnings, trophy unlocks, or build completion/failure).

## 2. Dynamic Font Scaling, Layout Overflow & Touch-Target Ergonomics (`styles.xml`, `LibrarySettings.java`)

### 2.1 Resilience at $150\%–200\%$ System Font Scale (`sp` vs. `dp`)

* **Current Behavior**: Users with low vision frequently configure Android system font scaling to $130\%–200\%$. Fixed-height containers or single-line un-ellipsized horizontal rows in `LibrarySettings.java` (\~46.8 KB) and `GameDetailSheet` can clip text or push action buttons off-screen.

* **Improvements**:

  * **Adaptive Vertical Stacking at Large Font Scales**: Inspect `Configuration.fontScale` in `LibraryActivity` and `AndroidBuildActivity`; when `fontScale >= 1.3f`, automatically switch horizontal badge/button rows (`LinearLayout.HORIZONTAL`) to `VERTICAL` wrapping layouts and replace fixed `dp` heights with `wrap_content` + `minHeight="48dp"`.

  * **Minimum $48\text{ dp} \times 48\text{ dp}$ Touch Targets**: Audit all interactive icons (settings gear, trophy filter chips, `GameHud` quick-toggle buttons, and `SetupGuide` links) to guarantee a minimum $48\text{ dp} \times 48\text{ dp}$ touch hit-box via `TouchDelegate` or padding, preventing mis-taps on compact $5\text{–}6\text{ inch}$ handheld displays.

## 3. Color-Blind Safe Visual Hierarchy & Contrast (`BrandColors.java`, `GameHud.java`)

### 3.1 Dual-Encoded Status Indicators (`BrandColors.java`, `TrophyCatalog.java`)

* **Current Behavior**: Status badges (e.g., *Built / Ready* vs. *Needs Build* vs. *Incompatible / Error*, and thermal status pills in `CpuTemperature.java`) often rely primarily on green/amber/red color differentiation (`BrandColors.java` \~629 bytes).

* **Improvements**:

  * **WCAG AA Contrast Audit ($4.5:1$ Minimum)**: Verify all foreground text against card and dialog backgrounds (`dialog_background.xml`) across both standard dark and OLED pure-black themes, ensuring muted secondary metadata (region codes, `app_ver`, file sizes) meets at least $4.5:1$ contrast even under outdoor sunlight on handheld screens.

  * **Icon + Shape Pairing Alongside Color**: Pair every color-coded status badge with a distinct vector icon (checkmark for Built, wrench/gear for Needs Build, warning triangle for Preflight Error, snowflake/flame for Thermal State) so deuteranopia/protanopia users can distinguish every library and HUD state at a glance.

## 4. Inclusive Audio-Visual & Haptic Feedback (`AchievementChime.java`, `GameHud.java`)

### 4.1 Visual Sound Cues & Haptic Confirmation (`AchievementSoundSettings.java`)

* **New Features**:

  * **Visual Flash / Banner Option for Deaf & Hard-of-Hearing Players**: In `AchievementSoundSettings.java` (\~7.5 KB) and `GameHud.java`, offer an optional **"Visual Trophy & Alert Pulse"** toggle that renders a high-contrast border flash and persistent corner badge when a trophy unlocks (`AchievementChime.java`) or a background build finishes—ensuring muted or deaf players never miss feedback.

  * **Configurable UI & Virtual Button Haptics (`GamePreferences.java`)**: Add a haptic intensity slider (`Off`, `Light`, `Medium`, `Strong`) using Android `VibrationEffect.EFFECT_CLICK` / `EFFECT_HEAVY_CLICK` for virtual touchscreen controls (`vitanative_touch_input.h`) and build completion events, improving blind-touch accuracy during fast-paced Vita action games.
