#version 450
#extension GL_GOOGLE_include_directive : require
// Compile three fragment variants. SDL_GPU bindings follow post_common.glsl.
// FSR variants use the pinned FidelityFX SDK fsr1/ffx_fsr1.h (AMD, MIT).
#if defined(VITA_EASU) || defined(VITA_RCAS)
#define FFX_GPU 1
#define FFX_GLSL 1
#define FFX_HALF 0
#include "ffx_core.h"
#ifdef VITA_EASU
#define FFX_FSR_EASU_FLOAT 1
#else
#define FSR_RCAS_F 1
#define FSR_RCAS_DENOISE 1
#endif
#include "fsr1/ffx_fsr1.h"
#endif
#include "post_common.glsl"

#ifndef VITA_RCAS
// k = integer input origin/extent; rcp = inverse output viewport extent.
vec4 cropLoad(ivec2 p) {
    ivec2 lo = ivec2(u.k.xy), hi = lo + ivec2(u.k.zw) - 1;
    return texelFetch(t, clamp(p, lo, hi), 0);
}
#endif

#if defined(VITA_EASU)
// Gather ordering is GLSL textureGather's (lower-left, lower-right,
// upper-right, upper-left in image coordinates). Explicit clamped loads
// also respect a cropped subrect and avoid taps from hidden game content.
vec4 channelGather(vec2 p, int c) {
    ivec2 q = ivec2(floor(p * vec2(textureSize(t, 0)) - 0.5 + 0.0001));
    return vec4(cropLoad(q + ivec2(0,1))[c], cropLoad(q + ivec2(1,1))[c],
                cropLoad(q + ivec2(1,0))[c], cropLoad(q)[c]);
}
vec4 FsrEasuRF(vec2 p) { return channelGather(p, 0); }
vec4 FsrEasuGF(vec2 p) { return channelGather(p, 1); }
vec4 FsrEasuBF(vec2 p) { return channelGather(p, 2); }
void main() {
    vec2 size = vec2(textureSize(t, 0));
    vec2 outSize = round(1.0 / u.rcp);
    uvec4 c0 = uvec4(0), c1 = uvec4(0), c2 = uvec4(0), c3 = uvec4(0);
    ffxFsrPopulateEasuConstantsOffset(c0, c1, c2, c3, u.k.z, u.k.w,
        size.x, size.y, outSize.x, outSize.y, u.k.x, u.k.y);
    vec3 rgb;
    ffxFsrEasuFloat(rgb, uvec2(gl_FragCoord.xy - u.origin), c0, c1, c2, c3);
    if (any(isnan(rgb)) || any(isinf(rgb)))
        rgb = cropLoad(ivec2(u.k.xy + (gl_FragCoord.xy - u.origin) * u.rcp * u.k.zw)).rgb;
    o = vec4(clamp(rgb, 0.0, 1.0), 1.0);
}
#elif defined(VITA_RCAS)
vec4 FsrRcasLoadF(ivec2 p) { return texelFetch(t, clamp(p, ivec2(0), textureSize(t, 0) - 1), 0); }
void FsrRcasInputF(inout float r, inout float g, inout float b) {}
void main() {
    uvec2 p = uvec2(gl_FragCoord.xy - u.origin);
    // RCAS constant 0 is the linear strength (exp2(-stops)); 0 bypasses
    // this entire pass in C. Do not combine RCAS with additional CAS.
    uvec4 con = uvec4(floatBitsToUint(clamp(u.k.x, 0.0, 1.0)), 0, 0, 0);
    float r, g, b;
    FsrRcasF(r, g, b, p, con);
    vec3 rgb = vec3(r,g,b);
    if (any(isnan(rgb)) || any(isinf(rgb))) rgb = FsrRcasLoadF(ivec2(p)).rgb;
    o = vec4(clamp(rgb, 0.0, 1.0), 1.0);
}
#else
// Separable Catmull-Rom cubic convolution (four taps on each axis).
vec4 weights(float f) {
    float f2 = f*f, f3 = f2*f;
    return vec4(-0.5*f+f2-0.5*f3, 1.0-2.5*f2+1.5*f3,
        0.5*f+2.0*f2-1.5*f3, -0.5*f2+0.5*f3);
}
void main() {
    vec2 p = u.k.xy + (gl_FragCoord.xy - u.origin) * u.rcp * u.k.zw - 0.5;
    ivec2 q = ivec2(floor(p)); vec4 wx = weights(fract(p.x)), wy = weights(fract(p.y));
    vec3 rgb = vec3(0);
    for (int y=0; y<4; ++y) for (int x=0; x<4; ++x)
        rgb += cropLoad(q + ivec2(x-1,y-1)).rgb * wx[x] * wy[y];
    // Bound overshoot to the nearest four colours to limit visible ringing.
    vec3 a = cropLoad(q).rgb, b = cropLoad(q + ivec2(1,0)).rgb;
    vec3 c = cropLoad(q + ivec2(0,1)).rgb, d = cropLoad(q + ivec2(1,1)).rgb;
    o = vec4(clamp(rgb, min(min(a,b),min(c,d)), max(max(a,b),max(c,d))), 1.0);
}
#endif
