/* Private Android handoff. Java validates the installation, generation, profile
 * and one-use ticket. This layer checks the byte protocol, never grants access. */
#ifndef VITA_EXEC_BRIDGE_H
#define VITA_EXEC_BRIDGE_H
#include <stdint.h>
#include <string.h>
#include <pthread.h>

#define VN_EXEC_PROGRAM "ffx_phyreApp.self"
#define VN_EXEC_LIBRARY "libvitanative_pcse00293_engine.so"
#define VN_EXEC_TITLE "PCSE00293"
enum { VN_EXEC_COUNT = 64, VN_EXEC_TEXT = 1024 };
typedef struct {
    uint8_t bytes[VN_EXEC_TEXT + VN_EXEC_COUNT];
    size_t size, count;
} VnExecArgs;

static inline int vn_exec_push(VnExecArgs *args, uint8_t value) {
    if (args->size == sizeof args->bytes || args->count >= VN_EXEC_COUNT ||
        (value && args->size - args->count >= VN_EXEC_TEXT)) return 0;
    args->bytes[args->size++] = value;
    args->count += !value;
    return 1;
}

static inline int vn_exec_hex(char ch) {
    if (ch >= '0' && ch <= '9') return ch - '0';
    if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
    return -1;
}

static inline int vn_exec_start(VnExecArgs *out, const char *module, const char *title,
                                const char *engine, const char *hex) {
    const char *slash = module ? strrchr(module, '/') : NULL;
    int secondary = module && !strcmp(slash ? slash + 1 : module, VN_EXEC_LIBRARY);
    *out = (VnExecArgs){0};
    if (!secondary) return !engine && !hex;
    if (!slash || module[0] != '/' || !title || strcmp(title, VN_EXEC_TITLE) ||
        !engine || strcmp(engine, "1") || !hex) return 0;
    VnExecArgs args = {0};
    while (*hex) {
        int a = vn_exec_hex(*hex++), b = vn_exec_hex(*hex++);
        if (a < 0 || b < 0 || !vn_exec_push(&args, (uint8_t)((a << 4) | b))) return 0;
    }
    if (args.size && args.bytes[args.size - 1]) return 0;
    *out = args;
    return 1;
}

/* Copy only inside a mapped guest region. Read each guest byte once. */
typedef size_t (*VnExecRange)(uint32_t address);
static inline int vn_exec_pack(VnExecArgs *args, const uint8_t *mem, uint32_t argv,
                               VnExecRange available) {
    *args = (VnExecArgs){0};
    if (!argv) return 1;
    for (;;) {
        if (argv > UINT32_MAX - 3 || available(argv) < 4) return 0;
        uint32_t addr;
        memcpy(&addr, mem + argv, 4);
        if (!addr) return 1;
        if (args->count >= VN_EXEC_COUNT || argv > UINT32_MAX - 4) return 0;
        argv += 4;
        size_t left = available(addr);
        for (;;) {
            if (!left--) return 0;
            uint8_t value = mem[addr];
            if (!vn_exec_push(args, value)) return 0;
            if (!value) break;
            if (addr == UINT32_MAX) return 0;
            addr++;
        }
    }
}

/* One process, one requester. Reserve before dispatch so even an inline
 * rejection cannot get lost. Only the requesting thread returns to idle. */
typedef struct {
    pthread_mutex_t lock;
    pthread_cond_t changed;
    enum { VN_IDLE, VN_REQUESTED, VN_ABORTED } state;
} VnExecGate;
#define VN_EXEC_GATE { PTHREAD_MUTEX_INITIALIZER, PTHREAD_COND_INITIALIZER, VN_IDLE }

static inline int vn_exec_begin(VnExecGate *gate) {
    pthread_mutex_lock(&gate->lock);
    int idle = gate->state == VN_IDLE;
    if (idle) gate->state = VN_REQUESTED;
    pthread_mutex_unlock(&gate->lock);
    return idle;
}
static inline void vn_exec_abort(VnExecGate *gate) {
    pthread_mutex_lock(&gate->lock);
    if (gate->state == VN_REQUESTED) {
        gate->state = VN_ABORTED;
        pthread_cond_signal(&gate->changed);
    }
    pthread_mutex_unlock(&gate->lock);
}
static inline void vn_exec_wait(VnExecGate *gate, int accepted) {
    pthread_mutex_lock(&gate->lock);
    while (accepted && gate->state == VN_REQUESTED)
        pthread_cond_wait(&gate->changed, &gate->lock);
    gate->state = VN_IDLE;
    pthread_mutex_unlock(&gate->lock);
}
#endif
