"""Add launcher-driven controls, driver import, and the game sidebar to nativ-SP."""
import argparse
from pathlib import Path
import subprocess
import sys


# This Java is inserted into the exporter activity in both standalone and hosted builds.
SIDEBAR = r'''
    private int vitaEdge;
    private float vitaEdgeX, vitaEdgeY;
    private boolean vitaPanel, vitaSwipeConsumed;
    private boolean vitaQuickStateAvailable = true;
    private boolean vitaSessionHeld, vitaHoldBridgeAvailable = true, vitaResumeKeyDown;
    private android.widget.FrameLayout vitaResumeOverlay;
    private native void vitaSetSessionHold(boolean hold);

    // Standalone exports keep their original lifecycle until they opt in to this hosted feature.
    protected boolean vitaHostedPauseEnabled() { return false; }
    protected void vitaPauseChanged(boolean held) {}
    protected boolean vitaSessionHolding() { return vitaSessionHeld; }

    protected void vitaPrimePauseBridge() {
        if (!vitaHostedPauseEnabled()) return;
        try { vitaSetSessionHold(false); }  // A newly loaded session does not inherit a previous hold.
        catch (UnsatisfiedLinkError olderRuntime) { vitaHoldBridgeAvailable = false; }
    }

    protected void vitaHoldGame(boolean hold) {
        if (!vitaHostedPauseEnabled() || !vitaHoldBridgeAvailable || vitaSessionHeld == hold
                || isFinishing() || isDestroyed()) return;
        try { vitaSetSessionHold(hold); }
        catch (UnsatisfiedLinkError olderRuntime) {
            vitaHoldBridgeAvailable = false;
            if (hold && hasWindowFocus() && !vitaPanel) {
                android.widget.Toast.makeText(this, "Pause needs an updated game runtime.",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
            return;
        }
        vitaSessionHeld = hold;
        vitaResumeKeyDown = false;
        vitaPauseChanged(hold);
        if (!hold) {
            if (vitaResumeOverlay != null) {
                android.view.ViewParent owner = vitaResumeOverlay.getParent();
                if (owner instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) owner).removeView(vitaResumeOverlay);
                }
                vitaResumeOverlay = null;
            }
            return;
        }
        vitaEdge = 0;
        vitaSwipeConsumed = false;
        android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        overlay.setBackgroundColor(0x70000000);
        overlay.setClickable(true);  // Do not send taps outside Resume to the game.
        int side = Math.round(88 * getResources().getDisplayMetrics().density);
        android.widget.Button resume = new android.widget.Button(this);
        resume.setText("\u25B6");
        resume.setTextSize(32);
        resume.setContentDescription("Resume game");
        resume.setOnClickListener(view -> vitaHoldGame(false));
        android.widget.FrameLayout.LayoutParams center = new android.widget.FrameLayout.LayoutParams(
                side, side, android.view.Gravity.CENTER);
        overlay.addView(resume, center);
        vitaResumeOverlay = overlay;
        addContentView(overlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        resume.requestFocus();
    }

    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (vitaSessionHeld) return true;
        return super.dispatchGenericMotionEvent(event);
    }
    private native boolean vitaQuickSettingsOpen();

    private boolean vitaQuickOpen() {
        if (!vitaQuickStateAvailable) return false;
        try { return vitaQuickSettingsOpen(); }
        catch (UnsatisfiedLinkError olderBuild) { vitaQuickStateAvailable = false; return false; }
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (vitaSessionHeld) return super.dispatchTouchEvent(event);
        int action = event.getActionMasked();
        float edge = 24 * getResources().getDisplayMetrics().density;
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            vitaSwipeConsumed = false;
            vitaEdgeX = event.getX();
            vitaEdgeY = event.getY();
            int width = getWindow().getDecorView().getWidth();
            vitaEdge = vitaQuickOpen() || vitaOverlayTouch(event) ? 0 : vitaEdgeX < edge ? 1 : vitaEdgeX > width - edge ? -1 : 0;
        }
        if (vitaSwipeConsumed) return true;
        if (action == android.view.MotionEvent.ACTION_POINTER_DOWN) vitaEdge = 0;
        if (vitaEdge != 0 && action == android.view.MotionEvent.ACTION_MOVE
                && (event.getX() - vitaEdgeX) * vitaEdge > edge * 3
                && Math.abs(event.getY() - vitaEdgeY) < edge * 3) {
            int side = vitaEdge;
            vitaEdge = 0;
            vitaSwipeConsumed = true;
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
            cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            if (side > 0) showVitaPanel();
            else vitaOpenQuickSettings();
            return true;
        }
        if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) vitaEdge = 0;
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int code = event.getKeyCode();
        if (vitaSessionHeld) {
            if (code == android.view.KeyEvent.KEYCODE_BUTTON_A || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_BUTTON_START) {
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    vitaResumeKeyDown = true;
                } else if (event.getAction() == android.view.KeyEvent.ACTION_UP && vitaResumeKeyDown) {
                    vitaHoldGame(false);
                }
                return true;
            }
            if (code == android.view.KeyEvent.KEYCODE_BACK || code == android.view.KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) showVitaPanel();
                return true;
            }
            if (code != android.view.KeyEvent.KEYCODE_VOLUME_UP && code != android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                    && code != android.view.KeyEvent.KEYCODE_VOLUME_MUTE) return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_BACK || code == android.view.KeyEvent.KEYCODE_BUTTON_MODE) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                boolean held = event.getEventTime() - event.getDownTime() >= 500;
                if (held || vitaQuickOpen()) vitaOpenQuickSettings();
                else showVitaPanel();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void vitaOpenQuickSettings() {
        vitaKey(android.view.KeyEvent.KEYCODE_F10);
    }

    private boolean vitaOverlayTouch(android.view.MotionEvent event) { return false; }

    private void vitaKey(int key) {
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
    }

    private void showVitaPanel() { showVitaPanel(false); }

    private void showVitaPanel(boolean diagnostics) {
        if (vitaPanel || isFinishing() || isDestroyed()) return;
        vitaPanel = true;
        android.app.Dialog panel = new android.app.Dialog(this);
        // Android dispatches onDismiss after the click. Open a sibling panel only
        // after that notification clears vitaPanel, or it will reject the request.
        int[] nextPanel = {0};
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(0xFF10254A);
        box.setAccessibilityPaneTitle(diagnostics ? "Capture & diagnostics" : "Quick menu");
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            box.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(
                        android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.systemBars());
                view.setPadding(pad + safe.left, pad + safe.top, pad + safe.right, pad + safe.bottom);
                return insets;
            });
        }
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText(diagnostics ? "Capture & diagnostics" : "Game session");
        title.setTextColor(0xFFE8F6FF);
        title.setTextSize(22);
        title.setAccessibilityHeading(true);
        box.addView(title);
        String game = android.system.Os.getenv("RECOMP_GAME_NAME");
        if (game == null || game.trim().isEmpty()) game = android.system.Os.getenv("RECOMP_TITLE");
        if (game != null && !game.trim().isEmpty()) {
            android.widget.TextView subtitle = new android.widget.TextView(this);
            subtitle.setText(game);
            subtitle.setTextColor(0xFFACC5E5);
            subtitle.setTextSize(14);
            subtitle.setPadding(0, pad / 4, 0, pad / 2);
            box.addView(subtitle);
        }
        String[] labels = {"Resume game", "Quick settings", "Toggle FPS overlay", "Capture frame", "Exit to library",
                "Pause game"};
        int[] actions = vitaHostedPauseEnabled() && vitaHoldBridgeAvailable && !vitaSessionHeld
                ? new int[]{0, 5, 1, 2, 3, 4} : vitaSessionHeld ? new int[]{0, 4} : new int[]{0, 1, 2, 3, 4};
        android.widget.LinearLayout menu = new android.widget.LinearLayout(this);
        menu.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.Button resume = null;
        for (int i = 0; i < actions.length; i++) {
            final int action = actions[i];
            android.widget.Button button = new android.widget.Button(this);
            button.setText(labels[action]);
            button.setAllCaps(false);
            button.setTextColor(0xFFE8F6FF);
            button.setTextSize(17);
            button.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            button.setPadding(pad, 0, pad, 0);
            if (i == 0) resume = button;
            android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
            for (int state = 0; state < 3; state++) {
                android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                shape.setCornerRadius(pad / 2f);
                shape.setColor(state == 2 ? 0xFF142C56
                        : 0xFF23548D);
                if (state == 0) shape.setStroke(2, 0xFF87E0FF);
                background.addState(state == 0 ? new int[]{android.R.attr.state_focused}
                        : state == 1 ? new int[]{android.R.attr.state_pressed} : new int[0], shape);
            }
            button.setBackground(background);
            button.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
            menu.addView(button, new android.widget.LinearLayout.LayoutParams(-1, -2));
            android.widget.LinearLayout.LayoutParams slot = (android.widget.LinearLayout.LayoutParams) button.getLayoutParams();
            slot.topMargin = pad / 2;
            button.setLayoutParams(slot);
            button.setOnClickListener(view -> {
                if (action == 11 || action == 12) {
                    nextPanel[0] = action;
                    panel.dismiss();
                    return;
                }
                panel.dismiss();
                if (action == 0 && vitaSessionHeld) vitaHoldGame(false);
                else if (action == 5) vitaHoldGame(true);
                else if (action == 1) vitaOpenQuickSettings();
                else if (action == 2) vitaKey(android.view.KeyEvent.KEYCODE_F1);
                else if (action == 3) vitaKey(android.view.KeyEvent.KEYCODE_F12);
                else if (action == 4) new android.app.AlertDialog.Builder(this)
                        .setTitle("Exit to library?")
                        .setMessage("Save your progress in the game before exiting.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Exit", (dialog, which) -> {
                            android.content.Intent library = getPackageManager()
                                    .getLaunchIntentForPackage("dev.vitanative.library");
                            if (library != null) startActivity(library);
                            finish();
                        }).show();
            });
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(menu, new android.widget.FrameLayout.LayoutParams(-1, -2));
        box.addView(scroll, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
        panel.setContentView(box);
        panel.setCanceledOnTouchOutside(true);
        android.view.View owner = getWindow().getDecorView();
        android.view.Window window = panel.getWindow();
        android.view.View.OnLayoutChangeListener resize = (view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (window != null && panel.isShowing() && r - l != oldR - oldL) vitaMenuWidth(window, r - l);
        };
        panel.setOnDismissListener(dialog -> {
            owner.removeOnLayoutChangeListener(resize);
            vitaPanel = false;
            if (nextPanel[0] != 0) showVitaPanel(nextPanel[0] == 11);
        });
        if (diagnostics) panel.setOnCancelListener(dialog -> nextPanel[0] = 12);
        panel.setOnKeyListener((dialog, key, event) -> {
            if (key == android.view.KeyEvent.KEYCODE_BUTTON_B || key == android.view.KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    if (diagnostics) nextPanel[0] = 12;
                    panel.dismiss();
                }
                return true;
            }
            android.view.View focus = panel.getCurrentFocus();
            if (key == android.view.KeyEvent.KEYCODE_BUTTON_A && focus instanceof android.widget.Button) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) focus.performClick();
                return true;
            }
            return false;
        });
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(android.view.Gravity.LEFT | android.view.Gravity.TOP);
            window.setDimAmount(0.30f);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                android.view.WindowManager.LayoutParams attrs = window.getAttributes();
                attrs.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                window.setAttributes(attrs);
            }
        }
        panel.show();
        if (window != null) {
            owner.addOnLayoutChangeListener(resize);
            vitaMenuWidth(window, owner.getWidth());
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController bars = window.getInsetsController();
                if (bars != null) {
                    bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(android.view.WindowInsets.Type.systemBars());
                }
                box.requestApplyInsets();
            }
        }
        if (resume != null) resume.requestFocus();
    }

    private void vitaMenuWidth(android.view.Window window, int availableWidth) {
        int width = availableWidth > 0 ? availableWidth : getResources().getDisplayMetrics().widthPixels;
        float density = getResources().getDisplayMetrics().density;
        int cap = Math.round(320 * density);
        int gutter = Math.min(Math.round(24 * density), width / 8);
        window.setLayout(Math.max(1, Math.min(cap, width - gutter)),
                android.view.ViewGroup.LayoutParams.MATCH_PARENT);
    }
'''

