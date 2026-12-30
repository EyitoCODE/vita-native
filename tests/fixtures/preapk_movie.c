/* Exercise the actual AvPlayer bridge with a deterministic NDK substitute.
 * The fixed payload below is a synthetic sample, not a real H.264/AAC decode. */
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define AMEDIA_OK 0
#define AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED -2
#define AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED -3
#define AMEDIACODEC_INFO_TRY_AGAIN_LATER -1
#define AMEDIAEXTRACTOR_SEEK_PREVIOUS_SYNC 0
#define AMEDIAEXTRACTOR_SAMPLE_FLAG_SYNC 1
#define AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM 4
#define AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG 2
#define AMEDIAFORMAT_KEY_WIDTH "width"
#define AMEDIAFORMAT_KEY_HEIGHT "height"
#define AMEDIAFORMAT_KEY_COLOR_FORMAT "color"
#define AMEDIAFORMAT_KEY_SAMPLE_RATE "rate"
#define AMEDIAFORMAT_KEY_CHANNEL_COUNT "channels"
#define AMEDIAFORMAT_KEY_DURATION "duration"
#define AMEDIAFORMAT_KEY_MIME "mime"
typedef struct { int sample; } AMediaExtractor;
typedef struct { int video; } AMediaFormat;
typedef struct { int video, format, queued, eos, late; uint8_t data[32]; } AMediaCodec;
typedef struct { int32_t offset, size; int64_t presentationTimeUs; uint32_t flags; } AMediaCodecBufferInfo;
static int open_extractors, open_codecs, invalid_color, fail_source, video_only, audio_late, bad_dequeue, bad_release;
static int fail_seek, fail_flush, bad_sync, bad_pts, seeks, flushes;
static uint64_t time_us;

static AMediaExtractor *AMediaExtractor_new(void) {
    ++open_extractors;
    return calloc(1,sizeof(AMediaExtractor));
}
static void AMediaExtractor_delete(AMediaExtractor *x) {--open_extractors; free(x);}
static int AMediaExtractor_setDataSourceFd(AMediaExtractor *x,int fd,off_t off,off_t len) {
    char bytes[4];
    (void)x;
    return !fail_source && len==4 && pread(fd,bytes,4,off)==4 && !memcmp(bytes,"VN01",4) ? 0 : -1;
}
static size_t AMediaExtractor_getTrackCount(AMediaExtractor *x) {(void)x; return video_only?1:2;}
static AMediaFormat *AMediaExtractor_getTrackFormat(AMediaExtractor *x,size_t idx) {
    (void)x;
    AMediaFormat *f=calloc(1,sizeof *f);
    f->video=idx==0;
    return f;
}
static int AMediaExtractor_selectTrack(AMediaExtractor *x,size_t idx) {(void)x; return idx<2?0:-1;}
static int64_t AMediaExtractor_getSampleTime(AMediaExtractor *x) {return x->sample?-1:25000;}
static ssize_t AMediaExtractor_readSampleData(AMediaExtractor *x,uint8_t *d,size_t len) {
    if (x->sample || !len) return -1;
    d[0]=17;
    return 1;
}
static void AMediaExtractor_advance(AMediaExtractor *x) {++x->sample;}
static int AMediaExtractor_seekTo(AMediaExtractor *x,int64_t pts,int mode) {
    ++seeks;
    if(fail_seek || pts || mode!=AMEDIAEXTRACTOR_SEEK_PREVIOUS_SYNC)return -1;
    x->sample=bad_pts?1:0;return 0;
}
static unsigned AMediaExtractor_getSampleFlags(AMediaExtractor *x) {(void)x;return bad_sync?0:AMEDIAEXTRACTOR_SAMPLE_FLAG_SYNC;}

