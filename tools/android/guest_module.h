#ifndef VITANATIVE_GUEST_MODULE_H
#define VITANATIVE_GUEST_MODULE_H

#include "rt.h"

#define VITANATIVE_GUEST_ABI 1
#define VITANATIVE_GUEST_FILE "libvitanative_muramasa.so"

/* The host checks this interface version before it calls into the loaded guest. */
typedef struct {
    uint32_t abi;
    GuestFn (*lookup)(uint32_t addr);
    const char *(*import_name)(uint32_t addr);
    int (*is_arm)(uint32_t addr);
} VitaNativeGuestModule;

#endif
