# Android-only spacing and additions for the existing Project Nativ menu.

def apply(runtime, replace):
    theme = runtime / "ui/ui_theme.h"
    overlay = runtime / "ui/overlay.cpp"
    c = overlay.read_text(encoding="utf-8")
    t = theme.read_text(encoding="utf-8")
    if "vita_menu_hud_mode" in c:
        return

    t = replace(t, "inline bool segmented(const char *const *labels", '''inline bool android_quick_rows = false;
inline bool segmented(const char *const *labels''')
    start = t.index("inline bool segmented(")
    end = t.index("inline bool toggle(", start)
    choice = replace(t[start:end], "ImVec2(ImGui::GetStyle().ItemSpacing.x * 0.25f, 0)",
                '''android_quick_rows
        ? ImVec2(ImGui::GetFontSize() * 0.34f, ImGui::GetFontSize() * 0.32f)
        : ImVec2(ImGui::GetStyle().ItemSpacing.x * 0.25f, 0)''')
    t = t[:start] + choice + t[end:]
    t = replace(t, 'ImGui::TableSetupColumn("setting", ImGuiTableColumnFlags_WidthStretch, 1.0f);',
                'ImGui::TableSetupColumn("setting", ImGuiTableColumnFlags_WidthStretch, android_quick_rows ? 0.70f : 1.0f);')
    t = replace(t, '''	ImGui::TextUnformatted(label);
	if (note && *note) {   /* (U7: a small muted mark -- "default", "next scene", "after restart") */
		ImGui::SameLine(0, ImGui::GetFontSize() * 0.35f);''', '''	if (android_quick_rows) {
		ImGui::AlignTextToFramePadding();
		ImGui::TextWrapped("%s", label);
	} else ImGui::TextUnformatted(label);
	if (note && *note) {   /* marks stay within their own column */
		const float gap = ImGui::GetFontSize() * 0.35f;
		const float label_room = ImGui::GetContentRegionAvail().x;
		const bool inline_note = !android_quick_rows || (ImGui::CalcTextSize(label).x + gap
		        + ImGui::CalcTextSize(note).x * 0.82f <= label_room);
		if (inline_note) ImGui::SameLine(0, gap);''')
    t = replace(t, '''		ImGui::TextUnformatted(note);
		ImGui::PopStyleColor();''', '''		if (android_quick_rows) ImGui::TextWrapped("%s", note);
		else ImGui::TextUnformatted(note);
		ImGui::PopStyleColor();''')

    pin = "static void page_performance(void) {"
    c = replace(c, pin, '''#ifdef __ANDROID__
#include <jni.h>
// Android owns the HUD and preferences. Only transfer small whitelisted requests.
static std::atomic<int> vita_menu_hud_mode{0};
static std::atomic<int> vita_menu_hud_pick{0};
static std::atomic<bool> vita_menu_restart_prompt{false};
extern "C" JNIEXPORT jint JNICALL
Java_org_projectnativ_app_NativActivity_vitaMenuExchange(JNIEnv *, jobject, jint hud) {
    const int pick = vita_menu_hud_pick.exchange(0);
    if (!pick && hud >= 1 && hud <= 4) vita_menu_hud_mode.store(hud);
    return pick | (vita_menu_restart_prompt.exchange(false) ? 0x100 : 0);
}
#endif
static bool vita_language_expanded;
''' + pin)
    pin = '	ui::row("Record a performance log",'
    c = replace(c, pin, '''#ifdef __ANDROID__
    if (ui::android_quick_rows) {
        static const int modes[] = {1, 4, 2, 3};
        static const char *const labels[] = {"Off##vnhud", "FPS only##vnhud", "Basic##vnhud", "Full##vnhud"};
        const int mode = vita_menu_hud_mode.load();
        if (mode > 0) {
            int selected = 0;
            for (int i = 0; i < 4; i++) if (modes[i] == mode) selected = i;
            ui::row("On-screen stats");
            if (ui::segmented(labels, 4, &selected)) {
                vita_menu_hud_mode.store(modes[selected]);
                vita_menu_hud_pick.store(modes[selected]);
            }
        }
        // The pack's known timing is still authoritative; a display refresh rate is not an FPS patch.
        ui::row("Game timing");
        ImGui::TextWrapped("Uses this game's selected launch timing.");
    }
#endif
''' + pin)
    pin = '	if (!ui::rows_begin("game")) return;'
    c = replace(c, pin, pin + '''
    if (ui::android_quick_rows) {
        ui::row(ui_tr("game.volume"), nullptr, note_flt("volume", P.vol));
        float pct = P.vol * 100.0f;
        ImGui::SetNextItemWidth(-FLT_MIN);
        if (ui::slider_float("##vol", &pct, 0.0f, 100.0f, "%.0f%%")) set_volume(pct / 100.0f);
        ui::row("Volume presets");
        static const char *const presets[] = {"Mute##vp", "25%##vp", "50%##vp", "75%##vp", "100%##vp"};
        int selected = -1;
        for (int i = 0; i < 5; i++) if (fabsf(P.vol - i * 0.25f) < 0.001f) selected = i;
        // The segmented widget needs a focus stop even when the slider is between presets.
        if (ui::nav_by_pad() && selected < 0) selected = (int)(P.vol * 4.0f + 0.5f);
        if (ui::segmented(presets, 5, &selected)) set_volume(selected * 0.25f);
    }''')
    pin = '		if (ui::segmented(names, GAME_LANG_N + 1, &v)) { settings_set_str("game_lang", v ? game_langs[v - 1].key : "auto"); save_settings(); }'
    c = replace(c, pin, '''        if (ui::android_quick_rows) {
            char pick[96];
            snprintf(pick, sizeof pick, "%s###vn_game_lang", v ? game_langs[v - 1].name : ui_tr("set.lang_auto"));
            if (ImGui::Button(pick, ImVec2(-FLT_MIN, 0))) vita_language_expanded = !vita_language_expanded;
            // Draw the arrow so Android font coverage cannot turn it into a missing glyph.
            const float em = ImGui::GetFontSize();
            const ImVec2 lo = ImGui::GetItemRectMin(), hi = ImGui::GetItemRectMax();
            ImGui::RenderArrow(ImGui::GetWindowDrawList(),
                    ImVec2(hi.x - em * 1.4f, (lo.y + hi.y - em) * 0.5f), ui::u32(ui::muted),
                    vita_language_expanded ? ImGuiDir_Up : ImGuiDir_Down, 0.8f);
        }
        if ((!ui::android_quick_rows || vita_language_expanded) && ui::segmented(names, GAME_LANG_N + 1, &v)) {
            settings_set_str("game_lang", v ? game_langs[v - 1].key : "auto");
            save_settings();
            vita_language_expanded = false;
#ifdef __ANDROID__
            if (ui::android_quick_rows && !g_save_failed) vita_menu_restart_prompt.store(true);
#endif
        }''')
    c = replace(c, '''	}	ui::row(ui_tr("game.volume"), nullptr, note_flt("volume", P.vol));
	{ float pct = P.vol * 100.0f; ImGui::SetNextItemWidth(-FLT_MIN); if (ui::slider_float("##vol", &pct, 0.0f, 100.0f, "%.0f%%")) set_volume(pct / 100.0f); }''', '''    }
    if (!ui::android_quick_rows) {
        ui::row(ui_tr("game.volume"), nullptr, note_flt("volume", P.vol));
        float pct = P.vol * 100.0f;
        ImGui::SetNextItemWidth(-FLT_MIN);
        if (ui::slider_float("##vol", &pct, 0.0f, 100.0f, "%.0f%%")) set_volume(pct / 100.0f);
    }''')
    c = replace(c, 'static void page_help(void) {', '''static void page_help(void) {
    if (ui::android_quick_rows && ui::rows_begin("vn_capture")) {
        ui::row("Capture & diagnostics");
        if (ImGui::Button(ui_tr("bar.capture"))) g_want_capture = true;
        ui::rows_end();
    }''')
    c = replace(c, 'if (ImGui::IsWindowAppearing()) open_frames = 0;', 'if (ImGui::IsWindowAppearing()) { open_frames = 0; vita_language_expanded = false; }')
    c = replace(c, 'if (shown_section != g_section) { shown_section = g_section; ui::help_label = nullptr; }',
                'if (shown_section != g_section) { shown_section = g_section; ui::help_label = nullptr; vita_language_expanded = false; }')
    c = replace(c, '''	ui::show_row_explanations = !quick;
	pages[g_section]();
	ui::show_row_explanations = true;''', '''	ui::show_row_explanations = !quick;
    ui::android_quick_rows = quick && std::getenv("VITA_NATIVE_PROJECT_MENU");
    if (ui::android_quick_rows) ImGui::PushStyleVar(ImGuiStyleVar_CellPadding, ImVec2(em * 0.65f, em * 0.70f));
	pages[g_section]();
    if (ui::android_quick_rows) ImGui::PopStyleVar();
    ui::android_quick_rows = false;
	ui::show_row_explanations = true;''')
    c = replace(c, 'if (ImGui::Button(ui_tr(vita_capture_label))) g_want_capture = true;',
                'if (!quick || !std::getenv("VITA_NATIVE_PROJECT_MENU")) { if (ImGui::Button(ui_tr(vita_capture_label))) g_want_capture = true; }')
    c = replace(c, 'ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - qw);',
                '''if (quick && std::getenv("VITA_NATIVE_PROJECT_MENU"))
        ImGui::SetCursorPosX(ImGui::GetWindowContentRegionMax().x - qw);
    else ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - qw);''')
    theme.write_text(t, encoding="utf-8")
    overlay.write_text(c, encoding="utf-8")
