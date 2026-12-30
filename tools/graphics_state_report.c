/* Read bounded VFCM command traces. Exact staged GfxTarget/GfxDraw ABI required.
 * No guest memory, decompression, external code, or renderer execution. */
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <inttypes.h>
#include "gfx.h"
#define MAX_SURFACES 8192
typedef struct { uint32_t addr,fmt,w,h,stride; unsigned kind,scene,frame; } Surface;
static Surface surf[MAX_SURFACES]; static size_t surfaces;
static unsigned scene,frame,draw,scene_draws,alias_count;
static int fail(const char *why){fprintf(stderr,"Invalid state trace: %s\n",why);return 1;}
static int read_u32(FILE *f,uint32_t *v){uint8_t b[4];if(fread(b,1,4,f)!=4)return 0;*v=(uint32_t)b[0]|(uint32_t)b[1]<<8|(uint32_t)b[2]<<16|(uint32_t)b[3]<<24;return 1;}
static void remember(uint32_t addr,uint32_t fmt,uint32_t w,uint32_t h,uint32_t stride,unsigned kind){
    if(!addr)return;
    for(size_t i=0;i<surfaces;i++)if(surf[i].addr==addr&&surf[i].kind==kind){surf[i]=(Surface){addr,fmt,w,h,stride,kind,scene,frame};return;}
    if(surfaces<MAX_SURFACES)surf[surfaces++]=(Surface){addr,fmt,w,h,stride,kind,scene,frame};
}
static void sample(const GfxTexture *t,unsigned unit,const char *stage){
    if(!t->data)return;
    for(size_t i=0;i<surfaces;i++) if(surf[i].addr==t->data){
        const Surface *s=&surf[i]; ++alias_count;
        printf("ALIAS frame=%u scene=%u draw=%u %s%u addr=%08" PRIx32 " tex_fmt=%08" PRIx32 " tex=%ux%u layout=%u filters=%u/%u producer=%s pass=%u/%u fmt=%08" PRIx32 " %ux%u stride=%u\n",
            frame,scene,draw,stage,unit,t->data,t->format,t->width,t->height,t->u_mode>>4,t->min_filter,t->mag_filter,
            s->kind==0?"color":s->kind==1?"depth":"stencil",s->frame,s->scene,s->fmt,s->w,s->h,s->stride);
    }
}
int main(int argc,char **argv){
    if(argc!=2){fprintf(stderr,"usage: graphics_state_report <completed.vfm>\n");return 2;}
    FILE *f=fopen(argv[1],"rb");if(!f){perror("open");return 1;}
    char tag[4];uint32_t n;int done=0;GfxTarget target={0};
    if(fread(tag,1,4,f)!=4||memcmp(tag,"VFCM",4)||!read_u32(f,&n)||n!=1)return fail("not a VFCM v1 file");
    uint64_t bytes=8;
    while(!done && fread(tag,1,4,f)==4&&read_u32(f,&n)){
        bytes+=8ull+n;if(bytes>(32ull<<20))return fail("size bound");
        if(!memcmp(tag,"SCEN",4)){
            if(n!=sizeof target||fread(&target,1,n,f)!=n)return fail("scene ABI or truncation");
            ++scene;scene_draws=0;
            printf("SCENE frame=%u pass=%u color=%08" PRIx32 " format=%08" PRIx32 " %ux%u stride=%u gamma=%u layout=%u depth=%08" PRIx32 " stencil=%08" PRIx32 " dsformat=%08" PRIx32 " dsstride=%u ds_layout=%u load=%u store=%u clear_z=%g clear_s=%u RT=%ux%u MS=%ux%u scale=%u\n",
                frame,scene,target.data,target.format,target.width,target.height,target.stride,GFX_TGT_GAMMA(target.format),target.type,
                target.ds_data,target.ds_stencil_data,target.ds_format,target.ds_stride,target.ds_type,target.ds_force_load,target.ds_force_store,
                target.ds_background_depth,target.ds_background_stencil,target.rt_width,target.rt_height,target.ms_x,target.ms_y,target.scale_mode);
        }else if(!memcmp(tag,"DRAW",4)){
            GfxDraw d;if(n!=sizeof d||fread(&d,1,n,f)!=n)return fail("draw ABI or truncation");
            ++draw;++scene_draws;
            printf("DRAW frame=%u scene=%u draw=%u vp=%08" PRIx32 " fp=%08" PRIx32 " count=%u prim=%08" PRIx32 " depth=%u/%d stencil=%u/%u/%u/%u masks=%02x/%02x ref=%02x twosided=%u blend=%d mask=%02x rgb=%u/%u/%u alpha=%u/%u/%u fp_disabled=%u\n",
                frame,scene,draw,d.vprog,d.fprog,d.count,d.prim,d.depth_func,d.depth_write,d.stencil_func,d.stencil_fail,d.depth_fail,d.depth_pass,
                d.stencil_cmask,d.stencil_wmask,d.stencil_ref,d.two_sided_stencil,d.blend.present,d.blend.mask,d.blend.color_func,d.blend.color_src,d.blend.color_dst,
                d.blend.alpha_func,d.blend.alpha_src,d.blend.alpha_dst,d.fp_disabled);
            for(unsigned i=0;i<16;i++){sample(&d.tex[i],i,"F");sample(&d.vtex[i],i,"V");}
        }else if(!memcmp(tag,"ENDS",4)){
            if(n)return fail("nonempty ENDS");
            printf("END frame=%u scene=%u draws=%u\n",frame,scene,scene_draws);
            remember(target.data,target.format,target.width,target.height,target.stride,0);
            if ((target.ds_format & 0x00044000u) != 0) remember(target.ds_data,target.ds_format,target.rt_width?target.rt_width:target.width,target.rt_height?target.rt_height:target.height,target.ds_stride,1);
            if ((target.ds_format & 0x00022000u) != 0) remember(target.ds_stencil_data,target.ds_format,target.rt_width?target.rt_width:target.width,target.rt_height?target.rt_height:target.height,target.ds_stride,2);
        }else if(!memcmp(tag,"PRES",4)){
            uint32_t p[5];if(n!=20)return fail("PRES length");
            for(unsigned i=0;i<5;i++)if(!read_u32(f,&p[i]))return fail("PRES truncated");
            printf("PRESENT frame=%u addr=%08" PRIx32 " %ux%u pitch=%u fmt=%08" PRIx32 "\n",frame,p[0],p[1],p[2],p[3],p[4]);++frame;
        }else if(!memcmp(tag,"DONE",4)){
            if(n||!frame||fgetc(f)!=EOF)return fail("incomplete/trailing DONE");
            done=1;
        }else return fail("unexpected record");
    }
    fclose(f);if(!done)return fail("missing DONE");
    printf("SUMMARY frames=%u scenes=%u draws=%u exact_address_aliases=%u tracked_surfaces=%zu\n",frame,scene,draw,alias_count,surfaces);
    return 0;
}

