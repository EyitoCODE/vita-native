/* Included by gfx_gpu.c. The compiler runs only in the builder's disposable
 * child. The renderer consumes immutable records, never driver binaries. */
#ifdef __ANDROID__
#include <sys/mman.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <time.h>
#include <jni.h>

#define VITA_SPV_MAGIC 0x31505356u
#define VITA_SPV_LIMIT (128u << 20)
#define VITA_SPV_COUNT 32768u
typedef struct {
    uint32_t magic, count, index, reserved;
    uint64_t checksum;
} VitaSpvHeader;
typedef struct {
    uint32_t hash, offset, size, cube;
    uint64_t source, checksum;
    int frag, samplers, units[16];
    uint32_t reads[8], sa[256];
    SpirvModule module; /* words is always null on disk */
} VitaSpvRecord;

extern int vita_spv_defaults(void);
extern void vita_spv_restore_reads(const uint32_t *bits);

static uint64_t vita_spv_clock(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000 + t.tv_nsec / 1000;
}

/* No SDL, driver or game code runs here. The indexer reads loose and packed GXPs. */
__attribute__((visibility("default")))
int vita_precompile_spirv(const char *app0, const char *scratch, const char *output, int maximum) {
    if (recomp_mem || !app0 || !scratch || !output) return -1;
    const uint64_t deadline = vita_spv_clock() + (maximum ? 300ull : 60ull) * 1000000;
    const uint32_t budget = maximum ? VITA_SPV_LIMIT : (32u << 20);
    const size_t arena = (size_t)1 << 32;
    void *base = mmap(NULL, arena, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
    if (base == MAP_FAILED) return -1;
    recomp_mem = base;
    int result = -1;
    FILE *file = fopen(output, "wb");
    VitaSpvRecord *records = NULL;
    VitaSpvHeader header = { .magic = VITA_SPV_MAGIC };
    if (!file || fwrite(&header, sizeof header, 1, file) != 1) goto done;
    usse_spirv_set_canonical_varyings(1);
    usse_spirv_set_fetch_mode(1);
    if (!vita_spv_defaults()) goto done;
    gxp_index_start(app0, scratch, NULL, 0);
    while (!gxp_index_ready()) {
        if (vita_spv_clock() >= deadline) goto done;
        usleep(20000);
    }
    int total = gxp_index_count();
    if (total <= 0) { result = 0; goto done; }
    if (total > (int)VITA_SPV_COUNT) total = VITA_SPV_COUNT;
    records = calloc((size_t)total, sizeof *records);
    if (!records) goto done;
    const uint32_t addr = 0x100000;
    for (int i = 0; i < total; i++) {
        if (vita_spv_clock() >= deadline) break;
        if (!(i % 128)) { fprintf(stderr, "Shader scan %d/%d\n", i, total); }
        uint32_t hash = gxp_index_hash_at(i), size = 0;
        const uint8_t *bytes = gxp_index_program(hash, &size);
        if (!bytes || size < 128 || size > (1u << 20) || !usse_gxp_sane(bytes, size)) continue;
        memcpy(G(addr), bytes, size);
        UsseProgram *prog = usse_decode_uncached(addr);
        if (!prog) continue;
        if (usse_program_hash(prog) != hash) { usse_program_free(prog); continue; }
        VitaSpvRecord *r = records + header.count;
        memset(r, 0, sizeof *r);
        r->hash = hash;
        r->size = size;
        r->source = hash_bytes(bytes, size);
        r->frag = usse_is_fragment(prog);
        const UsseFragLayout *fl = r->frag ? usse_fragment_layout(prog) : NULL;
        const UsseVertexLayout *vl = r->frag ? NULL : usse_vertex_layout(prog);
        UsseDraw draw = {0};
        usse_setup_registers(prog, &draw, 0, 0);
        for (int k = 0; k < 256; k++) r->sa[k] = draw.sa_unit[k] ? draw.sa_unit[k]-1u : draw.sa[k].u;
        int kind = 0;
        r->cube = usse_spirv_predict_cube(prog, fl, r->sa);
        usse_spirv_key(prog, fl, r->sa, &kind, &r->cube, NULL);
        if (kind != 0) { usse_program_free(prog); continue; }
        SpirvModule m = usse_spirv_translate(prog, vl, fl, r->sa, 16, r->units, &r->samplers, 0, r->cube, 0, NULL);
        usse_program_free(prog);
        if (!m.ok || !m.words || m.nwords < 5 || m.nwords > (1u << 20)) {
            usse_spirv_free(&m);
            continue;
        }
        usse_spirv_sa_read(r->reads);
        long offset = ftell(file);
        if (offset < 0 || offset + 4ull*m.nwords + (header.count+1ull)*sizeof *r > budget) {
            usse_spirv_free(&m);
            break;
        }
        r->offset = (uint32_t)offset;
        r->module = m;
        r->module.words = NULL;
        r->checksum = hash_bytes(m.words, 4ull*m.nwords);
        int ok = fwrite(m.words, 4, m.nwords, file) == m.nwords;
        usse_spirv_free(&m);
        if (!ok) goto done;
        header.count++;
    }
    if (!header.count) { result = 0; goto done; }
    header.index = (uint32_t)ftell(file);
    header.checksum = hash_bytes(records, header.count * sizeof *records);
    if (fwrite(records, sizeof *records, header.count, file) != header.count ||
        fseek(file, 0, SEEK_SET) || fwrite(&header, sizeof header, 1, file) != 1) goto done;
    result = (int)header.count;
done:
    if (file && fclose(file)) result = -1;
    free(records);
    recomp_mem = NULL;
    munmap(base, arena);
    return result;
}

static pthread_once_t vita_spv_once = PTHREAD_ONCE_INIT;
static const unsigned char *vita_spv_data;
static VitaSpvHeader vita_spv_header;
static VitaSpvRecord *vita_spv_records;
static void vita_open_spv(void) {
    const char *path = getenv("VITA_SHADER_ARCHIVE");
    if (!path || !*path) return;
    int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return;
    struct stat st;
    VitaSpvHeader h;
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size > VITA_SPV_LIMIT ||
        read(fd, &h, sizeof h) != sizeof h || h.magic != VITA_SPV_MAGIC ||
        !h.count || h.count > VITA_SPV_COUNT || h.index < sizeof h ||
        h.index + (uint64_t)h.count * sizeof(VitaSpvRecord) != (uint64_t)st.st_size) {
        close(fd); return;
    }
    const void *mapped = mmap(NULL, st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (mapped == MAP_FAILED) return;
    size_t bytes = h.count * sizeof(VitaSpvRecord);
    VitaSpvRecord *records = malloc(bytes);
    if (!records || hash_bytes((const unsigned char *)mapped + h.index, bytes) != h.checksum) {
        free(records); munmap((void *)mapped, st.st_size); return;
    }
    memcpy(records, (const unsigned char *)mapped + h.index, bytes);
    vita_spv_records = records;
    vita_spv_data = mapped;
    vita_spv_header = h;
}

static uint32_t vita_archive_requests, vita_archive_hits;
static uint32_t vita_pipeline_prepared, vita_pipeline_live;
JNIEXPORT jlong JNICALL Java_dev_vitanative_library_GameHud_pipelineCounts(JNIEnv *env, jclass type) {
    (void)env; (void)type;
    uint64_t prepared = __atomic_load_n(&vita_pipeline_prepared, __ATOMIC_RELAXED);
    uint64_t live = __atomic_load_n(&vita_pipeline_live, __ATOMIC_RELAXED);
    return (jlong)((prepared << 32) | live);
}
JNIEXPORT jlong JNICALL Java_dev_vitanative_library_GameHud_shaderCounts(JNIEnv *env, jclass type) {
    (void)env; (void)type;
    uint64_t hits = __atomic_load_n(&vita_archive_hits, __ATOMIC_RELAXED);
    uint64_t requests = __atomic_load_n(&vita_archive_requests, __ATOMIC_RELAXED);
    return (jlong)((hits << 32) | requests);
}

static int vita_cached_spv(const ShaderEntry *e, const UsseProgram *prog, const uint32_t *sa,
                           const UsseVfLayout *vf, SpirvModule *m, int *units, int *nsmp) {
    __atomic_add_fetch(&vita_archive_requests, 1, __ATOMIC_RELAXED);
    if (!e->addr || !sa || vf || e->kind > 0 || e->motion || e->points || e->fzero ||
        e->pcf || e->snap_mask || !vita_spv_defaults()) return 0;
    pthread_once(&vita_spv_once, vita_open_spv);
    uint32_t lo = 0, hi = vita_spv_header.count;
    if (!hi) return 0;
    uint32_t hash = usse_program_hash(prog);
    while (lo < hi) {
        uint32_t mid = lo + (hi-lo)/2;
        if (vita_spv_records[mid].hash < hash) lo = mid + 1; else hi = mid;
    }
    if (lo >= vita_spv_header.count) return 0;
    const VitaSpvRecord *r = vita_spv_records + lo;
    if (r->hash != hash || r->cube != e->cube_mask || r->frag != usse_is_fragment(prog) ||
        r->size < 128 || r->size > (1u<<20) || e->addr > UINT32_MAX-r->size ||
        r->samplers < 0 || r->samplers > 16 || !r->module.ok || r->module.words ||
        r->module.nldst_sa < 0 || r->module.nldst_sa > 8 || r->module.nwords < 5 ||
        r->module.nwords > (1u<<20) || r->offset < sizeof(VitaSpvHeader) ||
        r->offset + 4ull*r->module.nwords > vita_spv_header.index) return 0;
    uint32_t size;
    if (usse_content_hash(e->addr, &size) != hash || size != r->size ||
        hash_bytes(G(e->addr), size) != r->source) return 0;
    for (int i = 0; i < 256; ++i)
        if ((r->reads[i/32] & (1u << (i%32))) && sa[i] != r->sa[i]) return 0;
    size_t bytes = 4ull*r->module.nwords;
    uint32_t *words = malloc(bytes);
    if (!words) return 0;
    memcpy(words, vita_spv_data + r->offset, bytes);
    if (words[0] != 0x07230203 || hash_bytes(words, bytes) != r->checksum) { free(words); return 0; }
    *m = r->module;
    m->words = words;
    *nsmp = r->samplers;
    memcpy(units, r->units, sizeof r->units);
    vita_spv_restore_reads(r->reads);
    __atomic_add_fetch(&vita_archive_hits, 1, __ATOMIC_RELAXED);
    return 1;
}
#endif