PREPARE_DRIVER = r'''
    private void vitaNativeStart() {
        if (busy || !installed()) return;
        Bundle options = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (options == null) return;
        String uri = options.getString("driver_uri", "");
        if (uri.isEmpty()) {
            play();
            return;
        }
        busy = true;
        playButton.setEnabled(false);
        text.setText("Preparing selected GPU driver…");
        new Thread(() -> {
            String failure = null;
            String id = null;
            try {
                android.content.SharedPreferences cache = getSharedPreferences("vita-native-verified-drivers", MODE_PRIVATE);
                String revision = options.getString("driver_revision", "");
                if (revision.isEmpty()) throw new java.io.IOException("Reimport the driver before using it.");
                String cacheKey = uri + "#" + revision;
                DriverStore.Driver driver = drivers.find(cache.getString(cacheKey, null));
                if (driver == null) {
                    driver = drivers.install(Uri.parse(uri), revision);
                    cache.edit().putString(cacheKey, driver.id).apply();
                }
                id = driver.id;
            } catch (Exception | LinkageError error) {
                failure = "Selected driver unavailable. Using the system GPU driver.";
                Log.w(TAG, "Vita Native driver import failed", error);
            }
            final String imported = id;
            final String warning = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                ready();
                playButton.setEnabled(true);
                getIntent().putExtra("vita_native_driver", imported);
                if (warning != null) Toast.makeText(this, warning, Toast.LENGTH_LONG).show();
                play();
            });
        }, "vita-native-driver").start();
    }
'''


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError("Unsupported exporter layout: " + old[:100])
    return source.replace(old, new)


