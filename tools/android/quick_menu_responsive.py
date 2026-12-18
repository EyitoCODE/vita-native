# Responsive geometry for the Android drawer, keeping its existing style.

def apply(runtime, replace):
    theme = runtime / "ui/ui_theme.h"
    panel = runtime / "ui/overlay.cpp"
    t = theme.read_text(encoding="utf-8")
    c = panel.read_text(encoding="utf-8")
    if "quick_fitted_button(" in t:
        return

    pin = "inline bool tabs_row("
    t = replace(t, pin, '''inline bool quick_fitted_button(const char *label, float width) {
    const float text = ImGui::CalcTextSize(label, nullptr, true).x;
    const float room = ImMax(1.0f, width - ImGui::GetStyle().FramePadding.x * 2);
    const bool smaller = text > room;
    const float height = ImGui::GetFrameHeight();
    if (smaller) ImGui::PushFont(nullptr, ImGui::GetFontSize() * ImClamp(room / text, 0.70f, 1.0f));
    const bool pressed = ImGui::Button(label, ImVec2(width, height));
    if (smaller) ImGui::PopFont();
    return pressed;
}

''' + pin)
    start = t.index(pin)
    end = t.index("\ninline ", start + 1)
    tabs = t[start:end]
    tabs = replace(tabs, "ImVec2(ImGui::GetStyle().ItemSpacing.x * 0.25f, 0)",
                   '''filled_selection ? ImVec2(ImGui::GetFontSize() * 0.32f, ImGui::GetFontSize() * 0.36f)
                    : ImVec2(ImGui::GetStyle().ItemSpacing.x * 0.25f, 0)''')
    tabs = replace(tabs, "float w = ts.x + 2.0f * ImGui::GetStyle().FramePadding.x;",
                   "float w = ts.x + 2.0f * ImGui::GetStyle().FramePadding.x;\n        if (filled_selection) w = ImMin(w, avail);")
    tabs = replace(tabs, "if (ImGui::Button(labels[i]) && !on)",
                   "if ((filled_selection ? quick_fitted_button(labels[i], w) : ImGui::Button(labels[i])) && !on)")
    t = t[:start] + tabs + t[end:]
    start = t.index("inline bool segmented(")
    end = t.index("inline bool toggle(", start)
    seg = t[start:end]
    seg = replace(seg, "const float w = ImGui::CalcTextSize(labels[i], nullptr, true).x + 2.0f * ImGui::GetStyle().FramePadding.x;",
                  "float w = ImGui::CalcTextSize(labels[i], nullptr, true).x + 2.0f * ImGui::GetStyle().FramePadding.x;\n        if (android_quick_rows) w = ImMin(w, avail);")
    seg = replace(seg, "if (ImGui::Button(labels[i]))", "if (android_quick_rows ? quick_fitted_button(labels[i], w) : ImGui::Button(labels[i]))")
    t = t[:start] + seg + t[end:]
    t = replace(t, "inline bool rows_begin(const char *id) {",
                '''inline bool quick_rows_stacked;
inline bool rows_begin(const char *id) {''')
    t = replace(t, '''	if (!ImGui::BeginTable(id, 2, ImGuiTableFlags_BordersInnerH | ImGuiTableFlags_SizingStretchProp | ImGuiTableFlags_PadOuterX)) return false;
	ImGui::TableSetupColumn("setting", ImGuiTableColumnFlags_WidthStretch, android_quick_rows ? 0.70f : 1.0f);
	ImGui::TableSetupColumn("control", ImGuiTableColumnFlags_WidthStretch, 1.15f);''','''    quick_rows_stacked = android_quick_rows && ImGui::GetContentRegionAvail().x < 32 * ImGui::GetFontSize();
	if (!ImGui::BeginTable(id, quick_rows_stacked ? 1 : 2, ImGuiTableFlags_BordersInnerH |
            ImGuiTableFlags_SizingStretchProp | ImGuiTableFlags_PadOuterX)) return false;
	ImGui::TableSetupColumn("setting", ImGuiTableColumnFlags_WidthStretch, android_quick_rows ? 0.70f : 1.0f);
	if (!quick_rows_stacked) ImGui::TableSetupColumn("control", ImGuiTableColumnFlags_WidthStretch, 1.15f);''')
    t = replace(t, '''	ImGui::TableNextColumn();
	r_prev_label = label; r_prev_help = explanation;''','''    if (quick_rows_stacked) ImGui::Dummy(ImVec2(0, ImGui::GetFontSize() * 0.10f));
    else ImGui::TableNextColumn();
	r_prev_label = label; r_prev_help = explanation;''')
    start = c.index("static void build_ui(void)")
    end = c.index("/* ---- the menu bar", start)
    ui = c[start:end]
    ui = replace(ui, "const float em = ImGui::GetFontSize();", '''const float base_em = ImGui::GetFontSize();
    const bool adaptive = quick && vita_explicit_menu();
    // Enlarge the comfortable handheld layout. Keep readable text in short/narrow windows,
    // and reflow settings to one column instead of squeezing a pair of columns.
    const float ratio = ImMin(io.DisplaySize.x / (54 * base_em), io.DisplaySize.y / (31 * base_em));
    if (adaptive) ImGui::PushFont(nullptr, base_em * ImClamp(ratio, 0.93f, 1.09f));
    const float em = ImGui::GetFontSize();''')
    ui = replace(ui, "49 * em", "49 * base_em")
    ui = replace(ui, '''		ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - rw);
		if (ui::primary_button(resume))''','''        float right = ImGui::GetWindowContentRegionMax().x - rw;
        if (adaptive && ImGui::GetItemRectMax().x + em > ImGui::GetWindowPos().x + right)
            ImGui::SetCursorPosX(ImMax(ImGui::GetCursorPosX(), right));
        else ImGui::SameLine(right);
		if (ui::primary_button(resume))''')
    ui = replace(ui, "	ImGui::End();\n}", "	ImGui::End();\n    if (adaptive) ImGui::PopFont();\n}")
    c = c[:start] + ui + c[end:]
    theme.write_text(t, encoding="utf-8")
    panel.write_text(c, encoding="utf-8")
