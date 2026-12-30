/* Android AvPlayer: read-only app0 files or guest file callbacks, with bounded AVC/AAC output.
 * Included by apputil.c in the split Android runtime; other hosts retain their existing stubs.
 * Guest ABI: VitaSDK avplayer.h. Android demux/decode: NDK media APIs.
 */
#include <limits.h>
#include <dlfcn.h>
#include <linux/memfd.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>

#define VN_AV_ERROR 0x806a0001u
#define VN_AV_VIDEO_MAX (1280u * 720u * 3u / 2u)
#define VN_AV_AUDIO_MAX 32768u
#define VN_AV_HANDLES 2u
#define VN_AV_RING 4u
#define VN_AV_FILE_MAX (64u * 1024u * 1024u)
#define VN_AV_READ_SIZE (64u * 1024u)

typedef struct {
    uint32_t user, open, close, read, size;
} VnAvFile;

typedef struct {
    AMediaExtractor *demux;
    AMediaCodec *codec;
    AMediaCodecBufferInfo pending;
    ssize_t index;
    int started, input_end, end, failed, output_seen, video, w, h, stride, slice, color, rate, channels, bits;
    int64_t duration;
} VnTrack;
typedef struct {
    uint32_t handle, callback, user;
    VnAvFile file;
    int autostart, state, count, opening, cancelled, looping;
    uint64_t start, paused;
    VnTrack track[2];
} VnPlayer;
static pthread_mutex_t vn_av_lock = PTHREAD_MUTEX_INITIALIZER;
static VnPlayer vn_players[VN_AV_HANDLES];
static uint32_t vn_av_buffers[VN_AV_HANDLES][2][VN_AV_RING];
static uint32_t vn_av_scratch[VN_AV_HANDLES];
static unsigned vn_av_next[VN_AV_HANDLES][2];
static uint32_t vn_av_handle;

static uint64_t vn_av_now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000u + t.tv_nsec / 1000u;
}
static VnPlayer *vn_player(uint32_t handle) {
    for (unsigned i=0; handle && i<VN_AV_HANDLES; ++i)
        if (vn_players[i].handle == handle) return &vn_players[i];
    return NULL;
}
static void vn_av_event(Cpu *c, uint32_t cb, uint32_t user, unsigned event) {
    if (cb) guest_call4(c, cb, user, event, 0, 0);
}
static void vn_track_close(VnTrack *t) {
    if (t->codec) {
        if (t->started) AMediaCodec_stop(t->codec);
        AMediaCodec_delete(t->codec);
    }
    if (t->demux) AMediaExtractor_delete(t->demux);
    memset(t, 0, sizeof *t);
    t->index = -1;
}
static void vn_av_reset(VnPlayer *p) {
    vn_track_close(&p->track[0]); vn_track_close(&p->track[1]);
    p->state = p->count = 0; p->start = p->paused = 0;
}
/* SceAvPlayerFileReplacement runs on the guest calling thread. The extractor can
 * read on other threads and outlive AddSource, so give it an independent snapshot.
 * No guest code runs under vn_av_lock or on a codec/Binder thread. */
