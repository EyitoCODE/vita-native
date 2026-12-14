/* A taller linear texture can include a render target followed by ordinary guest
 * rows. Preserve those rows, even when the game samples outside the viewport.
 * Never mark the target clean: other CPU consumers still need its pending writes. */
static TexEntry *vita_padded_view(const GfxTexture *tex, TargetEntry *t, int snapshot) {
    if (!t || t->addr != tex->data || !t->addr || t->type || t->sx != 1 || t->sy != 1 ||
        (t->kind != TK_U8 && t->kind != TK_U8S) ||
        (tex->format & ~0x30000u) != 0x0c000000u || (tex->u_mode & 0x30) ||
        tex->width != t->width || !t->width || (t->width & 7) || !t->height ||
        tex->height <= t->height || gfx_texture_levels(tex) != 1 ||
        (!snapshot && (t->cpu_dirty || !t->gpu_dirty)) || getenv("VITA_DISABLE_PADDED_VIEW")) return 0;
    GfxTarget target = target_entry_as_gfx(t);
    if (!target_raw_ok(t, &target)) return 0;
    const uint64_t size = (uint64_t)t->width * tex->height * 4;
    if (size > UINT32_MAX - tex->data || tex_span(tex) != size) return 0;
    for (int i = 0; i < ntargets; ++i) {
        TargetEntry *other = &targets[i];
        if (other == t || !other->color || !other->gpu_dirty || other->addr >= tex->data + size) continue;
        GfxTarget alias = target_entry_as_gfx(other);
        if (other->addr + (uint64_t)gfx_target_bpp(&alias) * other->width * other->height > tex->data)
            return 0;
    }
    const uint32_t prefix = 4u * t->width * t->height;
    const uint32_t bytes = (uint32_t)size - prefix;
    const void *tail = G(tex->data + prefix);
    const uint64_t hash = hash_bytes(tail, bytes);
    TexEntry *v = view_entry(tex, kind_format(t->kind), 1, 1);
    if (!v || !v->tex) return 0;
    v->vfilt = tex->min_filter || tex->mag_filter;
    v->vlinear = t->kind == TK_U8S;
    const uint64_t generation = snapshot ? t->snap_gen : t->gen;
    const int tag = snapshot ? 3 : 2;
    const int reuse = v->view_src == t && v->view_depth == tag && v->span == bytes;
    const int upload = !reuse || v->chash != hash;
    const int copy_prefix = !reuse || v->view_gen != generation;
    if (!upload && !copy_prefix) return v;
    batch_retire(v->tex, "padded view changed");
    if (copy_prefix && !snapshot && t == scene_entry) batch_flush("padded live target");
    SDL_GPUCommandBuffer *cmd = SDL_AcquireGPUCommandBuffer(gpu());
    if (!cmd) return 0;
    uint32_t offset = 0;
    if (upload) {
        uint8_t *map = tring_begin(bytes, &offset);
        if (!map) { SDL_CancelGPUCommandBuffer(cmd); return 0; }
        memcpy(map + offset, tail, bytes);
    }
    SDL_GPUCopyPass *cp = SDL_BeginGPUCopyPass(cmd);
    if (!cp) {
        if (upload) SDL_UnmapGPUTransferBuffer(gpu(), tring_map_buffer());
        SDL_CancelGPUCommandBuffer(cmd);
        return 0;
    }
    SDL_GPUTextureLocation from = { .texture = snapshot ? t->snap : t->color };
    SDL_GPUTextureLocation to = { .texture = v->tex };
    if (copy_prefix) SDL_CopyGPUTextureToTexture(cp, &from, &to, t->width, t->height, 1, false);
    if (upload) {
        SDL_GPUTextureTransferInfo src = { .transfer_buffer = tring_map_buffer(), .offset = offset,
            .pixels_per_row = t->width, .rows_per_layer = tex->height - t->height };
        SDL_GPUTextureRegion dst = { .texture = v->tex, .y = t->height, .w = t->width,
            .h = tex->height - t->height, .d = 1 };
        SDL_UploadToGPUTexture(cp, &src, &dst, false);
    }
    SDL_EndGPUCopyPass(cp);
    if (upload) tring_end(cmd, offset, offset + bytes);
    else if (!SDL_SubmitGPUCommandBuffer(cmd)) return 0;
    v->view_src = t; v->view_gen = generation; v->view_depth = tag;
    v->span = bytes; v->chash = hash;
    return v;
}
