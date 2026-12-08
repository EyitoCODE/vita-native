#include "guest_module.h"

#include <android/log.h>
#include <dlfcn.h>
#include <stdlib.h>

static const VitaNativeGuestModule *guest;

int vitanative_load_guest(void) {
    const char *path = getenv("VITANATIVE_GAME_MODULE");
    if (!path || !*path) path = VITANATIVE_GUEST_FILE;
    void *library = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        __android_log_print(ANDROID_LOG_ERROR, "VitaNativeModule", "Could not load Muramasa: %s", dlerror());
        return 0;
    }
    const VitaNativeGuestModule *api = dlsym(library, "vitanative_guest_v1");
    if (!api || api->abi != VITANATIVE_GUEST_ABI || !api->lookup || !api->import_name || !api->is_arm) {
        __android_log_print(ANDROID_LOG_ERROR, "VitaNativeModule", "Incompatible Muramasa module");
        dlclose(library);
        return 0;
    }
    // Keep the handle open. The guest's firmware constructors register callbacks into the runtime.
    guest = api;
    __android_log_print(ANDROID_LOG_INFO, "VitaNativeModule", "Loaded Muramasa module ABI %u from %s", api->abi, path);
    return 1;
}

GuestFn recomp_lookup(uint32_t addr) {
    return guest ? guest->lookup(addr) : NULL;
}

const char *recomp_import_name(uint32_t addr) {
    return guest ? guest->import_name(addr) : NULL;
}

int recomp_is_arm(uint32_t addr) {
    return guest ? guest->is_arm(addr) : 0;
}
