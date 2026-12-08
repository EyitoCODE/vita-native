"""Add launcher-driven controls, driver import, and the game sidebar to nativ-SP."""
import argparse
from pathlib import Path
import subprocess
import sys


SIDEBAR = r'''
    private boolean vitaEdge;
    private float vitaEdgeX, vitaEdgeY;
    private boolean vitaPanel;

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        float edge = 24 * getResources().getDisplayMetrics().density;
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            vitaEdge = event.getX() < edge;
            vitaEdgeX = event.getX();
            vitaEdgeY = event.getY();
        }
        if (vitaEdge && event.getActionMasked() == android.view.MotionEvent.ACTION_MOVE
                && event.getX() - vitaEdgeX > edge * 3
                && Math.abs(event.getY() - vitaEdgeY) < edge * 3) {
            vitaEdge = false;
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
            cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            showVitaPanel();
            return true;
        }
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                || event.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) vitaEdge = false;
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int code = event.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_BACK || code == android.view.KeyEvent.KEYCODE_BUTTON_MODE) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) showVitaPanel();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void vitaKey(int key) {
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
    }

    private void showVitaPanel() {
        if (vitaPanel || isFinishing()) return;
        vitaPanel = true;
        android.app.Dialog panel = new android.app.Dialog(this);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(android.graphics.Color.rgb(18, 38, 43));
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText("Vita Native");
        title.setTextColor(android.graphics.Color.WHITE);
        title.setTextSize(24);
        box.addView(title);
        String[] labels = {"Resume", "Game settings", "Toggle FPS overlay", "Exit to library"};
        for (int i = 0; i < labels.length; i++) {
            final int action = i;
            android.widget.Button button = new android.widget.Button(this);
            button.setText(labels[i]);
            button.setAllCaps(false);
            button.setTextColor(android.graphics.Color.rgb(239, 242, 240));
            button.setTextSize(17);
            android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
            for (int state = 0; state < 3; state++) {
                android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                shape.setCornerRadius(pad / 2f);
                shape.setColor(state == 2 ? android.graphics.Color.rgb(27, 48, 51)
                        : android.graphics.Color.rgb(44, 103, 91));
                if (state == 0) shape.setStroke(2, android.graphics.Color.rgb(122, 193, 171));
                background.addState(state == 0 ? new int[]{android.R.attr.state_focused}
                        : state == 1 ? new int[]{android.R.attr.state_pressed} : new int[0], shape);
            }
            button.setBackground(background);
            box.addView(button, new android.widget.LinearLayout.LayoutParams(-1, pad * 3));
            android.widget.LinearLayout.LayoutParams slot = (android.widget.LinearLayout.LayoutParams) button.getLayoutParams();
            slot.topMargin = pad / 2;
            button.setLayoutParams(slot);
            button.setOnClickListener(view -> {
                panel.dismiss();
                if (action == 1) vitaKey(android.view.KeyEvent.KEYCODE_F10);
                else if (action == 2) vitaKey(android.view.KeyEvent.KEYCODE_F1);
                else if (action == 3) new android.app.AlertDialog.Builder(this)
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
        panel.setContentView(box);
        panel.setOnDismissListener(dialog -> vitaPanel = false);
        android.view.Window window = panel.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(android.view.Gravity.LEFT | android.view.Gravity.TOP);
            window.setLayout(Math.round(300 * getResources().getDisplayMetrics().density), -1);
        }
        panel.show();
        if (window != null) window.setLayout(Math.round(300 * getResources().getDisplayMetrics().density), -1);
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
                android.content.SharedPreferences cache = getSharedPreferences("vita-native-drivers", MODE_PRIVATE);
                String revision = options.getString("driver_revision", "");
                String cacheKey = revision.isEmpty() ? uri : uri + "#" + revision;
                DriverStore.Driver driver = drivers.find(cache.getString(cacheKey, null));
                if (driver == null) {
                    driver = drivers.install(Uri.parse(uri));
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path)
    args = parser.parse_args()
    subprocess.run([sys.executable, str(Path(__file__).with_name("enable_nativ_graphics.py")),
                    str(args.exporter)], check=True)
    android = args.exporter / "runtime/platform/android"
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
        start = a.index("    private boolean vitaEdge;")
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
