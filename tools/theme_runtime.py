"""Apply Vita Native's palette to the native editor and Android prompts."""
import argparse
from pathlib import Path
import shutil


def apply_quick_menu(path):
    source = path.read_text(encoding="utf-8")
    if "Vita Native Android quick menu" in source:
        return

    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unsupported native menu layout: {old.strip()}")
        source = source.replace(old, new)

    replace("static void build_ui(void) {", """/* Vita Native Android quick menu. The desktop overlay retains its centered layout. */
#ifdef __ANDROID__
#include <jni.h>
extern "C" JNIEXPORT jboolean JNICALL
Java_org_projectnativ_app_NativActivity_vitaQuickSettingsOpen(JNIEnv *, jobject) {
    return g_open.load() ? JNI_TRUE : JNI_FALSE;
}
#endif

static void build_ui(void) {
#ifdef __ANDROID__
    constexpr bool quick = true;
#else
    constexpr bool quick = false;
#endif""")
    replace("ui::u32(ui::bg, 0.62f)", "ui::u32(ui::bg, quick ? 0.28f : 0.62f)")
    replace("const bool two_pane = io.DisplaySize.x >= 70 * em;", "const bool two_pane = !quick && io.DisplaySize.x >= 70 * em;")
    replace("const float W = io.DisplaySize.x - 2 * em < wcap ? io.DisplaySize.x - 2 * em : wcap;",
            "const float W = quick ? ImMin(io.DisplaySize.x - em, 45 * em) : ImMin(io.DisplaySize.x - 2 * em, wcap);")
    replace("const float H = io.DisplaySize.y - 2 * em < 38 * em ? io.DisplaySize.y - 2 * em : 38 * em;",
            "const float H = quick ? io.DisplaySize.y - em : ImMin(io.DisplaySize.y - 2 * em, 38 * em);")
    replace("ImGui::SetNextWindowPos(ImVec2(io.DisplaySize.x * 0.5f, io.DisplaySize.y * 0.5f), ImGuiCond_Always, ImVec2(0.5f, 0.5f));",
            "ImGui::SetNextWindowPos(ImVec2(quick ? io.DisplaySize.x - em * 0.5f : io.DisplaySize.x * 0.5f, io.DisplaySize.y * 0.5f), ImGuiCond_Always, ImVec2(quick ? 1.0f : 0.5f, 0.5f));")
    replace("ui::heading(name, em * 1.35f);", 'ui::heading(quick ? "Quick settings" : name, em * 1.25f);')
    replace("if (*line) { float lw = ImGui::CalcTextSize(line).x", 'if (!quick && *line) { float lw = ImGui::CalcTextSize(line).x')
    replace('ImGui::TextDisabled("%s", ui_tr(g_tab_blurb_ids[g_section]));',
            'ui::muted_wrapped(ui_tr(g_tab_blurb_ids[g_section]));')
    replace('if (SDL_HasGamepad()) {   /* (UI-01e)', 'if (quick) {\n'
            '        if (SDL_HasGamepad()) { ImGui::SameLine(); ImGui::TextDisabled("L1 / R1"); }\n'
            '    } else if (SDL_HasGamepad()) {   /* (UI-01e)')
    path.write_text(source, encoding="utf-8")


def apply_compact_quick_menu(path):
    source = path.read_text(encoding="utf-8")
    if "ui::show_row_explanations = !quick;" in source:
        return

    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unsupported native menu layout: {old.strip()}")
        source = source.replace(old, new)

    replace('ui::heading(ui_tr(g_tab_ids[g_section]), em * 1.25f);\n'
            '\tui::muted_wrapped(ui_tr(g_tab_blurb_ids[g_section]));',
            'if (!quick) {\n'
            '\t\tui::heading(ui_tr(g_tab_ids[g_section]), em * 1.25f);\n'
            '\t\tui::muted_wrapped(ui_tr(g_tab_blurb_ids[g_section]));\n\t}')
    replace('pages[g_section]();', 'ui::show_row_explanations = !quick;\n'
            '\tpages[g_section]();\n\tui::show_row_explanations = true;')
    replace('note_s("aspect_ratio"));',
            'ui::show_row_explanations || window_aspect_supported() ? note_s("aspect_ratio")\n'
            '\t\t: ui_tr("game.cheat_unsupported"));')
    replace('if (note) {   /* (what the touch cursor', 'if (note && ui::show_row_explanations) {   /* (what the touch cursor')
    for hint in ("help.bar_hint", "help.bug_hint"):
        replace(f'ui::muted_wrapped(ui_tr("{hint}"));',
                f'if (ui::show_row_explanations) ui::muted_wrapped(ui_tr("{hint}"));')
    replace('ImGui::TextWrapped("%s", ui_tr("help.about.body"));',
            'if (ui::show_row_explanations) ImGui::TextWrapped("%s", ui_tr("help.about.body"));')
    path.write_text(source, encoding="utf-8")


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
    tabs = source.index("inline bool tabs_row(")
    next_widget = source.index("\ninline ", tabs + 1)
    tab_layout = source[tabs:next_widget].replace("ImGui::CalcTextSize(labels[i])",
                                                 "ImGui::CalcTextSize(labels[i], nullptr, true)")
    source = source[:tabs] + tab_layout + source[next_widget:]
    if "inline bool show_row_explanations" not in source:
        source = source.replace("inline bool two_pane = false;",
                                "inline bool two_pane = false;\ninline bool show_row_explanations = true;")
        source = source.replace("if (explanation && *explanation)",
                                "if (show_row_explanations && explanation && *explanation)")
    theme.write_text(source)
    overlay = root / "runtime/ui/overlay.cpp"
    if overlay.is_file():  # The hosted Java staging pass uses the already-compiled native module.
        apply_quick_menu(overlay)
        apply_compact_quick_menu(overlay)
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