static int AMediaFormat_getString(AMediaFormat *f,const char *key,const char **p) {
    if (strcmp(key,"mime")) return 0;
    *p=f->video?"video/avc":"audio/mp4a-latm";
    return 1;
}
static int AMediaFormat_getInt32(AMediaFormat *f,const char *key,int32_t *p) {
    if (f->video && (!strcmp(key,"width") || !strcmp(key,"height"))) *p=2;
    else if (f->video && !strcmp(key,"color")) *p=invalid_color?19:21;
    else if (!f->video && !strcmp(key,"rate")) *p=48000;
    else if (!f->video && !strcmp(key,"channels")) *p=2;
    else return 0;
    return 1;
}
static int AMediaFormat_getInt64(AMediaFormat *f,const char *key,int64_t *p) {
    (void)f;
    if (strcmp(key,"duration")) return 0;
    *p=60000; return 1;
}
static void AMediaFormat_delete(AMediaFormat *f) {free(f);}
static AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) {
    AMediaCodec *c=calloc(1,sizeof *c);
    ++open_codecs;
    c->video=!strcmp(mime,"video/avc");
    return c;
}
static int AMediaCodec_configure(AMediaCodec *c,AMediaFormat *f,void *surface,void *crypto,int flags) {
    (void)surface; (void)crypto; (void)flags;
    return c->video==f->video?0:-1;
}
static int AMediaCodec_start(AMediaCodec *c) {(void)c; return 0;}
static int AMediaCodec_flush(AMediaCodec *c) {
    ++flushes;
    if(fail_flush || !c->eos || c->queued)return -1;
    c->format=c->queued=c->eos=c->late=0;return 0;
}
static void AMediaCodec_stop(AMediaCodec *c) {(void)c;}
static void AMediaCodec_delete(AMediaCodec *c) {--open_codecs; free(c);}
static ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c,int64_t t) {
    (void)t; return c->eos || c->queued ? -1 : 0;
}
static uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c,size_t i,size_t *len) {
    (void)i; *len=sizeof c->data; return c->data;
}
static int AMediaCodec_queueInputBuffer(AMediaCodec *c,size_t i,off_t off,size_t size,uint64_t pts,unsigned flags) {
    (void)i; (void)off; (void)pts;
    if (flags&4) c->eos=1;
    else if (size==1 && c->data[0]==17) c->queued=1;
    else return -1;
    return 0;
}
static ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c,AMediaCodecBufferInfo *p,int64_t t) {
    (void)t;
    if (!c->format++) return -2;
    if (bad_dequeue && c->eos) return -999;
    if (audio_late && !c->video && c->eos && c->late++<3) return c->late==1?-3:-1;
    memset(p,0,sizeof *p);
    if (c->queued) {p->size=c->video?6:4; p->presentationTimeUs=25000;return 0;}
    if (c->eos) {p->flags=4;return 0;}
    return -1;
}
static uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c,size_t i,size_t *len) {
    (void)i; *len=sizeof c->data; memset(c->data,0x36,sizeof c->data); return c->data;
}
static int AMediaCodec_releaseOutputBuffer(AMediaCodec *c,size_t i,int render) {
    (void)i; (void)render; c->queued=0; return bad_release&&c->eos?-999:0;
}
static AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) {
    return AMediaExtractor_getTrackFormat(NULL,c->video?0:1);
}

typedef struct { uint32_t r[16]; } Cpu;
typedef void (*GuestFn)(Cpu *);
static uint8_t mem[16*1024*1024];
static unsigned heap=65536;
static const char *root;
static uint32_t handle;
static int stop_on_ready, bad_snapshot, reads, closes;
static unsigned events[8], event_count;
static int failed;
#define REQUIRE(e) do {if (!(e)) {fprintf(stderr,"line %d: %s\n",__LINE__,#e); return 1;}} while(0)
#define G(a) (mem+(a))
#define A0 (c->r[0])
#define A1 (c->r[1])
#define A2 (c->r[2])
#define RET(v) (c->r[0]=(v))
#define RD8(a) (mem[a])
static uint32_t read32(uint32_t a) {uint32_t v; memcpy(&v,G(a),4); return v;}
#define RD32(a) read32(a)
#define WR32(a,v) do {uint32_t v0=(v); memcpy(G(a),&v0,4);} while(0)
static uint32_t guest_alloc(uint32_t bytes,uint32_t align) {
    heap=(heap+align-1)&~(align-1);
    if (bytes>sizeof mem-heap) abort();
    uint32_t previous=heap; heap+=bytes; return previous;
}
static const char *fs_root(void) {return root;}
static void guest_call4(Cpu *,uint32_t,uint32_t,uint32_t,uint32_t,uint32_t);
static int fake_clock(clockid_t id,struct timespec *t) {
    (void)id; t->tv_sec=time_us/1000000; t->tv_nsec=(time_us%1000000)*1000; return 0;
}
#define clock_gettime fake_clock
#include "movie_player.h"
#undef clock_gettime

