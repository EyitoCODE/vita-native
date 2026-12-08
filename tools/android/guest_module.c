#include "guest_module.h"

extern int recomp_is_arm(uint32_t addr);

__attribute__((visibility("default")))
const VitaNativeGuestModule vitanative_guest_v1 = {
    VITANATIVE_GUEST_ABI, recomp_lookup, recomp_import_name, recomp_is_arm
};
