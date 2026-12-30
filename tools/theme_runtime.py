"""Apply Vita Native's palette to the native editor and Android prompts."""
import argparse
import re
from pathlib import Path
import shutil


def apply_session_hold(path):
    """Keep Android's explicit session hold independent of the native quick-menu pause."""
    source = path.read_text(encoding="utf-8")
    if "vitaSetSessionHold" in source:
        return

    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unsupported session pause anchor: {old}")
        source = source.replace(old, new)

    replace("#include <atomic>", "#include <atomic>\n#include <mutex>")
    replace("static void apply_pause(void) { display_set_paused(g_open || g_paused); }", """static std::atomic<bool> g_vita_session_hold{false};
static std::mutex g_vita_pause_lock;
static void apply_pause(void) {
    std::lock_guard<std::mutex> lock(g_vita_pause_lock);
    display_set_paused(g_open || g_paused || g_vita_session_hold);
}
#ifdef __ANDROID__
#include <jni.h>
extern "C" JNIEXPORT void JNICALL
Java_org_projectnativ_app_NativActivity_vitaSetSessionHold(JNIEnv *, jobject, jboolean on) {
    g_vita_session_hold.store(on == JNI_TRUE);
    apply_pause();
}
#endif""")
    replace("int overlay_game_paused(void) { return g_ctx && (g_open || g_paused); }",
            "int overlay_game_paused(void) { return g_vita_session_hold || (g_ctx && (g_open || g_paused)); }")
    path.write_text(source, encoding="utf-8")



def apply_android_menu_labels(path):
    """Hide shortcut badges on Android actions without changing input bindings."""
    source = path.read_text(encoding="utf-8")
    if "vita_menu_shortcut(" in source:
        return
    anchor = "static void build_ui(void) {"
    if source.count(anchor) != 1:
        raise ValueError("Unsupported native menu builder")
    source = source.replace(anchor, """#ifdef __ANDROID__
static const char *vita_menu_shortcut(const char *) { return nullptr; }
static const char *const vita_capture_label = "bar.capture";
#else
static const char *vita_menu_shortcut(const char *key) { return key; }
static const char *const vita_capture_label = "foot.capture";
#endif

""" + anchor)
    source = source.replace('ImGui::Button(ui_tr("foot.capture"))',
                            'ImGui::Button(ui_tr(vita_capture_label))')
    for label, key in (("bar.capture", "F12"), ("bar.full_menu", "F10"),
                       ("bar.cycle", "F2"), ("bar.cycle", "F1")):
        source = source.replace(f'MenuItem(ui_tr("{label}"), "{key}")',
                                f'MenuItem(ui_tr("{label}"), vita_menu_shortcut("{key}"))')
    outside = '''    // Consume taps on the dimmed game as resume, not as a guest touch.
#ifdef __ANDROID__
    if (std::getenv("VITA_NATIVE_PROJECT_MENU") && open_frames >= 2
            && !g_modal_open && !ImGui::IsPopupOpen(nullptr, ImGuiPopupFlags_AnyPopupId)
            && ImGui::IsMouseReleased(0)
            && !menu_win->Rect().Contains(io.MouseClickedPos[0])
            && !menu_win->Rect().Contains(io.MousePos)) overlay_close();
#endif
'''
    # At this point ImGui is back in the menu root after closing its scroll child.
    anchor = 'tabs_had_focus = menu_tab_focused(tab_ids, TAB_N);'
    if source.count(anchor) != 1:
        raise ValueError("Unsupported native menu tap-outside anchor")
    source = source.replace(anchor, outside + "\t" + anchor).replace("\t" + anchor, "\t" + anchor)
    page = 'ImGuiWindow *page_win = ImGui::GetCurrentWindow();'
    touch_scroll = '''
#ifdef __ANDROID__
    // ImGui's SDL touch mouse can tap controls, but needs a content drag to scroll.
    const ImVec2 touch_drag = ImGui::GetMouseDragDelta(0, 0.0f);
    if (std::getenv("VITA_NATIVE_PROJECT_MENU") && io.MouseSource == ImGuiMouseSource_TouchScreen
            && io.MouseDown[0] && !g_modal_open && !ImGui::IsPopupOpen(nullptr, ImGuiPopupFlags_AnyPopupId)
            && page_win->InnerRect.Contains(io.MouseClickedPos[0])
            && fabsf(touch_drag.y) > em * 0.45f && fabsf(touch_drag.y) > fabsf(touch_drag.x)) {
        ImGui::ClearActiveID();
        ImGui::SetScrollY(ImGui::GetScrollY() - io.MouseDelta.y);
    }
#endif
'''
    if source.count(page) != 1:
        raise ValueError("Unsupported native menu touch-scroll anchor")
    source = source.replace(page, page + touch_scroll)
    first = source.index('\tui::row(ui_tr("perf.osd"),')
    end = source.index('\tui::row("Record a performance log"', first)
    source = source[:first] + """#ifdef __ANDROID__
    if (!std::getenv("VITA_NATIVE_PROJECT_MENU"))
#endif
    {
""" + source[first:end] + "    }\n" + source[end:]
    path.write_text(source, encoding="utf-8")