static void guest_call4(Cpu *c,uint32_t fn,uint32_t user,uint32_t event,uint32_t a,uint32_t b) {
    (void)c;
    if (fn!=11 || user!=22 || a || b || event_count>=8) {failed=1;return;}
    events[event_count++]=event;
    if (stop_on_ready && event==2) {Cpu local={{handle}}; h_avplayer_stop(&local);}
}
static void open_file(Cpu *c) {
    if (strcmp((char *)G(A1),"app0:/virtual.mp4")) failed=1;
    A0=0;
}
static void size_file(Cpu *c) {A0=4; A1=0;}
static void read_file(Cpu *c) {
    ++reads;
    uint32_t size=RD32(c->r[13]), pos=A2;
    if (c->r[3] || size>4 || pos>3 || size>4-pos) {failed=1; A0=0; return;}
    if (bad_snapshot) {A0=0;return;}
    memcpy(G(A1),"VN01"+pos,size); A0=size;
}
static void close_file(Cpu *c) {++closes; A0=0;}
GuestFn guest_lookup(uint32_t a) {
    switch(a) {case 2:return open_file; case 4:return close_file; case 6:return read_file; case 8:return size_file;}
    return NULL;
}
static uint32_t invoke(void (*fn)(Cpu *),uint32_t a0,uint32_t a1,uint32_t a2) {
    Cpu c={{a0,a1,a2}}; c.r[13]=32768; fn(&c); return c.r[0];
}

