/* Embedded in rt.h. Each indirect branch owns one immutable binding to
 * generated code. Misses still use the calling module's lookup order. */
typedef struct { uint32_t tag; GuestFn fn; } VitaSite;

static inline GuestFn vita_resolve(VitaSite *site, uint32_t addr,
                                   GuestFn (*lookup)(uint32_t)) {
#if defined(RECOMP_TRACE) || defined(RECOMP_VERIFY)
    return lookup(addr);
#else
    /* Normalized addresses are even. Odd tags include address zero.
     * 0 = vacant, 2 = publishing. Readers never spin or read a partial pair. */
    uint32_t tag = __atomic_load_n(&site->tag, __ATOMIC_ACQUIRE);
    if (__builtin_expect(tag == (addr | 1u), 1))
        return site->fn;
    GuestFn fn = lookup(addr);
    if (fn && !tag && __atomic_compare_exchange_n(&site->tag, &tag, 2u, 0,
                                                  __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {
        site->fn = fn;
        __atomic_store_n(&site->tag, addr | 1u, __ATOMIC_RELEASE);
    }
    return fn;
#endif
}