def apply_quick_menu(path):
    source = path.read_text(encoding="utf-8")
    if "Vita Native Android quick menu" in source:
        return

    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unsupported native menu layout: {old.strip()}")
        source = source.replace(old, new)

    menu = """/* Vita Native Android quick menu. The desktop overlay retains its centered layout. */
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
#endif"""
    # RP6's independent hold overlay already exports the state query.
    if "Java_org_projectnativ_app_NativActivity_vitaQuickSettingsOpen(" in source:
        menu = menu[:menu.index("#ifdef __ANDROID__")] + menu[menu.index("static void build_ui"):]
    replace("static void build_ui(void) {", menu)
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


def apply_quick_style(path):
    """Update the Android panel on fresh and previously themed exporter checkouts."""
    source = path.read_text(encoding="utf-8")
    if "tab_ids, quick);" in source:
        return

    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unsupported native menu layout: {old.strip()}")
        source = source.replace(old, new)

    replace("45 * em", "49 * em")
    replace('menu_tabs(&g_section, order, TAB_N, labels, tab_ids);',
            'menu_tabs(&g_section, order, TAB_N, labels, tab_ids, quick);')
    replace('ui::heading(quick ? "Quick settings" : name, em * 1.25f);\n'
            '\t\tImGui::SameLine(0, em * 0.7f); ImGui::SetCursorPosY(ImGui::GetCursorPosY() + em * 0.18f); ui::chip(ui_tr("header.paused"), ui::accent);',
            '''ui::heading(quick ? "Quick settings" : name, em * 1.35f);
		if (!quick) {
			ImGui::SameLine(0, em * 0.7f);
			ImGui::SetCursorPosY(ImGui::GetCursorPosY() + em * 0.18f);
			ui::chip(ui_tr("header.paused"), ui::accent);
		}''')
    replace('if (ui::primary_button(resume)) overlay_close();',
            '''if (ui::primary_button(resume)) overlay_close();
		if (quick) {
			ui::muted_wrapped(name);
			ImGui::Separator();
		}''')
    replace('const float foot = ImGui::GetFrameHeightWithSpacing() + em * 0.9f;',
            'const float foot = ImGui::GetFrameHeightWithSpacing() + em * 0.9f\n'
            '\t\t+ (quick && g_save_failed ? ImGui::GetTextLineHeightWithSpacing() : 0.0f);')
    replace('if (quick) {\n'
            '        if (SDL_HasGamepad()) { ImGui::SameLine(); ImGui::TextDisabled("L1 / R1"); }\n'
            '    } else if (SDL_HasGamepad()) {   /* (UI-01e)',
            'if (!quick && SDL_HasGamepad()) {   /* (UI-01e)')
    replace('} else {   /* (no pad: the keys\' words) */',
            '} else if (!quick) {   /* (no pad: the keys\' words) */')
    replace('if (g_save_failed) {   /* (U8:', 'if (!quick && g_save_failed) {   /* (U8:')
    replace('if (ImGui::Button(quit)) g_want_quit = true;\n\tImGui::PopStyleColor();',
            '''if (ImGui::Button(quit)) g_want_quit = true;
	if (quick && g_save_failed) ImGui::TextUnformatted(ui_tr("foot.save_failed"));
	ImGui::PopStyleColor();''')
    path.write_text(source, encoding="utf-8")