static int check_run(int custom,int stop,int bad,int color) {
    const uint32_t init=256, name=512, frame=768;
    memset(G(init),0,72);
    if (custom) {
        WR32(init+24,3); WR32(init+28,5); WR32(init+32,7); WR32(init+36,9);
    }
    WR32(init+40,22); WR32(init+44,11); G(init)[60]=1;
    strcpy((char*)G(name),custom?"app0:/virtual.mp4":"app0:/real.mp4");
    time_us=1000000; event_count=0; stop_on_ready=stop; bad_snapshot=bad; invalid_color=color;
    reads=closes=failed=0;
    handle=invoke(h_avplayer_init,init,0,0); REQUIRE(handle);
    uint32_t rc=invoke(h_avplayer_add_source,handle,name,0);
    REQUIRE(!failed);
    REQUIRE(reads==custom && closes==custom);
    if (bad) {
        REQUIRE(rc==VN_AV_ERROR && event_count==0);
    } else if (stop) {
        REQUIRE(rc==0 && event_count==2 && events[0]==2 && events[1]==1);
    } else {
        REQUIRE(rc==0 && event_count==2 && events[0]==2 && events[1]==3);
        REQUIRE(invoke(h_avplayer_count,handle,0,0)==2);
        REQUIRE(invoke(h_avplayer_video,handle,frame,0)==0);
        time_us+=25000;
        REQUIRE(invoke(h_avplayer_video,handle,frame,0)==!color);
        if (!color) {
            REQUIRE(G(RD32(frame))[5]==0x36 && RD32(frame+8)==25);
            REQUIRE(RD32(frame+16)==2 && RD32(frame+20)==2);
        }
        REQUIRE(invoke(h_avplayer_audio,handle,frame,0)==1);
        REQUIRE(RD32(frame+16)==2 && RD32(frame+20)==48000 && RD32(frame+24)==4);
        REQUIRE(invoke(h_avplayer_audio,handle,frame,0)==0);
        REQUIRE(invoke(h_avplayer_active,handle,0,0)==0);
        REQUIRE(event_count==3 && events[2]==1);
    }
    REQUIRE(invoke(h_avplayer_close,handle,0,0)==0);
    REQUIRE(!failed && !open_extractors && !open_codecs);
    return 0;
}
static int fd_count(void) {
    DIR *d=opendir("/proc/self/fd"); int n=0;
    if(!d)return -1;
    while(readdir(d))++n;
    closedir(d); return n;
}
static int check_loop(int custom,int mode,int no_audio) {
    const uint32_t init=256,name=512,frame=768;
    memset(G(init),0,72);
    if(custom) { WR32(init+24,3); WR32(init+28,5); WR32(init+32,7); WR32(init+36,9); }
    WR32(init+40,22); WR32(init+44,11); G(init)[60]=1;
    strcpy((char*)G(name),custom?"app0:/virtual.mp4":"app0:/real.mp4");
    time_us=1000000; event_count=0; stop_on_ready=bad_snapshot=invalid_color=fail_source=bad_dequeue=bad_release=0;
    video_only=no_audio; audio_late=!no_audio;
    seeks=flushes=fail_seek=fail_flush=bad_sync=bad_pts=0;
    reads=closes=failed=0; int before=fd_count(); REQUIRE(before>0);
    handle=invoke(h_avplayer_init,init,0,0); REQUIRE(handle);
    REQUIRE(invoke(h_avplayer_loop,0,1,0)==VN_AV_ERROR);
    REQUIRE(invoke(h_avplayer_loop,handle,1,0)==0);
    REQUIRE(invoke(h_avplayer_add_source,handle,name,0)==0);
    REQUIRE(fd_count()==before);
    AMediaCodec *vcodec=vn_player(handle)->track[0].codec,*acodec=vn_player(handle)->track[1].codec;
    AMediaExtractor *vdemux=vn_player(handle)->track[0].demux,*ademux=vn_player(handle)->track[1].demux;
    for (int cycle=0;cycle<3;cycle++) {
        time_us+=25000;
        REQUIRE(invoke(h_avplayer_video,handle,frame,0)==1 && RD32(frame+8)==25);
        REQUIRE(invoke(h_avplayer_audio,handle,frame,0)==!no_audio);
        if(!no_audio) REQUIRE(RD32(frame+8)==25);
        /* No extra GetAudioData poll: IsActive must pump late audio EOS. */
        if(cycle==2 || mode) {
            if(mode==1) fail_seek=1;
            else if(mode==2) bad_dequeue=1;
            else if(mode==3) bad_release=1;
            else if(mode==4) fail_flush=1;
            else if(mode==5) bad_sync=1;
            else if(mode==6) bad_pts=1;
            else REQUIRE(invoke(h_avplayer_loop,handle,0,0)==0);
            unsigned active=1;
            for(int poll=0;poll<8 && active;poll++) active=invoke(h_avplayer_active,handle,0,0);
            REQUIRE(!active);
            REQUIRE(event_count==3 && events[2]==1 && fd_count()==before);
            if(mode==1 || mode==5 || mode==6) REQUIRE(seeks>=1 && !flushes);
            if(mode==4) REQUIRE(seeks==2 && flushes==1);
            break;
        }
        uint64_t prev=vn_player(handle)->start;
        for(int poll=0;poll<8 && vn_player(handle)->start==prev;poll++)
            REQUIRE(invoke(h_avplayer_active,handle,0,0)==1);
        REQUIRE(vn_player(handle)->start!=prev);
        REQUIRE(event_count==2 && open_codecs==2-no_audio && open_extractors==2-no_audio && fd_count()==before);
        REQUIRE(vn_player(handle)->track[0].codec==vcodec && vn_player(handle)->track[1].codec==acodec);
        REQUIRE(vn_player(handle)->track[0].demux==vdemux && vn_player(handle)->track[1].demux==ademux);
        REQUIRE(seeks==(cycle+1)*(2-no_audio) && flushes==seeks);
        REQUIRE(reads==custom && closes==custom);
    }
    REQUIRE(invoke(h_avplayer_close,handle,0,0)==0);
    REQUIRE(!failed && !open_extractors && !open_codecs && fd_count()==before);
    return 0;
}
int main(int argc,char **argv) {
    REQUIRE(argc==2); root=argv[1];
    REQUIRE(check_run(0,0,0,0)==0);
    REQUIRE(check_run(1,0,0,0)==0);
    REQUIRE(check_run(1,1,0,0)==0);
    REQUIRE(check_run(1,0,1,0)==0);
    REQUIRE(check_run(0,0,0,1)==0);
    REQUIRE(check_loop(0,0,0)==0);
    REQUIRE(check_loop(1,0,0)==0);
    REQUIRE(check_loop(1,1,0)==0);
    REQUIRE(check_loop(1,2,0)==0);
    REQUIRE(check_loop(1,3,0)==0);
    REQUIRE(check_loop(1,4,0)==0);
    REQUIRE(check_loop(1,5,0)==0);
    REQUIRE(check_loop(1,6,0)==0);
    REQUIRE(check_loop(0,0,1)==0);
    puts("AvPlayer looping, reopen failure and FD balance passed");
    puts("AvPlayer direct and virtual playback, READY/PLAY/STOP and failures passed");
    return 0;
}
