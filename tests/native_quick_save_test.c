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

    assert(unlink(ini) == 0);
    assert(rmdir(folder) == 0);
    puts("Native settings stayed in preview until Save; failed Save could retry.");
}
