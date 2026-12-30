/* Build with the Android-integrated runtime/core/settings.c (no Android device needed). */
#define _GNU_SOURCE
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "settings.h"

void settings_vita_preview(int enabled);
int settings_vita_has_preview(void);
int settings_vita_commit(void);

static int contains(const char *path, const char *entry) {
    FILE *file = fopen(path, "r");
    assert(file);
    char line[256];
    int found = 0;
    while (fgets(line, sizeof line, file)) if (!strcmp(line, entry)) found = 1;
    assert(fclose(file) == 0);
    return found;
}

static void check_merge_limits(const char *ini) {
    settings_vita_preview(1);
    settings_set_int("render_scale", 2);
    settings_vita_preview(0);
    // The launcher can change the file after the settings table was loaded.
    for (int count = 200; count <= 201; count++) {
        FILE *f = fopen(ini, "w");
        assert(f);
        for (int i = 0; i < count; i++) fprintf(f, "key%d=old\n", i);
        assert(fclose(f) == 0);
        assert(!settings_vita_commit());
        assert(settings_vita_has_preview());
        assert(contains(ini, count == 200 ? "key199=old\n" : "key200=old\n"));
    }
    const int widths[] = {96, 300};
    for (size_t i = 0; i < sizeof widths / sizeof widths[0]; i++) {
        FILE *f = fopen(ini, "w");
        assert(f);
        fprintf(f, "external=%0*d\nsentinel=original\n", widths[i], 1);
        assert(fclose(f) == 0);
        assert(!settings_vita_commit());
        assert(settings_vita_has_preview());
        assert(contains(ini, "sentinel=original\n"));
    }
    FILE *f = fopen(ini, "w");
    assert(f);
    fputs("sentinel=original\nexternal=", f);
    fputc(0, f);
    fputs("suffix\n", f);
    assert(fclose(f) == 0);
    assert(!settings_vita_commit());
    assert(settings_vita_has_preview());
    assert(contains(ini, "sentinel=original\n"));
    f = fopen(ini, "w");
    assert(f);
    fputs("external=preserved\n", f);
    assert(fclose(f) == 0);
    assert(settings_vita_commit());
    assert(!settings_vita_has_preview());
    assert(contains(ini, "external = preserved\n"));
    assert(contains(ini, "render_scale = 2\n"));
}

int main(void) {
    char folder[] = "/var/tmp/vn-save-test.XXXXXX";
    assert(mkdtemp(folder));
    char ini[256], away[256];
    snprintf(ini, sizeof ini, "%s/settings.ini", folder);
    snprintf(away, sizeof away, "%s-away", folder);
    settings_load(ini);
    settings_set_int("volume", 1);
    assert(settings_save());

    settings_vita_preview(1);
    settings_set_float("volume", 0.5);
    settings_set_str("game_lang", "en_us");
    assert(settings_save());
    settings_vita_preview(0);
    assert(settings_vita_has_preview());
    assert(settings_float("volume", 1) == 0.5);
    settings_set_int("menu_hint_shown", 1);
    assert(settings_save());
    assert(contains(ini, "volume = 1\n"));
    assert(!contains(ini, "game_lang = en_us\n"));
    assert(contains(ini, "menu_hint_shown = 1\n"));

    assert(rename(folder, away) == 0);
    assert(!settings_vita_commit());
    assert(settings_vita_has_preview());
    assert(rename(away, folder) == 0);
    settings_set_int("touch_intro_shown", 1);
    assert(settings_save());
    assert(contains(ini, "volume = 1\n"));
    assert(!contains(ini, "game_lang = en_us\n"));
    assert(settings_vita_commit());
    assert(!settings_vita_has_preview());
    assert(contains(ini, "volume = 0.5\n"));
    assert(contains(ini, "game_lang = en_us\n"));
    assert(contains(ini, "touch_intro_shown = 1\n"));
    check_merge_limits(ini);

    assert(unlink(ini) == 0);
    assert(rmdir(folder) == 0);
    puts("Native settings preview, merge limits, preservation and retry passed.");
}
