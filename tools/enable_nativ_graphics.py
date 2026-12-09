"""Enable Vita Native launch graphics in a Project Nativ Android exporter."""

import argparse
from pathlib import Path


PROTOCOL = "dev.vitanative.graphics.v1"

FORWARD_GRAPHICS = """        try {
            Bundle graphics = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            if (graphics != null) {
                Bundle options = new Bundle();
                for (String key : new String[]{"render_scale", "post_aa", "sharpen", "fps_overlay"}) {
                    options.putInt(key, graphics.getInt(key, 0));
                }
                game.putExtra("dev.vitanative.graphics.v1", options);
            }
        } catch (android.os.BadParcelableException ignored) {
            // Unreadable extras still allow the game to open with its own settings.
        }
"""

APPLY_GRAPHICS = """    private void applyVitaNativeGraphics() throws android.system.ErrnoException {
        Bundle options = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (options == null) return;
        applyChoice(options, "render_scale", "RECOMP_RENDER_SCALE", "1", "2", "3");
        applyChoice(options, "post_aa", "RECOMP_POST_AA", "0", "1");
        applyChoice(options, "sharpen", "RECOMP_SHARPEN", "0", "0.35", "0.75");
        applyChoice(options, "fps_overlay", "RECOMP_OSD", "0", "1");
    }

    private void applyChoice(Bundle options, String key, String variable, String... values)
            throws android.system.ErrnoException {
        int choice = options.getInt(key, 0);
        if (choice < 1 || choice > values.length) return;
        String value = values[choice - 1];
        Os.setenv(variable, value, true);
        Log.i(TAG, "Vita Native graphics: " + key + "=" + value);
    }

"""


def patched(path, edits):
    """Match the upstream code before rewriting it so incompatible exporter changes are visible."""
    source = path.read_text(encoding="utf-8")
    if PROTOCOL in source:
        return None
    for before, after in edits:
        if source.count(before) != 1:
            raise ValueError(f"Unsupported exporter layout in {path}: {before.strip()}")
        source = source.replace(before, after)
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path, help="Project Nativ or nativ-SP source root")
    args = parser.parse_args()
    android = args.exporter / "runtime/platform/android"
    pipeline = args.exporter / "pipeline/apk.py"

    setup = android / "SetupActivity.java"
    activity = android / "NativActivity.java"
    new_intent = "        super.onNewIntent(i);\n"
    start_game = "        startActivity(game);\n"
    prepare_driver = "        prepareDriver();\n"
    driver_method = "    private void prepareDriver() {"
    setup_theme = '            android:theme="@android:style/Theme.DeviceDefault.NoActionBar.Fullscreen">\n'
    capability = f'            <meta-data android:name="{PROTOCOL}" android:value="true" />\n'

    changes = {
        setup: patched(setup, [
            (new_intent, new_intent + "        setIntent(i);\n"),
            (start_game, FORWARD_GRAPHICS + start_game),
        ]),
        activity: patched(activity, [
            (prepare_driver,
             "        try { applyVitaNativeGraphics(); } catch (Exception e) {\n"
             '            Log.w(TAG, "Could not apply Vita Native graphics", e);\n'
             "        }\n" + prepare_driver),
            (driver_method, APPLY_GRAPHICS + driver_method),
        ]),
        pipeline: patched(pipeline, [(setup_theme, setup_theme + capability)]),
    }
    for path, updated in changes.items():
        if updated is not None:
            path.write_text(updated, encoding="utf-8")
    print("Vita Native graphics capability is enabled in the Android exporter.")


if __name__ == "__main__":
    main()