def apply_android_patch(exporter, name):
    patch = Path(__file__).resolve().parent / "android" / name
    command = ["git", "apply", "--ignore-space-change"]
    applied = subprocess.run(command + ["--reverse", "--check", str(patch)],
                             cwd=exporter, capture_output=True)
    if applied.returncode:
        subprocess.run(command + [str(patch)], cwd=exporter, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path)
    parser.add_argument("--prebuilt-runtime", action="store_true",
                        help="Stage launcher integration without modifying the native capture source")
    args = parser.parse_args()
    if not args.prebuilt_runtime:
        apply_android_patch(args.exporter, "bounded_frame_capture.patch")
        apply_android_patch(args.exporter, "android_frame_rates.patch")
        apply_android_patch(args.exporter, "downwell_style_blend.patch")
    subprocess.run([sys.executable, str(Path(__file__).with_name("enable_nativ_graphics.py")),
                    str(args.exporter)], check=True)
    android = args.exporter / "runtime/platform/android"
    driver_store = android / "DriverStore.java"
    driver_source = driver_store.read_text(encoding="utf-8")
    if "Driver install(Uri uri, String revision)" not in driver_source:
        driver_source = replace_once(driver_source, "    Driver install(Uri uri) throws Exception {", """    Driver install(Uri uri) throws Exception {
        return install(uri, null);
    }

    Driver install(Uri uri, String revision) throws Exception {""")
        driver_source = replace_once(driver_source, "                DriverPackage.copy(input, archive, DriverPackage.MAX_PACKAGE);", """                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                DriverPackage.copy(new java.security.DigestInputStream(input, digest), archive, DriverPackage.MAX_PACKAGE);
                String actual = android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP);
                if (revision != null && !revision.equals(actual)) {
                    throw new IOException("The GPU driver ZIP changed. Reimport it before using it.");
                }""")
        driver_store.write_text(driver_source, encoding="utf-8")
    setup = android / "SetupActivity.java"
    activity = android / "NativActivity.java"
    pipeline = args.exporter / "pipeline/apk.py"
    s = setup.read_text()
    a = activity.read_text()
    p = pipeline.read_text()
    if '<package android:name="dev.vitanative.library"' not in p:
        p = replace_once(p, '    <uses-permission android:name="android.permission.VIBRATE" />',
                        '    <queries><package android:name="dev.vitanative.library" /></queries>\n'
                        '    <uses-permission android:name="android.permission.VIBRATE" />')
    if "private void vitaNativeStart()" in s:
        start_driver = s.index("    private void vitaNativeStart()")
        end_driver = s.index("    private void play()", start_driver)
        s = s[:start_driver] + PREPARE_DRIVER + "\n" + s[end_driver:]
        s = s.replace("                ready();\n                getIntent()",
                      "                ready();\n                playButton.setEnabled(true);\n                getIntent()")
        setup.write_text(s)
        pipeline.write_text(p)
        start = a.index("    private int vitaEdge;" if "    private int vitaEdge;" in a else "    private boolean vitaEdge;")
        activity.write_text(a[:start] + SIDEBAR + "\n}\n")
        print("Vita Native runtime integration already installed.")
        subprocess.run([sys.executable, str(Path(__file__).with_name("theme_runtime.py")),
                        str(args.exporter)], check=True)
        subprocess.run([sys.executable, str(Path(__file__).with_name("transfer_runtime_settings.py")),
                        str(args.exporter)], check=True)
        return
    s = replace_once(s, "        startActivity(game);", '''        if (getIntent().hasExtra("dev.vitanative.graphics.v1")) {
            game.removeExtra(DriverStore.EXTRA_DRIVER);
            String imported = getIntent().getStringExtra("vita_native_driver");
            if (imported != null) game.putExtra(DriverStore.EXTRA_DRIVER, imported);
        }
        startActivity(game);''')
    s = replace_once(s, '                    options.putInt(key, graphics.getInt(key, 0));',
                     '                    options.putInt(key, graphics.getInt(key, 0));')
    s = replace_once(s, '                game.putExtra("dev.vitanative.graphics.v1", options);',
                     '''                options.putInt("touch_controls", graphics.getInt("touch_controls", 0));
                game.putExtra("dev.vitanative.graphics.v1", options);''')
    s = replace_once(s, "        if (installed()) {\n            ready();",
                     "        if (installed()) {\n            ready();\n            vitaNativeStart();")
    s = replace_once(s, "        setIntent(i);",
                     "        setIntent(i);\n        vitaNativeStart();")
    s = replace_once(s, "    private void play() {", PREPARE_DRIVER + "\n    private void play() {")
    a = replace_once(a, '        if (options == null) return;',
                     '''        if (options == null) return;
        applyChoice(options, "touch_controls", "RECOMP_OSB", "auto", "on", "off");''')
    a = a.rstrip()[:-1] + SIDEBAR + "\n}\n"
    marker = '            <meta-data android:name="dev.vitanative.graphics.v1" android:value="true" />'
    p = replace_once(p, marker, marker + '\n            <meta-data android:name="dev.vitanative.runtime.v2" android:value="true" />')
    setup.write_text(s)
    activity.write_text(a)
    pipeline.write_text(p)
    print("Integrated Vita Native runtime controls, drivers, and sidebar.")
    subprocess.run([sys.executable, str(Path(__file__).with_name("theme_runtime.py")),
                    str(args.exporter)], check=True)
    subprocess.run([sys.executable, str(Path(__file__).with_name("transfer_runtime_settings.py")),
                    str(args.exporter)], check=True)


if __name__ == "__main__":
    main()
