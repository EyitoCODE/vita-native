"""Integrate Vita Native's Android Touch option into the pinned native runtime."""
from pathlib import Path


def apply(runtime):
    ui = runtime / "ui"
    window, overlay, language = [ui / name for name in ("window.c", "overlay.cpp", "ui_text.c")]
    units = {path: path.read_text(encoding="utf-8") for path in (window, overlay, language)}
    marker = "VITA_NATIVE_TOUCH_INPUT_V1"
    if marker in units[window]:
        if "ctrl.in_touch" not in units[overlay] or "ctrl.in_touch" not in units[language]:
            raise ValueError("Incomplete Android touch integration")
        return

    def change(path, old, new):
        if units[path].count(old) != 1:
            raise ValueError(f"Unsupported Android touch integration anchor in {path.name}: {old.strip()[:90]}")
        units[path] = units[path].replace(old, new, 1)

    change(window, '#include "touch_controls.h"', """#include "touch_controls.h"
#ifdef __ANDROID__
#include "vitanative_touch_input.h"
static int vn_active_touch;
int window_touch_active(void) { return vn_active_touch != VN_TOUCH_INACTIVE; }
#endif""")
    change(window, 'int window_osb_shown(void) { return osb_visible(osb_mode, osb_touch_last, window_gamepad_connected()); }',
           """int window_osb_shown(void) {
    const int visible = osb_visible(osb_mode, osb_touch_last, window_gamepad_connected());
#ifdef __ANDROID__
    return vn_touch_buttons(vn_active_touch, osb_mode == OSB_AUTO, visible);
#else
    return visible;
#endif
}""")
    change(window, 'if (e->type == SDL_EVENT_FINGER_DOWN) osb_touch_last = 1;',
           """if (e->type == SDL_EVENT_FINGER_DOWN) {
        osb_touch_last = 1;
#ifdef __ANDROID__
        kbm_auto = 0;  /* actual touchscreen, not SDL's synthetic mouse event */
#endif
    }""")
    change(window, 'kbm_auto = 1; snprintf(kbm_why, sizeof kbm_why, "the mouse, not captured");',
           """kbm_auto = 1;
#ifdef __ANDROID__
                osb_other_input();
#endif
                snprintf(kbm_why, sizeof kbm_why, "the mouse, not captured");""")
    change(window, 'int on = !strcmp(mode, "kbm") ? 1 : !strcmp(mode, "pad") ? 0 : kbm_auto;',
           """int on = !strcmp(mode, "kbm") ? 1 : !strcmp(mode, "pad") ? 0 : kbm_auto;
            int allow_look_capture = 1;
#ifdef __ANDROID__
            int touch = vn_touch_mode(mode, osb_touch_last);
            if (touch != vn_active_touch) {
                vn_active_touch = touch;
                if (touch) fprintf(stderr, "VITA_NATIVE_TOUCH_INPUT_V1: %s\\n",
                    touch == VN_TOUCH_SELECTED ? "Touch" : "Automatic -> Touch");
                if (!window_osb_shown()) osb_release();
            }
            if (touch) { on = 0; allow_look_capture = 0; }
#endif""")
    change(window, 'int want = (on || (window_raw_look() && !pstv))',
           'int want = allow_look_capture && (on || (window_raw_look() && !pstv))')
    change(language, '\t{"ctrl.in_kbm",',
           '\t{"ctrl.in_touch", "Touch", "Touchscreen"},\n\t{"ctrl.play_with_touch", '
           '"Using the touchscreen. Touch mode keeps on-screen buttons visible.", '
           '"Der Touchscreen ist aktiv. Im Touch-Modus bleiben die Bildschirmtasten sichtbar."},\n\t{"ctrl.in_kbm",')
    change(overlay, 'static void page_controls(void) {',
           '#ifdef __ANDROID__\nextern "C" int window_touch_active(void);\n#endif\nstatic void page_controls(void) {')
    before = units[overlay].index('\t\tui::row(ui_tr("ctrl.play_with"),')
    after = units[overlay].index('\t\tui::row(ui_tr("ctrl.pad_device"),', before)
    desktop = units[overlay][before:after]
    android = """        ui::row(ui_tr("ctrl.play_with"), window_touch_active() ? ui_tr("ctrl.play_with_touch") :
                window_kbm_active() ? ui_tr("ctrl.play_with_kbm") : ui_tr("ctrl.play_with_pad"), note_s("input_mode"));
        {
            static const char *const ids[] = {"auto", "touch", "pad", "kbm"};
            char t0[48], t1[48], t2[48], t3[48], cur[8];
            const char *names[] = {
                tr_suf(ui_tr("ctrl.in_auto"), "##in", t0, sizeof t0),
                tr_suf(ui_tr("ctrl.in_touch"), "##in", t1, sizeof t1),
                tr_suf(ui_tr("common.controller"), "##in", t2, sizeof t2),
                tr_suf(ui_tr("ctrl.in_kbm"), "##in", t3, sizeof t3)
            };
            settings_str("input_mode", "auto", cur, sizeof cur);
            int v = 0;
            for (int i = 0; i < 4; ++i) if (!strcmp(cur, ids[i])) v = i;
            if (ui::segmented(names, 4, &v)) { settings_set_str("input_mode", ids[v]); save_settings(); }
        }
"""
    change(overlay, desktop, "#ifdef __ANDROID__\n" + android + "#else\n" + desktop + "#endif\n")
    for path, content in units.items():
        path.write_text(content, encoding="utf-8")
    header = Path(__file__).with_name("vitanative_touch_input.h")
    (ui / header.name).write_bytes(header.read_bytes())
