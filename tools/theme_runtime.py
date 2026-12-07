"""Apply Vita Native's palette to the native editor and Android prompts."""
import argparse
from pathlib import Path
import shutil


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path)
    root = parser.parse_args().exporter
    theme = root / "runtime/ui/ui_theme.h"
    source = theme.read_text()
    start = source.index("inline const ImVec4 bg(")
    end = source.index("\ninline ImVec4 with_alpha", start)
    source = source[:start] + """inline const ImVec4 bg(0.039f, 0.094f, 0.125f, 1), surface(0.071f, 0.149f, 0.169f, 1),
    card(0.106f, 0.188f, 0.200f, 1), card_hi(0.137f, 0.255f, 0.267f, 1),
    border(0.235f, 0.341f, 0.349f, 1), text(0.937f, 0.949f, 0.941f, 1),
    muted(0.702f, 0.761f, 0.769f, 1), accent(0.478f, 0.757f, 0.671f, 1),
    accent_hi(0.588f, 0.839f, 0.757f, 1), accent_ink(0.039f, 0.094f, 0.125f, 1),
    ready(0.478f, 0.757f, 0.671f, 1), warn(0.910f, 0.639f, 0.239f, 1),
    error(0.898f, 0.376f, 0.353f, 1);""" + source[end:]
    theme.write_text(source)
    android = root / "runtime/platform/android"
    resources = Path(__file__).resolve().parents[1] / "app/src/main/res"
    shutil.copytree(resources, android / "vitanative-res", dirs_exist_ok=True)
    pipeline = root / "pipeline/apk.py"
    source = pipeline.read_text()
    if "vitanative-res" not in source:
        marker = '        run([t["aapt2"], "compile",'
        index = source.index(marker)
        source = source[:index] + ('        shutil.copytree(os.path.join(platform_src, "vitanative-res"), '
                                  'os.path.join(w, "res"), dirs_exist_ok=True)\n') + source[index:]
    source = source.replace('@android:style/Theme.DeviceDefault.NoActionBar.Fullscreen', '@style/VitaNative')
    source = source.replace('@android:style/Theme.NoTitleBar.Fullscreen', '@style/VitaNative')
    pipeline.write_text(source)
    print("Applied Vita Native colors to the runtime editor and Android dialogs.")


if __name__ == "__main__":
    main()