def apply_play_palette(path):
    """Theme Android's rendered HUD and routine notices without recoloring warnings."""
    source = path.read_text(encoding="utf-8")
    if "vita_android_play_palette" in source:
        return

    def section(start, end, replacements):
        nonlocal source
        first = source.index(start)
        last = source.index(end, first + len(start))
        value = source[first:last]
        for old, new in replacements:
            if value.count(old) != 1:
                raise ValueError(f"Unsupported native play palette anchor: {old}")
            value = value.replace(old, new)
        source = source[:first] + value + source[last:]

    section("static void build_tab", 'extern "C" void overlay_touch_cursor', (
        ("static void build_tab", """#ifdef __ANDROID__
static constexpr bool vita_android_play_palette = true;
#else
static constexpr bool vita_android_play_palette = false;
#endif

static void build_tab"""),
        ("IM_COL32(30, 30, 36, (int)(g_tab_a * (hov ? 240 : 190)))",
         "vita_android_play_palette ? ui::u32(hov ? ui::active : ui::surface, g_tab_a * 0.94f) : IM_COL32(30, 30, 36, (int)(g_tab_a * (hov ? 240 : 190)))"),
        ("IM_COL32(255, 255, 255, (int)(g_tab_a * 60))",
         "vita_android_play_palette ? ui::u32(ui::border, g_tab_a) : IM_COL32(255, 255, 255, (int)(g_tab_a * 60))"),
        ("IM_COL32(230, 230, 240, (int)(g_tab_a * 235))",
         "vita_android_play_palette ? ui::u32(ui::text, g_tab_a) : IM_COL32(230, 230, 240, (int)(g_tab_a * 235))"),
    ))

    # Match the exact titles of informational call sites. Untitled and unfamiliar
    # notices can carry errors, so keep their original warning treatment.
    section("static void build_toasts(float w, float hgt, double t) {",
            "static void build_pause_banner", (
        ("const Toast &q = g_toasts[i];", """const Toast &q = g_toasts[i];
        const bool info = vita_android_play_palette
            && (!std::strcmp(q.title, "Compiling shaders") || !std::strcmp(q.title, "Shaders ready")
                || !std::strcmp(q.title, "Menu") || !std::strcmp(q.title, "Controller connected")
                || !std::strcmp(q.title, "Balance") || !std::strcmp(q.title, "Mouse aim")
                || !std::strcmp(q.title, "Marked in the log") || !std::strcmp(q.title, "Keyboard & mouse")
                || !std::strcmp(q.title, "Two-finger turn")
                || !std::strcmp(q.title, "Trophy unlocked (Platinum)")
                || !std::strcmp(q.title, "Trophy unlocked (Gold)")
                || !std::strcmp(q.title, "Trophy unlocked (Silver)")
                || !std::strcmp(q.title, "Trophy unlocked (Bronze)")
                || !std::strcmp(q.title, "Trophy unlocked ()")
                || (!std::strcmp(q.title, "Saves")
                    && (!std::strcmp(q.body, "Saving complete.") || !std::strcmp(q.body, "Loading complete.")
                        || !std::strcmp(q.body, "Deletion complete.") || !std::strcmp(q.body, "Loading...")
                        || !std::strcmp(q.body, "Please wait...") || !std::strcmp(q.body, "Saving..."))));"""),
        ("IM_COL32(18, 20, 26, (int)(a * 235))",
         "info ? ui::u32(ui::surface, a * 0.96f) : IM_COL32(18, 20, 26, (int)(a * 235))"),
        ("IM_COL32(255, 186, 72, (int)(a * 255))",
         "info ? ui::u32(ui::accent, a) : IM_COL32(255, 186, 72, (int)(a * 255))"),
        ("IM_COL32(255, 255, 255, (int)(a * 40))",
         "info ? ui::u32(ui::border, a) : IM_COL32(255, 255, 255, (int)(a * 40))"),
        ("IM_COL32(255, 196, 92, (int)(a * 255))",
         "info ? ui::u32(ui::accent, a) : IM_COL32(255, 196, 92, (int)(a * 255))"),
        ("IM_COL32(58, 62, 74, (int)(a * 255))",
         "info ? ui::u32(ui::card, a) : IM_COL32(58, 62, 74, (int)(a * 255))"),
        ("IM_COL32(150, 156, 172, (int)(a * 255))",
         "info ? ui::u32(ui::border, a) : IM_COL32(150, 156, 172, (int)(a * 255))"),
        ("IM_COL32(255, 255, 255, (int)(a * 255))",
         "info ? ui::u32(ui::text, a) : IM_COL32(255, 255, 255, (int)(a * 255))"),
        ("IM_COL32(232, 234, 240, (int)(a * 255))",
         "info ? ui::u32(ui::text, a) : IM_COL32(232, 234, 240, (int)(a * 255))"),
    ))

    section("static void build_pause_banner", "static MetricsSnapshot", (
        ("IM_COL32(0, 0, 0, 170), 8.0f);",
         """vita_android_play_palette ? ui::u32(ui::surface, 0.96f) : IM_COL32(0, 0, 0, 170), 8.0f);
    if (vita_android_play_palette) dl->AddRect(p0, p1, ui::u32(ui::border), 8.0f);"""),
        ("IM_COL32(255, 255, 255, 255)", "vita_android_play_palette ? ui::u32(ui::text) : IM_COL32(255, 255, 255, 255)"),
        ("IM_COL32(205, 205, 215, 255)", "vita_android_play_palette ? ui::u32(ui::muted) : IM_COL32(205, 205, 215, 255)"),
    ))

    section("static void build_perf_full", "/* (UI-01n) the on-screen buttons", (
        ("c_txt = IM_COL32(245, 245, 245, 255), c_mut = IM_COL32(170, 170, 180, 255), c_ren = IM_COL32(240, 200, 90, 255), c_dsp = IM_COL32(150, 195, 245, 255);",
         """c_txt = vita_android_play_palette ? ui::u32(ui::text) : IM_COL32(245, 245, 245, 255),
                c_mut = vita_android_play_palette ? ui::u32(ui::muted) : IM_COL32(170, 170, 180, 255),
                c_ren = vita_android_play_palette ? ui::u32(ui::accent) : IM_COL32(240, 200, 90, 255),
                c_dsp = vita_android_play_palette ? ui::u32(ui::muted) : IM_COL32(150, 195, 245, 255);"""),
        ("IM_COL32(0, 0, 0, 175), fs * 0.4f);",
         """vita_android_play_palette ? ui::u32(ui::surface, 0.96f) : IM_COL32(0, 0, 0, 175), fs * 0.4f);
    if (vita_android_play_palette)
        dl->AddRect(ImVec2(x0, y0), ImVec2(x0 + W, y0 + h), ui::u32(ui::border), fs * 0.4f);"""),
        ("IM_COL32(40, 70, 130, 150)", "vita_android_play_palette ? ui::u32(ui::bg) : IM_COL32(40, 70, 130, 150)"),
        ("IM_COL32(255, 255, 255, 55)", "vita_android_play_palette ? ui::u32(ui::muted, 0.35f) : IM_COL32(255, 255, 255, 55)"),
        ("IM_COL32(225, 235, 255, 230)", "vita_android_play_palette ? ui::u32(ui::accent) : IM_COL32(225, 235, 255, 230)"),
    ))

    osb_colors = (
        ("fill = IM_COL32(16, 18, 24, 96), lit = IM_COL32(255, 255, 255, 120), edge = IM_COL32(255, 255, 255, 150), ink = IM_COL32(255, 255, 255, 215);",
         """fill = vita_android_play_palette ? ui::u32(ui::bg, 0.56f) : IM_COL32(16, 18, 24, 96),
                lit = vita_android_play_palette ? ui::u32(ui::active, 0.83f) : IM_COL32(255, 255, 255, 120),
                edge = vita_android_play_palette ? ui::u32(ui::accent, 0.72f) : IM_COL32(255, 255, 255, 150),
                ink = vita_android_play_palette ? ui::u32(ui::text, 0.94f) : IM_COL32(255, 255, 255, 215);"""),
        ("on ? lit : IM_COL32(255, 255, 255, 60)",
         "on ? lit : (vita_android_play_palette ? ui::u32(ui::accent, 0.28f) : IM_COL32(255, 255, 255, 60))"),
    )
    if "alpha=vita_input_value(6);" in source:
        # Keep the RP6 virtual control opacity in both palette paths.
        def scaled(value):
            value = re.sub(r"(IM_COL32\([^)]+), (\d+)\)", r"\1, \2*alpha/100)", value)
            return re.sub(r"(ui::u32\([^)]+, [0-9.]+f)\)", r"\1*alpha/100)", value)
        osb_colors = [(scaled(old), scaled(new)) for old, new in osb_colors]
    section("static void build_osb", "static void menu_hint_toast", osb_colors)

    section("static void build_touch_badge", "static void build_marks", (
        ("IM_COL32(16, 18, 24, 200)", "vita_android_play_palette ? ui::u32(ui::surface, 0.96f) : IM_COL32(16, 18, 24, 200)"),
        ("IM_COL32(235, 235, 240, 230)", "vita_android_play_palette ? ui::u32(ui::text) : IM_COL32(235, 235, 240, 230)"),
    ))

    section("else if (g_nosd) {", "build_osb(dl);", (
        ("IM_COL32(0, 0, 0, 170)", "vita_android_play_palette ? ui::u32(ui::surface, 0.96f) : IM_COL32(0, 0, 0, 170)"),
        ("IM_COL32(255, 255, 255, 255)", "vita_android_play_palette ? ui::u32(ui::text) : IM_COL32(255, 255, 255, 255)"),
        ("IM_COL32(255, 255, 255, 60)", "vita_android_play_palette ? ui::u32(ui::muted, 0.35f) : IM_COL32(255, 255, 255, 60)"),
        ("IM_COL32(120, 230, 120, 255)", "vita_android_play_palette ? ui::u32(ui::accent) : IM_COL32(120, 230, 120, 255)"),
    ))

    section("static void build_prep_corner(float w, float hgt, int done, int total) {",
            "static void build_prep(void) {", (
        ("IM_COL32(0, 0, 0, 150)", "vita_android_play_palette ? ui::u32(ui::surface, 0.96f) : IM_COL32(0, 0, 0, 150)"),
        ("IM_COL32(220, 220, 228, 255)", "vita_android_play_palette ? ui::u32(ui::text) : IM_COL32(220, 220, 228, 255)"),
        ("IM_COL32(255, 255, 255, 50)", "vita_android_play_palette ? ui::u32(ui::border) : IM_COL32(255, 255, 255, 50)"),
    ))
    path.write_text(source, encoding="utf-8")


