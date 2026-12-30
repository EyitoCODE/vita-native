package dev.vitanative.library;

import android.content.Context;

/** Preserve legacy 12-bit metric selections. New masks carry a version bit
 * so a deliberately selected low-index-only mask cannot be mis-migrated. */
final class HudMetrics {
    static final int FPS=0, GRAPH=1, LOW=2, FRAME=3, GPU_LOAD=4, CPU_CLOCK=5, BATTERY_TEMP=6,
            POWER=7, BATTERY=8, GAME_RAM=9, RAM=10, DRIVER=11, RESOLUTION=12, GENERATED=13,
            POSTED=14, CPU_LOAD=15, GPU_CLOCK=16, GPU_MEMORY=17, CPU_TEMP=18, GPU_TEMP=19,
            SHADERS=20, PIPELINES=21, THERMAL=22;
    static final int COUNT=23, LEGACY=4095, ALL=(1<<COUNT)-1, VERSION=1<<24, MAX_STORED=VERSION|ALL;
    static final int SENSORS=bit(GPU_LOAD)|bit(GPU_CLOCK)|bit(CPU_LOAD)|bit(CPU_CLOCK)|bit(BATTERY_TEMP)
            |bit(POWER)|bit(BATTERY)|bit(GAME_RAM)|bit(RAM)|bit(GPU_MEMORY)|bit(CPU_TEMP)|bit(GPU_TEMP)|bit(THERMAL);
    static final int[] BASIC_SYSTEM = {CPU_LOAD, GPU_LOAD, RAM, BATTERY_TEMP};
    static final int BASIC_SENSORS = bit(CPU_LOAD)|bit(GPU_LOAD)|bit(RAM)|bit(BATTERY_TEMP);
    static final int[] ORDER={FPS, GENERATED, POSTED, GRAPH, LOW, FRAME, CPU_LOAD, CPU_CLOCK, GPU_LOAD,
            GPU_CLOCK, RAM, GAME_RAM, GPU_MEMORY, CPU_TEMP, GPU_TEMP, BATTERY_TEMP, THERMAL,
            BATTERY, POWER, RESOLUTION, SHADERS, PIPELINES, DRIVER};
    private static final int[] LABEL={R.string.hud_actual,R.string.hud_graph,R.string.hud_low,R.string.hud_frame,
            R.string.hud_gpu_load,R.string.hud_cpu_clock,R.string.thermal_battery_label,R.string.hud_power,
            R.string.hud_battery,R.string.hud_game_ram,R.string.hud_ram,R.string.hud_driver,
            R.string.render_buffer_label,R.string.hud_generated,R.string.hud_posted,R.string.hud_cpu_load,
            R.string.hud_gpu_clock,R.string.hud_gpu_memory,R.string.hud_cpu_temp,R.string.hud_gpu_temp,
            R.string.hud_shader,R.string.hud_pipeline,R.string.hud_thermal};
    static int bit(int i) { return 1<<i; }
    static boolean has(int selected, int metric) { return (selected & bit(metric)) != 0; }
    static boolean validStored(int mask) {
        return mask >= 1 && mask <= LEGACY
                || (mask & VERSION) != 0 && (mask & ~MAX_STORED) == 0 && (mask & ALL) != 0;
    }
    static int decode(int stored) {
        if (!validStored(stored)) return ALL;  // new/unset Full mode displays all metrics
        if ((stored & VERSION) != 0) return stored & ALL;
        int legacy = stored;
        int expanded = legacy | bit(RESOLUTION);
        if (has(legacy,FPS)) expanded |= bit(GENERATED)|bit(POSTED);
        if (has(legacy,GPU_LOAD)) expanded |= bit(GPU_CLOCK);
        return expanded;
    }
    static int encode(int selected) {
        if (selected == 0 || (selected & ~ALL) != 0) throw new IllegalArgumentException("Invalid metric selection");
        return VERSION | selected;
    }
    static String label(Context c,int i) { return c.getString(LABEL[i]); }
    static String[] labels(Context c) {
        String[] out=new String[COUNT];
        for(int i=0;i<COUNT;i++) out[i]=label(c,i);
        return out;
    }
    record Theme(int panel,int outline,int text,int muted,int accent) {}
    static Theme theme(int setting) {
        return switch (setting) {
            case 2 -> new Theme(0xff101010,0xff777777,0xffffffff,0xffdddddd,0xffeeeeee);
            case 3 -> new Theme(0xff241b0e,0xff97723a,0xfffff2d6,0xffffdca0,0xffffc36a);
            case 4 -> new Theme(0xff11231a,0xff488761,0xffe9fff0,0xffbce9ce,0xff84ffc1);
            case 5 -> new Theme(0xff24152b,0xff9760a9,0xffffefff,0xffe3c1ed,0xffefa2ff);
            default -> new Theme(BrandColors.DEEP,BrandColors.OUTLINE,BrandColors.TEXT,BrandColors.SUBTLE,BrandColors.HIGHLIGHT);
        };
    }
    static String[] colors(Context c) {
        return new String[]{"Default",c.getString(R.string.hud_blue),c.getString(R.string.hud_mono),
                c.getString(R.string.hud_amber),c.getString(R.string.hud_green),c.getString(R.string.hud_violet)};
    }
}
