#ifdef __ANDROID__
#include <pthread.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>

typedef struct {
    uint32_t side;
    const uint8_t *raw, *decoded;
} VitaTexture;
static VitaTexture vita_entries[512];
static unsigned vita_entry_count;
static pthread_once_t vita_archive_once = PTHREAD_ONCE_INIT;

static void vita_texture_open(void) {
    const char *path = getenv("VITA_TEXTURES");
    if (!path) return;
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    struct stat st;
    if (fstat(fd, &st) || st.st_size < 8 || st.st_size > (64 << 20)) {
        close(fd);
        return;
    }
    size_t left = st.st_size;
    const uint8_t *p = mmap(NULL, left, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (p == MAP_FAILED) return;
    while (left >= 8 && vita_entry_count < 512) {
        uint32_t w, n;
        memcpy(&w, p, 4);
        memcpy(&n, p + 4, 4);
        if (w < 64 || w > 1024 || n != w*w*4 || left < 8 + 2*n) break;
        vita_entries[vita_entry_count++] = (VitaTexture){w, p+8, p+8+n};
        p += 8 + 2*n;
        left -= 8 + 2*n;
    }
}

typedef struct {
    const uint8_t *src;
    uint8_t *dst;
    unsigned width, begin, end;
} VitaRows;

static unsigned vita_spread(unsigned v) {
    v = (v | v << 8) & 0x00ff00ffu;
    v = (v | v << 4) & 0x0f0f0f0fu;
    v = (v | v << 2) & 0x33333333u;
    return (v | v << 1) & 0x55555555u;
}
static void *vita_rows(void *arg) {
    const VitaRows *r = arg;
    for (unsigned y = r->begin; y < r->end; ++y) {
        unsigned row = vita_spread(y);
        for (unsigned x = 0; x < r->width; ++x)
            memcpy(r->dst + 4*(y*r->width+x), r->src + 4*(row | (vita_spread(x)<<1)), 4);
    }
    return NULL;
}

static void *vita_lower_rows(void *arg) {
    const VitaRows *r = arg;
    unsigned side = r->width;
    for (unsigned y = 0; y < side; ++y) {
        unsigned row = vita_spread(y);
        for (unsigned x = 0; x < side; ++x) {
            unsigned i = 4*(row | (vita_spread(x)<<1));
            unsigned o = 4*(y*side*2+x);
            memcpy(r->dst + o, r->src + i, 4);
            memcpy(r->dst + o + 4*side, r->src + i + 4*side*side, 4);
        }
    }
    return NULL;
}

// One reusable worker. A concurrent decoder uses the local path rather than
// waiting behind an unrelated upload. The worker retires after an idle second.
static pthread_mutex_t vita_decode_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t vita_wake = PTHREAD_COND_INITIALIZER;
static pthread_cond_t vita_done = PTHREAD_COND_INITIALIZER;
static VitaRows *vita_pending;
static int vita_alive, vita_busy;

static void *vita_decode_loop(void *unused) {
    (void)unused;
    pthread_mutex_lock(&vita_decode_lock);
    for (;;) {
        while (!vita_pending) {
            struct timespec until;
            clock_gettime(CLOCK_REALTIME, &until);
            ++until.tv_sec;
            if (pthread_cond_timedwait(&vita_wake, &vita_decode_lock, &until) && !vita_pending) {
                vita_alive = 0;
                pthread_mutex_unlock(&vita_decode_lock);
                return NULL;
            }
        }
        VitaRows *job = vita_pending;
        pthread_mutex_unlock(&vita_decode_lock);
        vita_lower_rows(job);
        pthread_mutex_lock(&vita_decode_lock);
        vita_pending = NULL;
        pthread_cond_signal(&vita_done);
    }
}

static int vita_dispatch(VitaRows *job) {
    if (pthread_mutex_trylock(&vita_decode_lock)) return 0;
    if (!vita_alive) {
        pthread_t thread;
        if (!pthread_create(&thread, NULL, vita_decode_loop, NULL)) {
            pthread_detach(thread);
            vita_alive = 1;
        }
    }
    int accepted = vita_alive && !vita_busy;
    if (accepted) {
        vita_busy = 1;
        vita_pending = job;
        pthread_cond_signal(&vita_wake);
    }
    pthread_mutex_unlock(&vita_decode_lock);
    return accepted;
}

static int vita_swizzled(const GfxTexture *t, uint8_t *out) {
    unsigned w = t->width;
    if (w != t->height || w < 64 || w > 2048 || (w & (w-1)) ||
            (t->u_mode & 0x30) != 0x10 || t->data > UINT32_MAX - 4*w*w) return 0;
    pthread_once(&vita_archive_once, vita_texture_open);
    const uint8_t *src = (const uint8_t *)G(t->data);
    for (unsigned i = 0; i < vita_entry_count; ++i) {
        const VitaTexture *e = &vita_entries[i];
        if (e->side == w && !memcmp(e->raw, src, 4*w*w)) {
            memcpy(out, e->decoded, 4*w*w);
            return 1;
        }
    }
    VitaRows first = {src, out, w, 0, w};
    // Worker owns a snapshot, never touches fault-tracked guest memory.
    if (w >= 512) {
        size_t half = 2*w*w;
        uint8_t *copy = malloc(half);
        if (copy) {
            // The lower half of the image consists of Morton quadrants 1 and 3.
            memcpy(copy, src + half/2, half/2);
            memcpy(copy + half/2, src + half + half/2, half/2);
            VitaRows other = {copy, out + half, w/2, 0, w/2};
            if (vita_dispatch(&other)) {
                first.end = w/2;
                vita_rows(&first);
                pthread_mutex_lock(&vita_decode_lock);
                while (vita_pending) pthread_cond_wait(&vita_done, &vita_decode_lock);
                vita_busy = 0;
                pthread_mutex_unlock(&vita_decode_lock);
                free(copy);
                return 1;
            }
            free(copy);
        }
    }
    vita_rows(&first);
    return 1;
}
#endif
