"""Add local per-award artwork and grade accents to the Android trophy toast."""

from hosted_android import replace


def install_trophy_notification(root):
    trophy = root / "core/trophy.c"
    overlay = root / "ui/overlay.cpp"
    c = trophy.read_text(encoding="utf-8")
    ui = overlay.read_text(encoding="utf-8")
    if "static void post_trophy_award(" in c:
        return
    c = replace(c, "/* (ctx, handle, id, SceNpTrophyId *platinumId) */", """#ifdef __ANDROID__
extern void overlay_trophy_award(const char *, const char *, double, const char *, int,
    unsigned, const unsigned char *, size_t);
static void post_trophy_award(const Ctx *x, int id, int grade, const char *title,
    const char *fallback, double seconds) {
    char entry[16];
    const uint8_t *data = NULL;
    size_t length = 0;
    snprintf(entry, sizeof entry, "TROP%03d.PNG", id);
    if (!trp_find(x->trp, x->trp_len, entry, &data, &length)) length = 0;
    overlay_trophy_award(title, x->defs[id].name[0] ? x->defs[id].name : fallback,
        seconds, x->id, id, (unsigned)grade, data, length);
}
#endif

/* (ctx, handle, id, SceNpTrophyId *platinumId) */""")
    award = '\t\toverlay_toast_titled(title, x->defs[A2].name[0] ? x->defs[A2].name : "Trophy", 5.0);'
    c = replace(c, award, """#ifdef __ANDROID__
        post_trophy_award(x, (int)A2, g, title, "Trophy", 5.0);
        if (plat >= 0) post_trophy_award(x, plat, 1, "Trophy unlocked (Platinum)", "Platinum", 6.0);
#else
""" + award)
    c = replace(c, '\t\tif (plat >= 0) overlay_toast_titled("Trophy unlocked (Platinum)", x->defs[plat].name[0] ? x->defs[plat].name : "Platinum", 6.0);',
                '\t\tif (plat >= 0) overlay_toast_titled("Trophy unlocked (Platinum)", x->defs[plat].name[0] ? x->defs[plat].name : "Platinum", 6.0);\n#endif')
    ui = replace(ui, "struct Toast { char title[48]; char body[224]; double start, until; };", """static constexpr int trophy_icon_edge = 24;
struct Toast {
    char title[48], body[224]; double start, until;
    char trophy_set[16]; int trophy_id; unsigned trophy_grade;
    int art_w, art_h; unsigned char art[trophy_icon_edge * trophy_icon_edge * 4];
};""")
    ui = replace(ui, 'extern "C" void overlay_toast_titled(const char *title, const char *body, double seconds) {',
                 """static void post_toast(Toast &q, const char *title, const char *body, double seconds) {
    std::snprintf(q.title, sizeof q.title, "%s", title ? title : "");
    std::snprintf(q.body, sizeof q.body, "%s", body ? body : "");
    q.start = 0; q.until = seconds;""").replace(
        """Toast &q = g_toast_q[g_toast_qn++];
\tstd::snprintf(q.title, sizeof q.title, "%s", title ? title : ""); std::snprintf(q.body, sizeof q.body, "%s", body ? body : "");
\tq.start = 0; q.until = seconds;   /* (a duration until taken in) */""",
        "g_toast_q[g_toast_qn++] = q;")
    if "Toast &q = g_toast_q[g_toast_qn++]" in ui:
        raise ValueError("unexpected toast queue layout")
    ui = replace(ui, 'extern "C" void overlay_toast(const char *msg, double seconds)', """extern "C" void overlay_toast_titled(const char *title, const char *body, double seconds) {
    Toast q{};
    post_toast(q, title, body, seconds);
}

#ifdef __ANDROID__
extern "C" void overlay_trophy_award(const char *title, const char *body, double seconds,
        const char *set, int id, unsigned grade, const unsigned char *data, size_t size) {
    Toast q{};
    std::snprintf(q.trophy_set, sizeof q.trophy_set, "%s", set);
    q.trophy_id = id;
    q.trophy_grade = grade <= 4 ? grade : 0;
    static constexpr unsigned char png[] = {137, 80, 78, 71, 13, 10, 26, 10};
    int w = 0, h = 0, n = 0;
    if (data && size >= 24 && size <= 256 * 1024 && !std::memcmp(data, png, sizeof png)
            && stbi_info_from_memory(data, (int)size, &w, &h, &n)
            && w > 0 && h > 0 && w <= 512 && h <= 512) {
        if (auto *pixels = stbi_load_from_memory(data, (int)size, &w, &h, &n, 4)) {
            const int longest = w > h ? w : h;
            q.art_w = 1 + (w * trophy_icon_edge - 1) / longest;
            q.art_h = 1 + (h * trophy_icon_edge - 1) / longest;
            for (int y = 0; y < q.art_h; y++) for (int x = 0; x < q.art_w; x++) {
                const int sx = (2 * x + 1) * w / (2 * q.art_w);
                const int sy = (2 * y + 1) * h / (2 * q.art_h);
                std::memcpy(q.art + 4 * (y * q.art_w + x), pixels + 4 * (sy * w + sx), 4);
            }
            stbi_image_free(pixels);
        }
    }
    post_toast(q, title, body, seconds);
}
#endif

static bool same_toast(const Toast &a, const Toast &b) {
    if (a.trophy_set[0] || b.trophy_set[0])
        return a.trophy_id == b.trophy_id && !std::strcmp(a.trophy_set, b.trophy_set);
    return !std::strcmp(a.title, b.title) && !std::strcmp(a.body, b.body);
}

extern "C" void overlay_toast(const char *msg, double seconds)""")
    ui = replace(ui, "(std::strcmp(g_toasts[k].title, q.title) || std::strcmp(g_toasts[k].body, q.body))", "!same_toast(g_toasts[k], q)")
    ui = replace(ui, "static void build_toasts(float w, float hgt, double t)", """static ImU32 trophy_accent(unsigned grade, float alpha) {
    const int a = (int)(alpha * 255);
    switch (grade) {
        case 1: return IM_COL32(202, 181, 255, a);
        case 2: return IM_COL32(235, 197, 106, a);
        case 3: return IM_COL32(204, 218, 232, a);
        case 4: return IM_COL32(217, 161, 115, a);
        default: return IM_COL32(122, 192, 242, a);
    }
}

static void draw_award_icon(ImDrawList *dl, const Toast &q, ImVec2 at, float size, float alpha, ImU32 accent) {
    if (q.art_w && q.art_h) {
        const float cell = size / (q.art_w > q.art_h ? q.art_w : q.art_h);
        at.x += (size - q.art_w * cell) * 0.5f;
        at.y += (size - q.art_h * cell) * 0.5f;
        for (int y = 0; y < q.art_h; y++) for (int x = 0; x < q.art_w;) {
            const unsigned char *p = q.art + 4 * (y * q.art_w + x);
            int end = x + 1;
            while (end < q.art_w && !std::memcmp(p, q.art + 4 * (y * q.art_w + end), 4)) ++end;
            if (p[3]) {
                dl->AddRectFilled(ImVec2(at.x + x * cell, at.y + y * cell),
                    ImVec2(at.x + end * cell, at.y + (y + 1) * cell),
                    IM_COL32(p[0], p[1], p[2], (int)(p[3] * alpha)));
            }
            x = end;
        }
    } else {
        const ImVec2 mid(at.x + size * 0.5f, at.y + size * 0.5f);
        const float r = size * 0.37f;
        dl->AddQuadFilled(ImVec2(mid.x, mid.y - r), ImVec2(mid.x + r, mid.y),
            ImVec2(mid.x, mid.y + r), ImVec2(mid.x - r, mid.y), accent);
    }
}

static void build_toasts(float w, float hgt, double t)""")
    ui = replace(ui, '\t\tToastTok tok[64];', """        const bool award = q.trophy_set[0] != 0;
        const float icon_size = award ? fs * 2.5f : 0;
        const float icon_space = award ? icon_size + pad : 0;
        const ImU32 award_color = trophy_accent(q.trophy_grade, a);
\t\tToastTok tok[64];""")
    ui = replace(ui, "lx + space + tok[k].w > maxw", "lx + space + tok[k].w > maxw - icon_space")
    ui = replace(ui, "const float cw = widest + 2 * pad + edge, ch = (q.title[0] ? lh : 0) + lines * lh + 2 * pad - (lh - fs);",
                 "const float cw = widest + 2 * pad + edge + icon_space, ch = fmaxf(icon_size, (q.title[0] ? lh : 0) + lines * lh - (lh - fs)) + 2 * pad;")
    ui = replace(ui, "float cy = y + pad, cx = x0 + edge + pad;",
                 """float cy = y + pad, cx = x0 + edge + pad;
        if (award) draw_award_icon(dl, q, ImVec2(cx, y + (ch - icon_size) * 0.5f), icon_size, a, award_color);
        cx += icon_space;""")
    # The Android palette may be applied before or after splitting; keep ordinary notifications unchanged.
    start = ui.index("static void build_toasts(")
    end = ui.index("static void build_pause_banner", start)
    segment = ui[start:end]
    for color in ("IM_COL32(255, 186, 72, (int)(a * 255))", "IM_COL32(255, 196, 92, (int)(a * 255))"):
        existing = "info ? ui::u32(ui::accent, a) : " + color
        if existing in segment:
            segment = replace(segment, existing, "award ? award_color : " + existing)
        else:
            segment = replace(segment, color, "award ? award_color : " + color)
    # Give typed awards the blue base, regardless of the runtime palette toggle.
    base = "IM_COL32(18, 20, 26, (int)(a * 235))"
    themed_base = "info ? ui::u32(ui::surface, a * 0.96f) : " + base
    existing_base = themed_base if themed_base in segment else base
    segment = replace(segment, existing_base, "award ? IM_COL32(22, 36, 56, (int)(a * 245)) : " + existing_base)
    ui = ui[:start] + segment + ui[end:]
    trophy.write_text(c, encoding="utf-8")
    overlay.write_text(ui, encoding="utf-8")

