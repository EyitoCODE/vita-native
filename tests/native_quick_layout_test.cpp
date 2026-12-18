/* Headless geometry test against the Android-integrated ImGui theme. */
#include <cassert>
#include <cstdio>
#include "ui_theme.h"
extern "C" const char *ui_tr(const char *id) { return id; }

static void layout(float width, float font, bool stacked) {
    ImGui::GetIO().DisplaySize = ImVec2(width, 720);
    ui::apply(font, 1);
    for (int frame = 0; frame < 2; frame++) {
        ImGui::NewFrame();
        ImGui::SetNextWindowPos(ImVec2(0, 0));
        ImGui::SetNextWindowSize(ImVec2(width, 720));
        ImGui::Begin("##geometry", nullptr, ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoSavedSettings);
        const float right = ImGui::GetCursorScreenPos().x + ImGui::GetContentRegionAvail().x;
        ui::android_quick_rows = true;
        const char *tabs[] = {"Display", "Game", "Controls", "Performance", "Help"};
        int tab = 0;
        ui::tabs_row(tabs, 5, &tab, true);
        assert(ImGui::GetItemRectMax().x <= right + 1);
        if (ui::rows_begin("geometry")) {
            assert(ui::quick_rows_stacked == stacked);
            ui::row("An unusually long translated settings label",
                    nullptr, "An unusually long translated status note");
            const auto column = ImGui::GetCursorScreenPos();
            const float control_right = column.x + ImGui::GetContentRegionAvail().x;
            const char *choices[] = {"Auto", "Chinese (Traditional)", "An unusually long controller option", "Off"};
            int selected = 0;
            ui::segmented(choices, 4, &selected);
            assert(ImGui::GetItemRectMax().x <= control_right + 1);
            assert(ImGui::GetItemRectMin().y >= column.y - 1);
            ui::rows_end();
        }
        ui::android_quick_rows = false;
        ImGui::End();
        ImGui::Render();
    }
}

int main() {
    ImGui::CreateContext();
    ImGui::GetIO().IniFilename = nullptr;
    unsigned char *pixels = nullptr;
    int w = 0, h = 0;
    ImGui::GetIO().Fonts->GetTexDataAsRGBA32(&pixels, &w, &h);
    layout(320, 18, true);
    layout(560, 24, true);
    layout(800, 18, false);
    layout(1280, 24, false);
    ImGui::DestroyContext();
    puts("Quick Settings layout reflow passed at four viewport widths.");
}
