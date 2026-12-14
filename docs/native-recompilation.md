# How native is Vita Native?

**Compatible game functions compile into ARM64 machine code that runs directly on Android.** The generated code still relies on a runtime that preserves Vita CPU state, memory addressing, graphics behavior and system services.

This describes games built with Project Nativ. Standalone native ports may use a different architecture.

## From a Vita executable to an Android module

```text
PS Vita executable and ARMv7 / Thumb-2 instructions
    ↓
Project Nativ analysis and static recompilation
    ↓
Generated C functions
    ↓
Android ARM64 compilation
    ↓
Native shared library (.so)
    ↓
Vita Native compatibility runtime
    ↓
Android CPU, graphics, audio and input services
```

The on-device builder runs the analysis and recompilation stages. The Android loader opens the resulting shared library and checks its module interface. The RP6 executes the compiled instructions directly, including instructions that reproduce Vita-specific behavior.

## What remains Vita-specific?

| Component | How it works |
|---|---|
| Game logic and physics | Supported functions compile to native ARM64. |
| CPU execution | Native machine code preserves original ARMv7 instruction semantics. |
| Android application | Android library, builder and launcher. |
| Graphics | Vita rendering operations pass through a graphics translation layer. |
| Audio | Runtime implements Vita-compatible audio behavior. |
| Input | Android controls map to Vita controls. |
| Memory | Original 32-bit addresses remain meaningful inside a 64-bit process. |
| CPU registers | Software state represents guest registers and flags. |
| System functions | Runtime replacements and some recompiled firmware functions provide Vita behavior. |
| Shaders | Game shaders require graphics translation. |
| Filesystem | The runtime preserves Vita paths and expected file behavior. |
| Assets | Games can retain their original Vita formats. |
| Unsupported functions | Missing behavior can cause incorrect output, faults or failed launches. |

## CPU registers and arithmetic

Project Nativ's recompiler represents a guest function as a C function operating on a CPU state structure. A simplified excerpt from `recompiler/rt.h` illustrates the model.

```c
typedef struct Cpu {
    uint32_t r[16];
    uint32_t n, z, c, v;
    uint32_t q;
    /* Floating-point registers and other state omitted. */
} Cpu;
```

Preserving register state, condition flags and floating-point rounding can add work. Some of that work protects correctness. For example, combining multiply and add operations can change rounding compared with the original Vita instructions. Inspect generated ARM64 before assuming a particular register operation survives compiler optimization.

## Memory addressing

The runtime uses a 4 GiB virtual address space to preserve 32-bit Vita pointers in a 64-bit host process. This does **not** imply 4 GiB of physical RAM usage. A guest address identifies an offset from a host memory base. More efficient address generation may be possible where pointer identity, bounds and aliasing remain correct.

## Graphics translation

Vita games target PowerVR hardware through GXM. The RP6 uses Adreno hardware and Vulkan. The runtime handles texture formats, swizzling, render targets, shaders, synchronization and framebuffer readbacks.

Earlier Muramasa observations identified expensive texture uploads and readbacks. Their contribution to current hitching still needs measurement on the final candidate. See [shader caching](shader-caching.md) for work that can move out of gameplay.

## System functions

Examples of calls games expect include `sceCtrlPeekBufferPositive`, `sceDisplaySetFrameBuf`, `sceAudioOutOutput`, `sceKernelCreateThread` and `sceIoOpen`.

The runtime must reproduce the behavior games depend on. Host replacements can use Android services where appropriate. Other calls may depend on compatibility code or recompiled firmware. A successful build alone cannot establish coverage of every function or execution path.

## Architecture comparison

| Area | Vita3K, broadly | Vita Native built games | Handcrafted Android port |
|---|---|---|---|
| CPU execution | Runtime translation or native execution | Ahead-of-time recompilation | Original source compiled for Android |
| Vita CPU state | Preserved | Preserved where required | Usually unnecessary |
| Vita memory model | Preserved | Preserved | Usually unnecessary |
| Graphics | Vita graphics translation | Vita graphics translation | Often adapted directly to host APIs |
| System services | Compatibility implementations | Compatibility implementations and firmware | Usually replaced |
| Game assets | Original formats | Original formats | May be converted |

This comparison describes architecture. It does not predict which application runs a particular game faster. A percentage of code that is “native” would be misleading without defining the metric and measuring generated instructions, runtime coverage and execution time.

## Optimization roadmap

### Android builder changes awaiting verification

