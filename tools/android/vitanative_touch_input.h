#ifndef VITANATIVE_TOUCH_INPUT_H
#define VITANATIVE_TOUCH_INPUT_H
#include <string.h>

enum { VN_TOUCH_INACTIVE, VN_TOUCH_AUTOMATIC, VN_TOUCH_SELECTED };

static inline int vn_touch_mode(const char *selected, int last_was_touch) {
    if (!strcmp(selected, "touch")) return VN_TOUCH_SELECTED;
    if ((!strcmp(selected, "auto") || !*selected) && last_was_touch)
        return VN_TOUCH_AUTOMATIC;
    return VN_TOUCH_INACTIVE;
}

/* Explicit Touch keeps its buttons; Automatic honors the configured overlay mode. */
static inline int vn_touch_buttons(int touch_mode, int automatic_overlay, int fallback) {
    return touch_mode == VN_TOUCH_SELECTED
        || (touch_mode == VN_TOUCH_AUTOMATIC && automatic_overlay) || fallback;
}
#endif