def replace_menu_anchor(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f"Unsupported Quick Settings spacing anchor: {old.strip()}")
    return source.replace(old, new)


def apply_android_dialog_fidelity(root):
    """Final Android-only presentation, using precise contextual anchors.

    Retain B93 neutral native accent (launcher custom accents independent),
    semantic status colors, control dimensions and global touch hit padding.
    """
    changes = {
        'overlay.cpp': (
            ('\tui::two_pane = two_pane;\n\tconst float wcap = (two_pane ? 76 : 58) * em;\n\tconst float W = quick ? ImMin(io.DisplaySize.x - em, 49 * base_em) : ImMin(io.DisplaySize.x - 2 * em, wcap);\n\tconst float H = quick ? io.DisplaySize.y - em : ImMin(io.DisplaySize.y - 2 * em, 38 * em);\n\tImGui::SetNextWindowPos(ImVec2(quick ? io.DisplaySize.x - em * 0.5f : io.DisplaySize.x * 0.5f, io.DisplaySize.y * 0.5f), ImGuiCond_Always, ImVec2(quick ? 1.0f : 0.5f, 0.5f));\n',
             '\tui::two_pane = two_pane;\n\tconst float wcap = (two_pane ? 76 : 58) * em;\n\tconst float W = quick ? ImMin(io.DisplaySize.x - em, 51 * base_em) : ImMin(io.DisplaySize.x - 2 * em, wcap);\n\tconst float H = quick ? io.DisplaySize.y - em : ImMin(io.DisplaySize.y - 2 * em, 38 * em);\n\tImGui::SetNextWindowPos(ImVec2(quick ? io.DisplaySize.x - em * 0.5f : io.DisplaySize.x * 0.5f, io.DisplaySize.y * 0.5f), ImGuiCond_Always, ImVec2(quick ? 1.0f : 0.5f, 0.5f));\n'),
        ),
        'savedlg_ui.cpp': (
            ('#include "savedlg_ui.h"\n#include "imgui.h"\n#include "savedlg.h"\n#include <SDL3/SDL_gamepad.h>\n',
             '#include "savedlg_ui.h"\n#include "imgui.h"\n#ifdef __ANDROID__\n#include "ui_theme.h"\n#endif\n#include "savedlg.h"\n#include <SDL3/SDL_gamepad.h>\n'),
            ('\tconst float s = ImGui::GetFontSize() / 15.0f;\n\tImGui::SetNextWindowPos(ImVec2(w * 0.5f, hgt * 0.5f), ImGuiCond_Always, ImVec2(0.5f, 0.5f));\n\tImGui::SetNextWindowSize(ImVec2(fminf(w - 32, 520 * s), 0), ImGuiCond_Always);   /* (height 0: fitted every frame) */\n\tImGui::SetNextWindowBgAlpha(0.95f);\n\tImGui::Begin("##savedlg", nullptr, ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove | ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings | ImGuiWindowFlags_NoFocusOnAppearing);\n\tconst ImU32 dim = ImGui::GetColorU32(ImGuiCol_TextDisabled), txt = ImGui::GetColorU32(ImGuiCol_Text);\n\tif (kind == SAVEDLG_LIST) {\n\t\tImGui::TextUnformatted(v.title[0] ? v.title : "Saved data");\n\t\tImGui::Separator();\n\t\tif (g_sd_armed && v.nrows) {\n',
             '\tconst float s = ImGui::GetFontSize() / 15.0f;\n\tImGui::SetNextWindowPos(ImVec2(w * 0.5f, hgt * 0.5f), ImGuiCond_Always, ImVec2(0.5f, 0.5f));\n#ifdef __ANDROID__\n    const float review_width=w>hgt?ImMin(w*.65f,760*s):w-24*s;\n    ImGui::SetNextWindowSize(ImVec2(ImMax(1.0f,review_width),0),ImGuiCond_Always);\n#else\n\tImGui::SetNextWindowSize(ImVec2(fminf(w - 32, 520 * s), 0), ImGuiCond_Always);\n#endif   /* (height 0: fitted every frame) */\n#ifdef __ANDROID__\n    ImGui::SetNextWindowSizeConstraints(ImVec2(0,0),ImVec2(ImMax(1.0f,w-24*s),ImMax(1.0f,hgt-24*s)));\n    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding,ImVec2(22*s,18*s));\n    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding,22*s);\n    ImGui::PushStyleVar(ImGuiStyleVar_ItemSpacing,ImVec2(10*s,7*s));\n#endif\n\tImGui::SetNextWindowBgAlpha(0.95f);\n\tImGui::Begin("##savedlg", nullptr, ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove | ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings | ImGuiWindowFlags_NoFocusOnAppearing);\n\tconst ImU32 dim = ImGui::GetColorU32(ImGuiCol_TextDisabled), txt = ImGui::GetColorU32(ImGuiCol_Text);\n\tif (kind == SAVEDLG_LIST) {\n\t\t#ifdef __ANDROID__\n        ImGui::PushFont(nullptr, ImGui::GetFontSize()*1.35f);\n        ImGui::PushTextWrapPos(0); ImGui::TextUnformatted(v.title[0] ? v.title : "Saved data"); ImGui::PopTextWrapPos();\n        ImGui::PopFont();\n#else\n        ImGui::TextUnformatted(v.title[0] ? v.title : "Saved data");\n#endif\n\t\tImGui::Separator();\n\t\tif (g_sd_armed && v.nrows) {\n'),
            ('\t\telse {\n\t\t\tconst float lh = ImGui::GetTextLineHeight(), rowh = 3 * lh + 12 * s;\n\t\t\tImGui::BeginChild("rows", ImVec2(0, (rowh + ImGui::GetStyle().ItemSpacing.y) * (float)(v.nrows < 5 ? v.nrows : 5)));\n\t\t\tImFont *font = ImGui::GetFont(); const float fs = ImGui::GetFontSize();\n\t\t\tfor (int i = 0; i < v.nrows; i++) {\n',
             '\t\telse {\n\t\t\tconst float lh = ImGui::GetTextLineHeight(), rowh = 3 * lh + 12 * s;\n\t\t\tfloat list_height=(rowh+ImGui::GetStyle().ItemSpacing.y)*(float)(v.nrows<5?v.nrows:5);\n#ifdef __ANDROID__\n            list_height=ImMin(list_height,ImMax(rowh,hgt-170*s));\n#endif\n            ImGui::BeginChild("rows",ImVec2(0,list_height));\n\t\t\tImFont *font = ImGui::GetFont(); const float fs = ImGui::GetFontSize();\n\t\t\tfor (int i = 0; i < v.nrows; i++) {\n'),
            ('\t\t\t\tif (moved && i == g_sd_sel) ImGui::SetScrollHereY(0.5f);\n\t\t\t\tImDrawList *dl = ImGui::GetWindowDrawList();\n\t\t\t\tdl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 4 * s), txt, r.title);\n\t\t\t\tif (r.exists) {\n',
             '\t\t\t\tif (moved && i == g_sd_sel) ImGui::SetScrollHereY(0.5f);\n\t\t\t\tImDrawList *dl = ImGui::GetWindowDrawList();\n#ifdef __ANDROID__\n                const float right=ImMax(0.0f,rw-6*s);\n                const bool marker_fits=right>=52*s;\n                const float left=ImMin(right,marker_fits?30*s:6*s);\n                if(marker_fits){\n                    const ImVec2 marker(p.x+13*s,p.y+rowh*.5f);const float radius=9*s;\n                    if(i==g_sd_sel){\n                        dl->AddCircleFilled(marker,radius,ui::u32(ui::accent));\n                        const ImVec2 check[3]={ImVec2(marker.x-4*s,marker.y),ImVec2(marker.x-s,marker.y+3*s),ImVec2(marker.x+5*s,marker.y-4*s)};\n                        dl->AddPolyline(check,3,ui::u32(ui::accent_ink),0,2*s);\n                    }else dl->AddCircle(marker,radius,ui::u32(ui::muted),0,1.5f*s);\n                }\n                // Full-width title on narrow layouts; every text clip stays in the row.\n                const float dw=r.exists?font->CalcTextSizeA(fs,FLT_MAX,0,r.date).x:0;\n                const bool wide=r.exists && dw+left+68*s<=right;\n                const float date_left=ImMax(left,right-dw);\n                const ImVec4 title_clip(p.x+left,p.y,p.x+(wide?date_left-8*s:right),p.y+rowh);\n                const ImVec4 clip(p.x+left,p.y,p.x+right,p.y+rowh);\n                if(right>left){\n                    dl->AddText(font,fs,ImVec2(p.x+left,p.y+4*s),txt,r.title,nullptr,0,&title_clip);\n                    if(r.exists){\n                        if(r.sub[0]) dl->AddText(font,fs,ImVec2(p.x+left,p.y+6*s+lh),txt,r.sub,nullptr,0,&clip);\n                        if(wide){\n                            dl->AddText(font,fs,ImVec2(p.x+date_left,p.y+4*s),ui::u32(ui::accent),r.date,nullptr,0,&clip);\n                            if(r.detail[0]) dl->AddText(font,fs,ImVec2(p.x+left,p.y+8*s+2*lh),dim,r.detail,nullptr,0,&clip);\n                        }else{\n                            const float split= r.detail[0] ? ImMin(right,left+ImMin(dw+8*s,(right-left)*0.6f)) : right;\n                            const ImVec4 date_clip(p.x+left,p.y,p.x+split,p.y+rowh);\n                            const ImVec4 detail_clip(p.x+split,p.y,p.x+right,p.y+rowh);\n                            dl->AddText(font,fs,ImVec2(p.x+left,p.y+8*s+2*lh),ui::u32(ui::accent),r.date,nullptr,0,&date_clip);\n                            if(r.detail[0] && right>split) dl->AddText(font,fs,ImVec2(p.x+split,p.y+8*s+2*lh),dim,r.detail,nullptr,0,&detail_clip);\n                        }\n                    }else dl->AddText(font,fs,ImVec2(p.x+left,p.y+6*s+lh),dim,"(empty)",nullptr,0,&clip);\n                }\n#else\n\t\t\t\tdl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 4 * s), txt, r.title);\n\t\t\t\tif (r.exists) {\n'),
            ('\t\t\t\t\tif (r.detail[0]) dl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 8 * s + 2 * lh), dim, r.detail);\n\t\t\t\t} else dl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 6 * s + lh), dim, "(empty)");\n\t\t\t\tImGui::PopID();\n\t\t\t}\n',
             '\t\t\t\t\tif (r.detail[0]) dl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 8 * s + 2 * lh), dim, r.detail);\n\t\t\t\t} else dl->AddText(font, fs, ImVec2(p.x + 6 * s, p.y + 6 * s + lh), dim, "(empty)");\n#endif\n\t\t\t\tImGui::PopID();\n\t\t\t}\n'),
            ('\t}\n\tImGui::End();\n\tconst int seq = v.seq;\n\tsavedlg_release();   /* (before answering: savedlg_answer takes the same lock) */\n',
             '\t}\n\tImGui::End();\n#ifdef __ANDROID__\n    ImGui::PopStyleVar(3);\n#endif\n\tconst int seq = v.seq;\n\tsavedlg_release();   /* (before answering: savedlg_answer takes the same lock) */\n'),
        ),
        'imedlg_ui.cpp': (
            ('\tImGui::SetNextWindowSize(ImVec2(fminf(w - 32, 560 * s), 0), ImGuiCond_Always);\n\tImGui::SetNextWindowBgAlpha(0.96f);\n\tImGui::Begin("##imedlg", nullptr, ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove | ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings);\n\tImGui::TextUnformatted(title[0] ? title : "Enter text");\n',
             '\tImGui::SetNextWindowSize(ImVec2(fminf(w - 32, 560 * s), 0), ImGuiCond_Always);\n\tImGui::SetNextWindowBgAlpha(0.96f);\n#ifdef __ANDROID__\n    ImGui::PushStyleVar(ImGuiStyleVar_WindowPadding,ImVec2(em*.9f,em*.75f));\n    ImGui::PushStyleVar(ImGuiStyleVar_WindowRounding,em*1.1f);\n    ImGui::PushStyleVar(ImGuiStyleVar_FrameRounding,em*.55f);\n#endif\n\tImGui::Begin("##imedlg", nullptr, ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove | ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings);\n\tImGui::TextUnformatted(title[0] ? title : "Enter text");\n'),
            ('\tif (ImGui::Button("OK") && g_armed) answer = 1;\n\tImGui::End();\n\t(void)s;\n\tif (answer >= 0) { imedlg_answer(answer, g_buf); g_seq = -1; }\n',
             '\tif (ImGui::Button("OK") && g_armed) answer = 1;\n\tImGui::End();\n#ifdef __ANDROID__\n    ImGui::PopStyleVar(3);\n#endif\n\t(void)s;\n\tif (answer >= 0) { imedlg_answer(answer, g_buf); g_seq = -1; }\n'),
        ),
        'ui_theme.h': (
            ('\tc[ImGuiCol_ModalWindowDimBg] = ImVec4(0.02f, 0.02f, 0.03f, 0.72f); c[ImGuiCol_ScrollbarBg] = ImVec4(0, 0, 0, 0);\n\tc[ImGuiCol_ScrollbarGrab] = card_hi; c[ImGuiCol_NavCursor] = accent; c[ImGuiCol_ResizeGrip] = ImVec4(0, 0, 0, 0);\n\tst.ScaleAllSizes(scale);\n}\n',
             '\tc[ImGuiCol_ModalWindowDimBg] = ImVec4(0.02f, 0.02f, 0.03f, 0.72f); c[ImGuiCol_ScrollbarBg] = ImVec4(0, 0, 0, 0);\n\tc[ImGuiCol_ScrollbarGrab] = card_hi; c[ImGuiCol_NavCursor] = accent; c[ImGuiCol_ResizeGrip] = ImVec4(0, 0, 0, 0);\n#ifdef __ANDROID__\n    // Cosmetic rounding only, preserve control geometry and semantic palette.\n    st.WindowRounding = 22*k; st.ChildRounding = 11*k; st.FrameRounding = 11*k;\n    st.PopupRounding = 22*k; st.TabRounding = 11*k; st.GrabRounding = 7*k;\n    c[ImGuiCol_TableRowBg] = card; c[ImGuiCol_TableRowBgAlt] = card;\n#endif\n\tst.ScaleAllSizes(scale);\n}\n'),
        ),
    }
    for name, anchors in changes.items():
        path = root / "runtime/ui" / name
        source = path.read_text(encoding="utf-8")
        for old, new in anchors:
            if source.count(new) == 1:
                continue
            source = replace_menu_anchor(source, old, new)
        path.write_text(source, encoding="utf-8")