extern GuestFn guest_lookup(uint32_t addr);
static int vn_av_cancelled(const VnPlayer *p) {
    pthread_mutex_lock(&vn_av_lock);
    int cancelled = p->cancelled;
    pthread_mutex_unlock(&vn_av_lock);
    return cancelled;
}
static int vn_av_snapshot(Cpu *c, VnPlayer *p, const VnAvFile *file, uint32_t name, uint32_t buf, off_t *len) {
    GuestFn open_fn = guest_lookup(file->open & ~1u);
    GuestFn close_fn = guest_lookup(file->close & ~1u);
    GuestFn read_fn = guest_lookup(file->read & ~1u);
    GuestFn size_fn = guest_lookup(file->size & ~1u);
    if (!open_fn || !close_fn || !read_fn || !size_fn || c->r[13] < 520) {
        fprintf(stderr, "    AvPlayer: unavailable file callbacks (%#x %#x %#x %#x)\n",
                file->open, file->close, file->read, file->size);
        return -1;
    }
    /* The toolchain still targets API 29. Bionic exports memfd_create from API 30. */
    int (*create_fd)(const char *, unsigned) = dlsym(RTLD_DEFAULT, "memfd_create");
    int fd = create_fd ? create_fd("vn-av", MFD_CLOEXEC) : -1;
    if (fd < 0) return -1;
    if (vn_av_cancelled(p)) { close(fd); return -1; }
    Cpu args = *c;
    args.r[13] = (args.r[13] - 512) & ~7u;
    args.r[14] = 0xfffffffe;
    args.r[0] = file->user;
    Cpu call = args;
    call.r[1] = name;
    open_fn(&call);
    if (call.r[0] != 0) { close(fd); return -1; }
    call = args;
    uint64_t size = 0;
    if (!vn_av_cancelled(p)) {
        size_fn(&call);
        size = ((uint64_t)call.r[1] << 32) | call.r[0];
    }
    uint32_t pos = 0;
    /* readOffset(object, buffer, uint64 position, length): r2:r3 is the
     * offset. The fifth word goes at the aligned callback stack pointer. */
    for (unsigned reads = 0; size <= VN_AV_FILE_MAX && pos < size &&
             reads < 4096 && !vn_av_cancelled(p); ++reads) {
        uint32_t count = (uint32_t)size - pos;
        if (count > VN_AV_READ_SIZE) count = VN_AV_READ_SIZE;
        call = args;
        call.r[1] = buf;
        call.r[2] = pos;
        call.r[3] = 0;
        WR32(call.r[13], count);
        read_fn(&call);
        uint32_t got = call.r[0];
        if (!got || got > count || vn_av_cancelled(p)) break;
        uint32_t done = 0;
        while (done < got) {
            ssize_t n = write(fd, G(buf + done), got - done);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) break;
            done += (uint32_t)n;
        }
        if (done != got) break;
        pos += got;
    }
    call = args;
    close_fn(&call);
    if (!size || pos != size || call.r[0] != 0 || vn_av_cancelled(p) ||
        lseek(fd, 0, SEEK_SET) != 0) {
        fprintf(stderr,"    AvPlayer: callback source incomplete (%u of %llu)\n",pos,(unsigned long long)size);
        close(fd);
        return -1;
    }
    *len = (off_t)size;
    return fd;
}
/* Resolve the trusted app0 mount once per open, then walk only simple relative
 * components using openat and NOFOLLOW. Do not expose host paths or other mounts. */
static int vn_av_open(const char *name, off_t *length) {
    if (!name || strncmp(name, "app0:/", 6) || !name[6] || strnlen(name, PATH_MAX) == PATH_MAX)
        return -1;
    char root[PATH_MAX];
    int n = snprintf(root, sizeof root, "%s/app0", fs_root());
    if (n < 0 || n >= (int)sizeof root) return -1;
    int fd = open(root, O_RDONLY|O_DIRECTORY|O_CLOEXEC);
    const char *seg = name + 6;
    while (fd >= 0) {
        const char *slash = strchr(seg, '/');
        size_t len = slash ? (size_t)(slash-seg) : strlen(seg);
        if (!len || len > NAME_MAX || (len == 1 && *seg == '.') ||
            (len == 2 && !strncmp(seg, "..", 2)) || memchr(seg, ':', len) || memchr(seg, '\\', len)) {
            close(fd); return -1;
        }
        char part[NAME_MAX+1]; memcpy(part, seg, len); part[len] = 0;
        int next = openat(fd, part, O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK|(slash?O_DIRECTORY:0));
        close(fd); fd = next;
        if (!slash) break;
        seg = slash + 1;
    }
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd,&st) || !S_ISREG(st.st_mode) || st.st_size <= 0) { close(fd); return -1; }
    *length=st.st_size;
    return fd;
}
static void vn_av_format(VnTrack *t, AMediaFormat *f) {
    if (!f) return;
    AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_WIDTH, &t->w);
    AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_HEIGHT, &t->h);
    t->stride=t->w; t->slice=t->h;
    AMediaFormat_getInt32(f, "stride", &t->stride);
    AMediaFormat_getInt32(f, "slice-height", &t->slice);
    AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_COLOR_FORMAT, &t->color);
    AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_SAMPLE_RATE, &t->rate);
    AMediaFormat_getInt32(f, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &t->channels);
    t->bits=2; AMediaFormat_getInt32(f, "pcm-encoding", &t->bits);
    AMediaFormat_getInt64(f, AMEDIAFORMAT_KEY_DURATION, &t->duration);
}
static int vn_track_open(VnTrack *t, int fd, off_t len, int video) {
    t->video=video; t->index=-1; t->demux=AMediaExtractor_new();
    if (!t->demux || AMediaExtractor_setDataSourceFd(t->demux,fd,0,len)!=AMEDIA_OK) return -1;
    for (size_t i=0;i<AMediaExtractor_getTrackCount(t->demux);++i) {
        AMediaFormat *f=AMediaExtractor_getTrackFormat(t->demux,i);
        if (!f) continue;
        const char *mime=NULL;
        int match=AMediaFormat_getString(f,AMEDIAFORMAT_KEY_MIME,&mime) && !strcmp(mime,video?"video/avc":"audio/mp4a-latm");
        if (!match) { AMediaFormat_delete(f); continue; }
        vn_av_format(t,f);
        if (video && (t->w<2 || t->h<2 || t->w>1280 || t->h>720 || (t->w&1) || (t->h&1))) {
            AMediaFormat_delete(f); return -1;
        }
        t->codec=AMediaCodec_createDecoderByType(mime);
        int okay=t->codec && AMediaCodec_configure(t->codec,f,NULL,NULL,0)==AMEDIA_OK &&
            AMediaExtractor_selectTrack(t->demux,i)==AMEDIA_OK && AMediaCodec_start(t->codec)==AMEDIA_OK;
        AMediaFormat_delete(f);
        if (!okay) return -1;
        t->started=1;
        return 1;
    }
    return 0;
}
/* Rewind only after complete natural EOS and valid output on each track.
 * A synchronous decoder resumes on flush; no pre-output CSD reset. The
 * existing extractors own the source descriptors (as in nonloop playback).
 * Seek to a fresh suitable boundary, not an arbitrary inter-frame position.
 * If either track cannot rewind, caller resets the entire player.
 * https://developer.android.com/reference/android/media/MediaCodec */
