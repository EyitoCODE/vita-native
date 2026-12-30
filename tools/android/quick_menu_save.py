# Explicit Save for the Android Project Nativ menu; the desktop keeps auto-save.

def checked_merge(s, replace):
    # Saving rewrites the whole file, including settings added by another writer.
    # Never publish a partial merge or clear the pending edits after a short read.
    s = replace(s, "#include <stdio.h>", "#include <stdio.h>\n#include <errno.h>")
    s = replace(s, "static void read_file(", "static int read_file(")
    s = replace(s, "if (!f) return;\n\tchar line[256];",
                "if (!f) return !path[0] || errno == ENOENT;\n\tchar line[256];")
    s = replace(s, "while (fgets(line, sizeof line, f)) {", r"""for (;;) {
        size_t n = 0;
        int ch;
        while ((ch = fgetc(f)) != EOF && ch != '\n') {
            if (!ch || n == sizeof line - 1) { fclose(f); return 0; }
            line[n++] = (char)ch;
        }
        if (ch == EOF && !n) break;
        line[n] = 0;""")
    s = replace(s, "fclose(f);\n}\nstatic void load_into", """int ok = !ferror(f);
    return fclose(f) == 0 && ok;
}
static void load_into""")
    s = replace(s, "struct merged { int n;", "struct merged { int n, overflow;")
    s = replace(s, "if (m->n == MAXLINE) return;", """if (m->n == MAXLINE || strlen(k) >= sizeof m->key[0] || strlen(v) >= sizeof m->val[0]) {
        m->overflow = 1;
        return;
    }""")
    s = replace(s, "read_file(file[layer], merge_in, &m);", """m.overflow = 0;
    if (!read_file(file[layer], merge_in, &m) || m.overflow) return 0;""")
    s = replace(s, '''else { if (j == m.n && m.n < MAXLINE) snprintf(m.key[m.n++], sizeof m.key[0], "%s", tab[i].key); if (j < m.n) snprintf(m.val[j], sizeof m.val[0], "%s", tab[i].val); }''',
                """else {
            if (j == m.n) {
                if (m.n == MAXLINE) return 0;
                memcpy(m.key[m.n++], tab[i].key, sizeof tab[i].key);
            }
            memcpy(m.val[j], tab[i].val, sizeof tab[i].val);
        }""")
    s = replace(s, "if (fclose(f) != 0) return 0;", """int write_error = ferror(f);
    if (fclose(f) != 0 || write_error) return 0;""")
    return s


