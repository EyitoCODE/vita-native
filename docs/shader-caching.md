# Shader caching and gameplay stutter

**The initial game build does not compile every game shader and Vulkan pipeline.** The runtime can prepare some work in advance, but new shader programs and rendering configurations can still appear during gameplay.

## When compilation happens

| Work | Current stage |
|---|---|
| Game CPU code recompilation | Game build |
| Native ARM64 compilation | Game build |
| Built-in rendering shaders | Runtime library build |
| Game-specific shader translation | Optional build-time SPIR-V archive, with runtime translation for misses |
| Vulkan graphics pipeline creation | Runtime |
| Background compilation and shader warm-up | Supported by the upstream runtime |
| Persistent Vulkan pipeline caching | Depends on the patched SDL backend |

A graphics pipeline combines shaders with rendering state such as blending, depth, stencil and culling. Even a translated shader may require new pipelines when a game changes that state.

Project Nativ's `runtime/gfx/gfx_gpu.c` uses `shader_cache/vulkan_pipelines.bin` as the default Vulkan pipeline cache location. The runtime supports path overrides through `RECOMP_SHADER_CACHE` and `RECOMP_VK_PIPELINE_CACHE`. The corresponding SDL patch handles loading and saving. Stock SDL can ignore the cache property.

**Pending verification:** Confirm the packaged Android backend includes the patch and that the RP6 writes, reloads and benefits from the cache across launches. Source support alone cannot establish that the installed build uses it.

## Android builder implementation

The builder runs the packaged translator in its own child process after linking the game. It scans the staged game files using Project Nativ's GXP indexer and translates supported vertex and fragment programs. The archive holds up to 32,768 candidate records. The child never launches the game. A missing translator, insufficient storage, timeout or translation failure leaves runtime translation available.

The builder stages the archive with the build and publishes it after installation. The renderer checks program content, sampler inputs, shader options and the module checksum before using an entry. Special variants such as motion, custom vertex fetch and shadow filtering still use the runtime translator. The archive belongs to the installed application revision and game. Driver pipeline caches remain separate.

The performance CSV includes cumulative counts for SPIR-V archive hits and runtime translation attempts, including warm-up requests. Separate columns count successful pipeline creations during preparation and on demand. The counts do not measure GPU execution time or physical display refreshes.

### Vulkan pipeline preparation

Choose **Graphics → Performance → Vulkan pipeline precompilation**. Preparation runs in the hosted renderer with the selected driver. Pipeline creation may continue while the game is running.

| Option | Behavior |
|---|---|
| On demand | Disable recipe recording, replay and prediction. Existing driver cache data can still be used. |
| Recorded pipelines (default) | Prepare shader and pipeline combinations learned during previous sessions. |
| Recorded + predicted | Also prepare likely combinations from indexed programs. With no recorded states, start with an opaque RGBA8 target. |

Prediction uses one worker for Light and Balanced warm-up and up to two for Aggressive. The state limits are one, three and five respectively. Predictions can miss the actual game state. The renderer still creates missing combinations when needed.

**Pending verification.** This implementation has not been built or exercised on the RP6.

## Longer-term game build sequence

```text
Analyze the executable
Recompile game code and build the ARM64 module
Discover identifiable game shader programs
Translate supported shaders to SPIR-V
Prepare known Vulkan pipeline configurations
Compile compatible pipelines using the selected device and driver
Save the device-specific cache
Finalize the game
```

Additional compilation would increase initial build time and storage use. Games can generate shaders dynamically or reveal new rendering combinations only during play. Previously unseen configurations still need a runtime path.

## Which stutters could this prevent?

| Cause | Expected benefit from precompilation |
|---|---|
| First encounter with a discovered shader | Can reduce translation stalls |
| First use of a prepared pipeline | Can reduce driver compilation stalls |
| Dynamically generated or undiscovered shaders | Limited until discovered and cached |
| GPU-to-CPU readbacks | Requires separate synchronization or rendering work |
| Texture decoding and uploading | Requires separate texture optimizations |
| CPU cost of executing recompiled code | Requires recompiler or runtime improvements |
| SD card asset streaming | Requires storage and streaming improvements |
| Irregular frame pacing | Requires scheduling and presentation improvements |
| Thermal throttling | Requires sustained power and workload management |
| Memory allocation stalls | Requires allocation and resource reuse improvements |
| Frame generation synchronization | Requires capture, interpolation and presentation changes |

Earlier Muramasa observations included expensive texture uploads and GPU readbacks. Shader caching alone cannot eliminate those costs.

## Implementation roadmap

1. **Build-time discovery.** Scan game files for identifiable Vita shader programs.
2. **Ahead-of-time translation.** Convert supported programs to Vulkan SPIR-V.
3. **Pipeline preparation.** Compile known configurations using the selected GPU driver.
4. **Background compilation.** Extend existing asynchronous work where safe and preserve rendering correctness.
5. **Persistent per-game caches.** Retain compatible pipelines between launches.
6. **Learned warm-up.** Record newly encountered configurations for preparation on later launches.
7. **Driver separation.** Keep distinct caches for system drivers and different Turnip revisions.
8. **Invalidation.** Detect incompatible game, renderer and driver changes.
9. **Cache management.** Show cache size and let users rebuild or clear an individual game's cache.
10. **Diagnostics.** Correlate shader and pipeline compilation events with frame-time spikes in the overlay.

## Build-time shaders

Choose a default or per-game override in **Graphics → Performance → Build-time shaders**. This affects the next build. The separate **Shader warm-up** option controls background work during play.

| Mode | Behavior |
|---|---|
| Fast build | Skip archive generation. Existing compatible cache entries can still be reused. |
| Balanced, default | Allow 60 seconds for discovery and translation, with a 32 MiB archive budget. |
| Maximum precompilation | Allow 300 seconds and a 128 MiB archive budget. Driver pipelines still compile at runtime. |

The time budgets apply to discovery and translation. Final writes and process cleanup can take additional time. Archive budgets apply to disk output, not peak RAM. Parallel translation would require isolating the translator's mutable state.

## Final candidate evaluation

When testing is authorized, compare a cold cache, a repeat launch and a newly entered area using the same scene, driver and rendering settings. Record compilation events, frame-time spikes, cache size, initial build time and startup time. Check driver switching and invalidation separately. Keep texture upload, readback and frame generation timings separate so a hitch can be attributed to the correct operation.

See the [development and release plan](development-plan.md), [native recompilation overview](native-recompilation.md) and [dependency sources](third-party.md).