def apply_native_menu(root):
    theme = root / "runtime/ui/ui_theme.h"
    source = theme.read_text()
    start = source.index("inline const ImVec4 bg(")
    # A staged Android palette has an explicit preprocessor branch; replace the whole branch.
    guard = "#ifdef __ANDROID__\n"
    if source[max(0, start - len(guard)):start] == guard:
        start -= len(guard)
    end = source.index("\ninline ImVec4 with_alpha", start)
    source = source[:start] + """#ifdef __ANDROID__
inline const ImVec4 bg(8/255.f, 15/255.f, 30/255.f, 1), surface(18/255.f, 30/255.f, 52/255.f, 1),
    card(22/255.f, 34/255.f, 58/255.f, 1), card_hi(34/255.f, 54/255.f, 83/255.f, 1),
    active(45/255.f, 70/255.f, 104/255.f, 1), border(115/255.f, 133/255.f, 162/255.f, 1),
    text(241/255.f, 245/255.f, 1, 1), muted(181/255.f, 196/255.f, 220/255.f, 1),
    accent(139/255.f, 200/255.f, 1, 1), accent_hi(185/255.f, 224/255.f, 1, 1),
    accent_ink(8/255.f, 15/255.f, 30/255.f, 1), ready(139/255.f, 200/255.f, 1, 1),
    warn(236/255.f, 186/255.f, 104/255.f, 1), error(1, 128/255.f, 128/255.f, 1);
#else
inline const ImVec4 bg(10/255.f, 25/255.f, 59/255.f, 1), surface(16/255.f, 37/255.f, 74/255.f, 1),
    card(20/255.f, 44/255.f, 86/255.f, 1), card_hi(35/255.f, 84/255.f, 141/255.f, 1),
    active(45/255.f, 102/255.f, 160/255.f, 1), border(52/255.f, 88/255.f, 130/255.f, 1),
    text(232/255.f, 246/255.f, 1, 1), muted(172/255.f, 197/255.f, 229/255.f, 1),
    accent(135/255.f, 224/255.f, 1, 1), accent_hi(179/255.f, 239/255.f, 1, 1),
    accent_ink(6/255.f, 14/255.f, 35/255.f, 1), ready(135/255.f, 224/255.f, 1, 1),
    warn(236/255.f, 186/255.f, 104/255.f, 1), error(1, 128/255.f, 128/255.f, 1);
#endif""" + source[end:]
    source = source.replace("ImVec4(0.20f, 0.22f, 0.27f, 1)", "active")
    source = source.replace("ImVec4(0.24f, 0.26f, 0.32f, 1)", "active")
    tabs = source.index("inline bool tabs_row(")
    next_widget = source.index("\ninline ", tabs + 1)
    tab_layout = source[tabs:next_widget].replace("ImGui::CalcTextSize(labels[i])",
                                                 "ImGui::CalcTextSize(labels[i], nullptr, true)")
    if "bool filled_selection" not in tab_layout:
        tab_layout = tab_layout.replace("int *v) {", "int *v, bool filled_selection = false) {")
        tab_layout = tab_layout.replace(
            "bool on = *v == i;",
            "bool on = *v == i;\n"
            "        const ImVec4 selection = filled_selection ? card_hi : with_alpha(accent, 0.18f);")
        tab_layout = tab_layout.replace("on ? with_alpha(accent, 0.18f) : card", "on ? selection : card")
        tab_layout = tab_layout.replace("on ? accent : muted", "on ? (filled_selection ? text : accent) : muted")
    tab_layout = tab_layout.replace("ImVec4(0.173f, 0.404f, 0.357f, 1)", "card_hi")
    source = source[:tabs] + tab_layout + source[next_widget:]
    android_font = '"/system/fonts/Roboto-Regular.ttf"'
    if android_font not in source:
        source = source.replace('static const char *const faces[] = {',
                                'static const char *const faces[] = {\n#ifdef __ANDROID__\n'
                                f'        {android_font}, "/system/fonts/RobotoStatic-Regular.ttf",\n'
                                '#endif\n        ')
    if "inline bool show_row_explanations" not in source:
        source = source.replace("inline bool two_pane = false;",
                                "inline bool two_pane = false;\ninline bool show_row_explanations = true;")
        source = source.replace("if (explanation && *explanation)",
                                "if (show_row_explanations && explanation && *explanation)")
    theme.write_text(source)
    overlay = root / "runtime/ui/overlay.cpp"
    if overlay.is_file():  # The hosted Java staging pass uses the already-compiled native module.
        shell = overlay.with_name("menu_shell.h")
        menu = shell.read_text(encoding="utf-8")
        if "bool filled_selection" not in menu:
            menu = menu.replace("ImGuiID *ids) {", "ImGuiID *ids, bool filled_selection = false) {", 1)
            menu = menu.replace("ui::tabs_row(p, n, &v)", "ui::tabs_row(p, n, &v, filled_selection)")
            shell.write_text(menu, encoding="utf-8")
        apply_session_hold(overlay)
        apply_quick_menu(overlay)
        apply_compact_quick_menu(overlay)
        apply_quick_style(overlay)
        apply_android_menu_labels(overlay)
        apply_play_palette(overlay)
        # Android-only presentation; no timing, inputs, layout, trophy grading, or rendering-state changes.
        visual = overlay.read_text(encoding="utf-8")
        if 'award ? (vita_android_play_palette ? ui::u32(ui::surface, a * 0.96f) : IM_COL32(22, 36, 56, (int)(a * 245))) : info' not in visual:
            visual = replace_menu_anchor(visual, 'award ? IM_COL32(22, 36, 56, (int)(a * 245)) : info', 'award ? (vita_android_play_palette ? ui::u32(ui::surface, a * 0.96f) : IM_COL32(22, 36, 56, (int)(a * 245))) : info')
        if '#ifdef __ANDROID__\n    snprintf(body, sizeof body, "Preparing %s\'s shaders on this device. Some shaders may still compile during play.", game && *game ? game : "the game");\n#else\n    snprintf(body, sizeof body, "Building %s\'s shaders for this computer, so it plays without pauses. This happens once: later starts are quick.", game && *game ? game : "the game");\n#endif' not in visual:
            visual = replace_menu_anchor(visual, 'snprintf(body, sizeof body, "Building %s\'s shaders for this computer, so it plays without pauses. This happens once: later starts are quick.", game && *game ? game : "the game");', '#ifdef __ANDROID__\n    snprintf(body, sizeof body, "Preparing %s\'s shaders on this device. Some shaders may still compile during play.", game && *game ? game : "the game");\n#else\n    snprintf(body, sizeof body, "Building %s\'s shaders for this computer, so it plays without pauses. This happens once: later starts are quick.", game && *game ? game : "the game");\n#endif')
        overlay.write_text(visual, encoding="utf-8")
        from android import quick_menu_spacing
        quick_menu_spacing.apply(root / "runtime", replace_menu_anchor)
        from android import quick_menu_save
        quick_menu_save.apply(root / "runtime", replace_menu_anchor)
        from android import quick_menu_responsive
        quick_menu_responsive.apply(root / "runtime", replace_menu_anchor)
        apply_android_dialog_fidelity(root)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path)
    root = parser.parse_args().exporter
    apply_native_menu(root)
    if (root / "runtime/ui/overlay.cpp").is_file():
        from android import touch_input
        touch_input.apply(root / "runtime")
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