def apply(runtime, replace):
    pref = runtime / "core/settings.c"
    panel = runtime / "ui/overlay.cpp"
    s = pref.read_text(encoding="utf-8")
    c = panel.read_text(encoding="utf-8")
    if "settings_vita_preview" in s:
        return

    s = checked_merge(s, replace)
    s = replace(s, "static int ntab;", '''static int ntab;
enum { SAVE_NORMAL = 1, SAVE_PREVIEW = 2 };
static _Thread_local int vita_preview;
void settings_vita_preview(int enabled) { vita_preview = enabled != 0; }

static void mark_change(int i, int dirty) {
    if (dirty) tab[i].dirty = vita_preview || tab[i].dirty == SAVE_PREVIEW ? SAVE_PREVIEW : SAVE_NORMAL;
}

int settings_vita_has_preview(void) {
    int found = 0;
    pthread_mutex_lock(&mx);
    for (int i = 0; i < ntab; i++) if (tab[i].dirty == SAVE_PREVIEW) { found = 1; break; }
    pthread_mutex_unlock(&mx);
    return found;
}'''.replace('static int ntab;', 'static int ntab;'))
    # The preview query locks the same mutex as other reads.
    start = s.index("int settings_vita_has_preview")
    end = s.index("static char file[2]", start)
    query = s[start:end]
    s = s[:start] + s[end:]
    s = replace(s, "static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER;",
                "static pthread_mutex_t mx = PTHREAD_MUTEX_INITIALIZER;\n\n" + query.rstrip())
    s = replace(s, "tab[i].gone = 0; tab[i].dirty |= (unsigned char)dirty;", "tab[i].gone = 0; mark_change(i, dirty);")
    s = replace(s, "if (i >= 0) { tab[i].gone = 1; tab[i].dirty = 1; }",
                "if (i >= 0) { tab[i].gone = 1; mark_change(i, 1); }")
    s = replace(s, "any |= tab[i].layer == layer && tab[i].dirty;",
                "any |= tab[i].layer == layer && tab[i].dirty == SAVE_NORMAL;")
    s = replace(s, "if (tab[i].layer != layer || !tab[i].dirty) continue;",
                "if (tab[i].layer != layer || tab[i].dirty != SAVE_NORMAL) continue;")
    s = replace(s, "if (tab[i].layer == layer && tab[i].dirty) tab[i].dirty = 0;",
                "if (tab[i].layer == layer && tab[i].dirty == SAVE_NORMAL) tab[i].dirty = 0;")
    s = replace(s, "int settings_reset_all(const char *const *keep)", '''int settings_vita_commit(void) {
    unsigned char promoted[MAXSET] = {0};
    pthread_mutex_lock(&mx);
    for (int i = 0; i < ntab; i++) {
        if (tab[i].dirty == SAVE_PREVIEW) { promoted[i] = 1; tab[i].dirty = SAVE_NORMAL; }
    }
    int ok = save_layer(GAME, HDR_GAME, NULL);
    ok = save_layer(SHARED, HDR_SHARED, NULL) && ok;
    // A failed write stays a draft and can be retried only through Save.
    if (!ok) for (int i = 0; i < ntab; i++)
        if (promoted[i] && tab[i].dirty == SAVE_NORMAL) tab[i].dirty = SAVE_PREVIEW;
    pthread_mutex_unlock(&mx);
    return ok;
}

int settings_reset_all(const char *const *keep)''')
    c = replace(c, "int settings_save(void);", '''int settings_save(void);
void settings_vita_preview(int enabled);
int settings_vita_has_preview(void);
int settings_vita_commit(void);''')
    pos = "static void save_settings(void);   /* (below) */"
    c = replace(c, pos, pos + '''
static bool vita_explicit_menu(void) {
#ifdef __ANDROID__
    return std::getenv("VITA_NATIVE_PROJECT_MENU") != nullptr;
#else
    return false;
#endif
}
class VitaMenuPreview {
    bool enabled;
public:
    explicit VitaMenuPreview(bool on) : enabled(on) { if (enabled) settings_vita_preview(1); }
    ~VitaMenuPreview() { if (enabled) settings_vita_preview(0); }
    VitaMenuPreview(const VitaMenuPreview&) = delete;
    VitaMenuPreview& operator=(const VitaMenuPreview&) = delete;
};''')
    pin = 'if (g_rebind >= 0 && event->type == SDL_EVENT_KEY_DOWN'
    c = replace(c, pin, '''VitaMenuPreview preview(vita_explicit_menu() && (g_rebind >= 0 || g_pad_rebind >= 0));
    ''' + pin)
    c = replace(c, "static std::atomic<int> vita_menu_hud_pick{0};",
                '''static std::atomic<int> vita_menu_hud_pick{0};
static std::atomic<int> vita_menu_hud_draft{0};
static std::atomic<int> vita_menu_hud_inflight{0};''')
    c = replace(c, "vitaMenuExchange(JNIEnv *, jobject, jint hud) {", '''vitaMenuSaveExchange(JNIEnv *, jobject, jint hud, jboolean acknowledged, jboolean saved) {
    if (acknowledged) {
        int sent = vita_menu_hud_inflight.exchange(0);
        if (saved && sent > 0) vita_menu_hud_draft.compare_exchange_strong(sent, 0);
    }''')
    c = replace(c, "static bool vita_language_expanded;", '''static bool vita_language_expanded;
static bool vita_language_changed;
static char vita_language_previous[16];
static int vita_scale_draft;

static bool vita_menu_dirty() {
    if (settings_vita_has_preview() || vita_scale_draft) return true;
#ifdef __ANDROID__
    return vita_menu_hud_draft.load() != 0;
#else
    return false;
#endif
}
static bool vita_menu_saving() {
#ifdef __ANDROID__
    return vita_menu_hud_inflight.load() != 0;
#else
    return false;
#endif
}

static void vita_commit_menu() {
    if (!settings_vita_commit()) { g_save_failed = true; return; }
    g_save_failed = false;
    if (vita_scale_draft) {
        gfx_gpu_render_scale_request(vita_scale_draft);
        vita_scale_draft = 0;
    }
#ifdef __ANDROID__
    const int hud = vita_menu_hud_draft.load();
    if (hud) {
        vita_menu_hud_inflight.store(hud);
        vita_menu_hud_pick.store(hud);
    }
    if (vita_language_changed) vita_menu_restart_prompt.store(true);
#endif
    vita_language_changed = false;
}

static bool vita_save_button() {
    const float em = ImGui::GetFontSize();
    const char *label = "      Save##vn_commit";
    const bool tapped = ui::primary_button(label);
    const ImVec2 lo = ImGui::GetItemRectMin(), hi = ImGui::GetItemRectMax();
    const float size = em * 0.76f;
    const ImVec2 p(lo.x + ImGui::GetStyle().FramePadding.x, (lo.y + hi.y - size) * 0.5f);
    const ImVec2 q(p.x + size, p.y + size);
    const ImU32 ink = ui::u32(ui::accent_ink);
    auto *dl = ImGui::GetWindowDrawList();
    dl->AddRect(p, q, ink, em * 0.08f, 0, ImMax(1.0f, em * 0.075f));
    dl->AddRectFilled(ImVec2(p.x + size * 0.28f, p.y), ImVec2(q.x - size * 0.18f, p.y + size * 0.36f), ink);
    dl->AddRect(ImVec2(p.x + size * 0.21f, p.y + size * 0.55f), ImVec2(q.x - size * 0.21f, q.y), ink);
    return tapped;
}
''')
    c = replace(c, "const int mode = vita_menu_hud_mode.load();", '''const int live = vita_menu_hud_mode.load();
        const int draft = vita_menu_hud_draft.load();
        const int mode = draft ? draft : live;''')
    c = replace(c, '''                vita_menu_hud_mode.store(modes[selected]);
                vita_menu_hud_pick.store(modes[selected]);''','''                vita_menu_hud_draft.store(modes[selected] == live && !vita_menu_saving() ? 0 : modes[selected]);''')
    c = replace(c, '''#ifdef __ANDROID__
            if (ui::android_quick_rows && !g_save_failed) vita_menu_restart_prompt.store(true);
#endif''','''            if (ui::android_quick_rows) {
                if (!vita_language_changed)
                    snprintf(vita_language_previous, sizeof vita_language_previous, "%s", cur);
                const char *current = v ? game_langs[v - 1].key : "auto";
                vita_language_changed = strcmp(current, vita_language_previous) != 0;
            }''')
    # Scale changes are requested only after Save; the renderer's async persistence cannot bypass the draft.
    pin = "static void page_display(void)"
    c = replace(c, pin, '''static int vita_scale_draft;
static void vita_request_menu_scale(int n) {
    if (!vita_explicit_menu()) { gfx_gpu_render_scale_request(n); return; }
    settings_set_int("render_scale", n);
    vita_scale_draft = n;
}

''' + pin)
    c = replace(c, "static char vita_language_previous[16];\nstatic int vita_scale_draft;", "static char vita_language_previous[16];")
    start = c.index("static void page_display(void)")
    end = c.index("static void page_performance(void)", start)
    disp = c[start:end]
    disp = replace(disp, "int rs = gfx_gpu_render_scale_wanted()", "int rs = vita_scale_draft ? vita_scale_draft : gfx_gpu_render_scale_wanted()")
    disp = replace(disp, "gfx_gpu_render_scale_request(v + 1);", "vita_request_menu_scale(v + 1);")
    disp = replace(disp, "gfx_gpu_render_scale_request(mw);", "vita_request_menu_scale(mw);")
    disp = replace(disp, 'if (mw && mw != rs) { ImGui::SameLine();', 'if (mw && mw != rs) { if (!ui::android_quick_rows) ImGui::SameLine();')
    c = c[:start] + disp + c[end:]
    c = replace(c, "	pages[g_section]();", "    { VitaMenuPreview preview(ui::android_quick_rows); pages[g_section](); }")
    # The explicitly confirmed factory reset stays separate; do not let it overwrite an unsaved draft.
    c = replace(c, 'if (ImGui::Button(ui_tr("help.reset_btn"))) {',
                'if (ImGui::Button(ui_tr("help.reset_btn")) && (!ui::android_quick_rows || !vita_menu_dirty())) {')
    c = replace(c, "const float foot = ImGui::GetFrameHeightWithSpacing() + em * 0.9f",
                '''const bool explicit_save = quick && vita_explicit_menu();
    const bool footer_stack = explicit_save && ImGui::GetContentRegionAvail().x <
            ImGui::CalcTextSize("      Save").x + ImGui::CalcTextSize(quit_label()).x
              + ImGui::GetStyle().FramePadding.x * 4 + em;
    const float foot = ImGui::GetFrameHeightWithSpacing() * (footer_stack ? 2 : 1) + em * 0.9f''')
    c = replace(c, '''if (quick && std::getenv("VITA_NATIVE_PROJECT_MENU"))
        ImGui::SetCursorPosX(ImGui::GetWindowContentRegionMax().x - qw);
    else ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - qw);''','''if (explicit_save) {
        if (vita_menu_dirty() || vita_menu_saving()) {
            ImGui::BeginDisabled(vita_menu_saving());
            if (vita_save_button()) vita_commit_menu();
            ImGui::EndDisabled();
            if (footer_stack) ImGui::SetCursorPosX(ImMax(0.0f, ImGui::GetWindowContentRegionMax().x - qw));
            else ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - qw);
        } else ImGui::SetCursorPosX(ImMax(0.0f, ImGui::GetWindowContentRegionMax().x - qw));
    } else ImGui::SameLine(ImGui::GetWindowContentRegionMax().x - qw);''')
    pref.write_text(s, encoding="utf-8")
    panel.write_text(c, encoding="utf-8")