static int vn_av_restart(VnPlayer *p) {
    if(p->count<1 || p->count>2) return 0;
    for(int i=0;i<p->count;i++){
        VnTrack *t=&p->track[i];
        if(!t->demux || !t->codec || !t->started || !t->input_end ||
            !t->end || t->failed || !t->output_seen || t->index>=0) return 0;
    }
    for(int i=0;i<p->count;i++){
        VnTrack *t=&p->track[i];
        if(AMediaExtractor_seekTo(t->demux,0,AMEDIAEXTRACTOR_SEEK_PREVIOUS_SYNC)!=AMEDIA_OK ||
            AMediaExtractor_getSampleTime(t->demux)<0 ||
            (t->video && !(AMediaExtractor_getSampleFlags(t->demux)&AMEDIAEXTRACTOR_SAMPLE_FLAG_SYNC))) return 0;
    }
    for(int i=0;i<p->count;i++){
        VnTrack *t=&p->track[i];
        if(AMediaCodec_flush(t->codec)!=AMEDIA_OK) return 0;
        t->index=-1;t->input_end=t->end=t->failed=t->output_seen=0;
        memset(&t->pending,0,sizeof t->pending);
    }
    p->start=vn_av_now();p->paused=0;
    return 1;
}
static void vn_av_pump(VnTrack *t) {
    if (!t->started || t->end || t->index>=0) return;
    for (unsigned step=0;step<8;++step) {
        if (!t->input_end) {
            ssize_t index=AMediaCodec_dequeueInputBuffer(t->codec,0);
            if (index>=0) {
                size_t cap=0;
                uint8_t *data=AMediaCodec_getInputBuffer(t->codec,index,&cap);
                int64_t pts=AMediaExtractor_getSampleTime(t->demux);
                if (!data || !cap) {t->failed=t->end=1; return;}
                ssize_t n=AMediaExtractor_readSampleData(t->demux,data,cap);
                if (n>=0 && (size_t)n>cap) {t->failed=t->end=1; return;}
                t->input_end=n<0;
                if (AMediaCodec_queueInputBuffer(t->codec,index,0,n<0?0:(size_t)n,pts<0?0:(uint64_t)pts,
                    n<0?AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM:0)!=AMEDIA_OK) {t->failed=t->end=1; return;}
                if (n>=0) AMediaExtractor_advance(t->demux);
            } else if(index!=AMEDIACODEC_INFO_TRY_AGAIN_LATER) {
                t->failed=t->end=1; return;
            }
        }
        ssize_t out=AMediaCodec_dequeueOutputBuffer(t->codec,&t->pending,0);
        if (out>=0) {
            if (t->pending.size>0 && !(t->pending.flags&AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)) {
                t->index=out; return;
            }
            if(AMediaCodec_releaseOutputBuffer(t->codec,out,0)!=AMEDIA_OK) {
                t->failed=t->end=1; return;
            }
            if (t->pending.flags&AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) {t->end=1; return;}
        } else if (out==AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat *f=AMediaCodec_getOutputFormat(t->codec);
            if (f) { vn_av_format(t,f); AMediaFormat_delete(f); }
        } else if(out!=AMEDIACODEC_INFO_TRY_AGAIN_LATER && out!=AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) {
            t->failed=t->end=1; return;
        } else if (step>=1) return;
    }
}
static int vn_av_copy(VnPlayer *p, VnTrack *t, uint32_t output) {
    size_t cap=0;
    uint8_t *src=AMediaCodec_getOutputBuffer(t->codec,t->index,&cap);
    if (!src || t->pending.offset<0 || (size_t)t->pending.offset>cap ||
        (size_t)t->pending.size>cap-(size_t)t->pending.offset) return 0;
    src+=(size_t)t->pending.offset;
    size_t size=(size_t)t->pending.size;
    int track=t->video?0:1;
    if (t->video) {
        if (t->color!=21 || t->w<2 || t->w>1280 || t->h<2 || t->h>720 ||
            (t->w&1) || (t->h&1) || t->stride<t->w || t->slice<t->h ||
            t->stride>4096 || t->slice>4096) return 0;
        size_t chroma=(size_t)t->stride*t->slice;
        if (size<chroma+(size_t)t->stride*(t->h/2-1)+t->w) return 0;
    } else if (t->bits!=2 || t->channels<1 || t->channels>2 || t->rate<8000 ||
               t->rate>96000 || size>VN_AV_AUDIO_MAX || size%(2u*t->channels)) return 0;
    unsigned slot=(unsigned)(p-vn_players), idx=vn_av_next[slot][track]++ % VN_AV_RING;
    uint32_t *buffer=&vn_av_buffers[slot][track][idx];
    if (!*buffer) *buffer=guest_alloc(t->video?VN_AV_VIDEO_MAX:VN_AV_AUDIO_MAX,64);
    uint8_t *dst=G(*buffer);
    if (t->video) {
        for (int y=0;y<t->h;++y) memcpy(dst+(size_t)y*t->w,src+(size_t)y*t->stride,t->w);
        dst+=(size_t)t->w*t->h; src+=(size_t)t->stride*t->slice;
        for (int y=0;y<t->h/2;++y) memcpy(dst+(size_t)y*t->w,src+(size_t)y*t->stride,t->w);
    } else memcpy(dst,src,size);
    memset(G(output),0,32);
    WR32(output,*buffer);
    uint64_t ms=t->pending.presentationTimeUs>0?(uint64_t)t->pending.presentationTimeUs/1000u:0;
    WR32(output+8,(uint32_t)ms); WR32(output+12,(uint32_t)(ms>>32));
    if (t->video) {
        WR32(output+16,t->w); WR32(output+20,t->h);
        float ratio=(float)t->w/(float)t->h;
        memcpy(G(output+24),&ratio,sizeof ratio);
    } else { WR32(output+16,t->channels); WR32(output+20,t->rate); WR32(output+24,(uint32_t)size); }
    memcpy(G(output+28),"ENG",4);
    return 1;
}
static void h_avplayer_init(Cpu *c) {
    if (!A0) {RET(0); return;}
    uint32_t h=0;
    pthread_mutex_lock(&vn_av_lock);
    for (unsigned i=0;i<VN_AV_HANDLES;++i) if (!vn_players[i].handle && !vn_players[i].opening) {
        VnPlayer *p=&vn_players[i];
        p->handle=h=0x41560000u|((++vn_av_handle)&0xffffu);
        p->looping=0;
        p->file=(VnAvFile){RD32(A0+20),RD32(A0+24),RD32(A0+28),RD32(A0+32),RD32(A0+36)};
        p->user=RD32(A0+40); p->callback=RD32(A0+44); p->autostart=RD8(A0+60)!=0;
        break;
    }
    pthread_mutex_unlock(&vn_av_lock); RET(h);
}
static void h_avplayer_add_source(Cpu *c) {
    off_t len=0;
    const char *path=A1?(const char*)G(A1):NULL;
    int ok=0, state=0;
    uint32_t cb=0,user=0;
    uint64_t start=0;
    pthread_mutex_lock(&vn_av_lock);
    VnPlayer *p=vn_player(A0);
    if (!p || !path || p->count || p->opening) {
        pthread_mutex_unlock(&vn_av_lock); RET(VN_AV_ERROR); return;
    }
    uint32_t handle=p->handle;
    VnAvFile file=p->file;
    int custom=file.open || file.close || file.read || file.size;
    unsigned slot=(unsigned)(p-vn_players);
    if (custom && !vn_av_scratch[slot]) vn_av_scratch[slot]=guest_alloc(VN_AV_READ_SIZE,64);
    p->opening=1; p->cancelled=0;
    pthread_mutex_unlock(&vn_av_lock);
    int fd=custom ? vn_av_snapshot(c,p,&file,A1,vn_av_scratch[slot],&len) : vn_av_open(path,&len);
    pthread_mutex_lock(&vn_av_lock);
    p->opening=0;
    if (!p->cancelled && fd>=0) {
        int v=vn_track_open(&p->track[0],fd,len,1);
        int a=v>0?vn_track_open(&p->track[1],fd,len,0):-1;
        if (v>0 && a>=0) {
            if (!a) vn_track_close(&p->track[1]);
            p->count=v+a;
            p->start=vn_av_now(); p->state=p->autostart?3:2;
            state=p->state; start=p->start; cb=p->callback; user=p->user; ok=1;
        } else vn_av_reset(p);
    }
    pthread_mutex_unlock(&vn_av_lock);
    if (fd>=0) close(fd);
    if (ok) {
        if (custom) fprintf(stderr,"    VITA_NATIVE_AVPLAYER_V1: opened callback source (%lld bytes)\n",(long long)len);
        else fprintf(stderr,"    VITA_NATIVE_AVPLAYER_V1: opened %s\n",path);
        vn_av_event(c,cb,user,2);
        if (state==3 && cb) {
            /* READY can call back into the player and stop or close it. */
            pthread_mutex_lock(&vn_av_lock);
            VnPlayer *current=vn_player(handle);
            int still_playing=current && current->state==3 && current->start==start;
            pthread_mutex_unlock(&vn_av_lock);
            if (still_playing) vn_av_event(c,cb,user,3);
        }
    } else fprintf(stderr,"    AvPlayer: %s source rejected (%lld bytes)\n",custom?"callback":"app0",(long long)len);
    RET(ok?0:VN_AV_ERROR);
}
static void vn_av_frame(Cpu *c,int stream) {
    int ok=0;
    pthread_mutex_lock(&vn_av_lock);
    VnPlayer *p=vn_player(A0);
    if (p && p->state==3 && A1 && stream<p->count) {
        VnTrack *t=&p->track[stream]; vn_av_pump(t);
        if (t->index>=0 && (t->pending.presentationTimeUs<=0 ||
            (uint64_t)t->pending.presentationTimeUs<=vn_av_now()-p->start+2000)) {
            ok=vn_av_copy(p,t,A1);
            if(AMediaCodec_releaseOutputBuffer(t->codec,t->index,0)!=AMEDIA_OK) ok=0;
            t->index=-1;
            if (t->pending.flags&AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) t->end=1;
            if(ok) t->output_seen=1;
            if (!ok) { t->failed=t->end=1; fprintf(stderr,"    VITA_NATIVE_AVPLAYER_V1: unsupported decoder output\n"); }
        }
    }
    pthread_mutex_unlock(&vn_av_lock); RET(ok);
}
static void h_avplayer_video(Cpu *c) { vn_av_frame(c,0); }
static void h_avplayer_audio(Cpu *c) { vn_av_frame(c,1); }
static void h_avplayer_active(Cpu *c) {
    uint32_t cb=0,user=0; int active=0;
    pthread_mutex_lock(&vn_av_lock);
    VnPlayer *p=vn_player(A0);
    if (p && p->state==3) {
        VnTrack *v=&p->track[0], *a=&p->track[1];
        vn_av_pump(v);
        if(p->count>1) vn_av_pump(a); /* pending PCM stays queued for GetAudioData */
        int64_t span=v->duration>a->duration?v->duration:a->duration;
        int drained=v->end && (p->count<2 || a->end);
        int timed_out=span>0 && vn_av_now()-p->start>(uint64_t)span+500000;
        if (drained || timed_out) {
            int natural=drained && v->input_end && !v->failed &&
                (p->count<2 || (a->input_end && !a->failed));
            if (natural && p->looping && vn_av_restart(p)) {
                pthread_mutex_unlock(&vn_av_lock); RET(1); return;
            }
            cb=p->callback; user=p->user; vn_av_reset(p);
            fprintf(stderr,"    VITA_NATIVE_AVPLAYER_V1: finished\n");
        }
    }
    if (p) active=(p->state==3 || p->state==4);
    pthread_mutex_unlock(&vn_av_lock); if(cb) vn_av_event(c,cb,user,1); RET(active);
}
static void h_avplayer_count(Cpu *c) {
    pthread_mutex_lock(&vn_av_lock); VnPlayer *p=vn_player(A0); int n=p?p->count:0;
    pthread_mutex_unlock(&vn_av_lock); RET(n);
}
static void h_avplayer_info(Cpu *c) {
    int ok=0; pthread_mutex_lock(&vn_av_lock);
    VnPlayer *p=vn_player(A0);
    if (p && A1<(unsigned)p->count && A2) {
        VnTrack *t=&p->track[A1]; uint32_t o=A2;
        memset(G(o),0,40); WR32(o,A1);
        if (t->video) {
            WR32(o+8,t->w); WR32(o+12,t->h);
            float ratio=(float)t->w/(float)t->h; memcpy(G(o+16),&ratio,4);
        } else { WR32(o+8,t->channels); WR32(o+12,t->rate); }
        memcpy(G(o+20),"ENG",4);
        uint64_t ms=t->duration>0?(uint64_t)t->duration/1000u:0;
        WR32(o+24,(uint32_t)ms); WR32(o+28,(uint32_t)(ms>>32)); ok=1;
    }
    pthread_mutex_unlock(&vn_av_lock); RET(ok?0:VN_AV_ERROR);
}
static void h_avplayer_enable(Cpu *c) {
    pthread_mutex_lock(&vn_av_lock); VnPlayer *p=vn_player(A0);
    int ok=p && A1<(unsigned)p->count;
    pthread_mutex_unlock(&vn_av_lock); RET(ok?0:VN_AV_ERROR);
}
static void vn_av_change(Cpu *c,int req) {
    uint32_t cb=0,user=0; int event=0,ok=0;
    pthread_mutex_lock(&vn_av_lock); VnPlayer *p=vn_player(A0);
    if (p) {
        if (req==0 || req==1) {
            if (p->opening) p->cancelled=1;
            if (p->state) event=1;
            vn_av_reset(p); if (req==0) p->handle=0; ok=1;
        } else if (req==4 && p->state==3) {
            p->paused=vn_av_now(); p->state=4; event=4; ok=1;
        } else if (req==3 && (p->state==2 || p->state==4 || p->state==3)) {
            if (p->state==2) p->start=vn_av_now();
            if (p->state==4) p->start+=vn_av_now()-p->paused;
            if (p->state!=3) event=3;
            p->state=3; ok=1;
        }
        if (event) { cb=p->callback; user=p->user; }
    }
    pthread_mutex_unlock(&vn_av_lock);
    if (event) vn_av_event(c,cb,user,(unsigned)event);
    RET(ok?0:VN_AV_ERROR);
}
static void h_avplayer_loop(Cpu *c) {
    pthread_mutex_lock(&vn_av_lock); VnPlayer *p=vn_player(A0);
    int ok=p!=NULL;
    if (p) p->looping=A1!=0;
    pthread_mutex_unlock(&vn_av_lock); RET(ok?0:VN_AV_ERROR);
}
static void h_avplayer_start(Cpu *c) { vn_av_change(c,3); }
static void h_avplayer_pause(Cpu *c) { vn_av_change(c,4); }
static void h_avplayer_stop(Cpu *c) { vn_av_change(c,1); }
static void h_avplayer_close(Cpu *c) { vn_av_change(c,0); }
static void h_avplayer_time(Cpu *c) {
    pthread_mutex_lock(&vn_av_lock); VnPlayer *p=vn_player(A0);
    uint64_t ms=p && p->state>=3?((p->state==4?p->paused:vn_av_now())-p->start)/1000:0;
    pthread_mutex_unlock(&vn_av_lock); c->r[0]=(uint32_t)ms; c->r[1]=(uint32_t)(ms>>32);
}
static void h_avplayer_no_stream(Cpu *c) { RET(VN_AV_ERROR); }