- Known calls already compile to direct C calls. For large, dense indirect dispatch tables, the builder now emits a page directory, halfword bitmaps and a function pointer table. A population count finds the pointer for an exact address. Odd addresses, holes and out-of-range addresses return no match. Sparse tables keep the existing search path.
- The packaged recompiler suppresses redundant flag writes in selected arithmetic and move instructions immediately before an unconditional, unshifted CMP or CMN. It preserves instruction hooks, conditional execution and the original arithmetic result.
- The ARM64 compiler emits independently removable code and data sections. The linker discards unreachable sections. Floating-point contraction stays disabled.
- Multi-register transfers of three or more words can use one host base and constant offsets. The generator retains volatile word accesses, original writeback and the watched-store path. Transfers crossing the guest address boundary keep the original implementation.
- For matching D or Q registers, the Android generator emits Clang vector operations for integer arithmetic, multiply-accumulate, signed and unsigned minimum and maximum, and bitwise logic. Full-register VLD1 and VST1 transfers share a host address when safe. Watched stores and address wraparound retain the original accessors.
- Whole-register NEON F32 addition, subtraction, multiplication and multiply-accumulate use vector masks to preserve signed zero, flush subnormals and canonicalize NaNs. Products are rounded and normalized before accumulation. Scalar lanes retain the original translation.

### Item 41

The Android packager embeds the integer vector emitters from tools/android/arm64_vectors.py into the pinned generator. Whole-register zip, unzip, transpose, reversal and extract use constant shuffle indices. Integer comparisons, bit selection, absolute differences, saturating add and subtract, and D-register pairwise operations use Clang vectors. Both sources are read before overlapping destinations change. Unsupported forms fall through to the existing translator.

For eligible straight-line integer sequences the generator walks assignments backwards, preserving final register values and dropping overwritten intermediate results. Branch targets, calls, hooks, flags and guest memory operations bound these sequences. Trace and verification builds retain the original scalar statements. ARM64 Clang also gets an explicit 32-bit bit-reversal intrinsic.

Plain unsigned addition, subtraction, reverse subtraction and immediate logical shifts feed the register pass directly when flags are unchanged. Immediate rotates use Clang's rotate intrinsic. Direct tail branches preserve guest LR and omit the stop check when both paths already return. Linked calls still check for runtime stop requests.

The second vector pass covers widening arithmetic and multiply-accumulate, narrowing, rounded immediate shifts, duplication, integer negation, absolute value and inversion. Signed inputs are extended before unsigned modular arithmetic. Mixed widths and scalar lanes outside those recognized shapes keep the upstream path.

For large guest and module dispatchers the builder chooses between ranked bitmaps and sorted keys. Contiguous dense pages omit the directory load. Sparse pages separate keys from pointers and bound the final linear scan to four keys. Matching ARM mode switches can use one bit per indexed function. Unrecognized switch layouts remain intact.

Optional ThinLTO optimizes across files inside each generated module. Its object cache keys include the compilation mode. The linker uses one or two backend workers depending on memory and CPU availability. The shared runtime remains independently linked.

These changes require rebuilding the builder toolkit and game modules. Runtime shader changes also require rebuilding the shared native runtime before packaging. Performance and correctness remain unverified.

### Further work

Review existing Project Nativ optimizations before adding new ones.

1. Eliminate redundant guest register loads and stores.
2. Remove condition flag calculations whose results cannot be observed.
3. Link known function calls directly where safe.
4. Improve ARMv7 NEON to ARM64 NEON translation.
5. Replace compatible library routines with Android-native implementations.
6. Simplify memory address generation where semantics permit.
7. Map common GXM operations more directly to Vulkan.
8. Precompile and cache translated shaders.
9. Preconvert suitable static textures at build time.
10. Replace additional firmware routines with compatible host implementations.
11. Measure ThinLTO build time, peak memory, module size and gameplay performance against standard compilation.
12. Investigate profile-guided optimization for frequently executed functions.
13. Evaluate Android audio backends such as AAudio.
14. Review scheduling across Snapdragon performance and efficiency cores.

Prioritize measured runtime and recompiler costs before custom driver development. A graphics driver cannot remove unnecessary CPU state bookkeeping or conversions already requested by the application.

## Source references

- [Game source generation](../tools/android/generate_guest.sh)
- [Android guest module loader](../tools/android/guest_loader.c)
- [Runtime integration](../tools/split_android_runtime.py)
- [Dependency sources](third-party.md), including Project Nativ's `recompiler/rt.h` and `runtime/gfx/gfx_gpu.c`
- [Development and release plan](development-plan.md)
