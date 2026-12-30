package dev.vitanative.library;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.FileReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Optional read-only device counters. Restricted or unrecognized data stays
 * unavailable, never a fabricated utilization, temperature or frequency. */
final class HudSensors {
    static final String NA = "-";
    private static final String GPU = "/sys/class/kgsl/kgsl-3d0/";
    private static final Path CPU = java.nio.file.Paths.get("/sys/devices/system/cpu/cpufreq");
    private static final Path THERMAL = java.nio.file.Paths.get("/sys/class/thermal");
    private final java.util.Set<String> inaccessible = new java.util.HashSet<>();
    private final java.util.ArrayList<String> policies = new java.util.ArrayList<>();
    private final java.util.ArrayList<String> gpuFreq = new java.util.ArrayList<>();
    private boolean cpuDiscovered, gpuDiscovered;
    private long priorTotal=-1, priorIdle=-1, priorProcess=-1, priorWall=-1;
    volatile String[] values = empty();
    private static String[] empty() { String[] a=new String[HudMetrics.COUNT]; Arrays.fill(a,NA); return a; }

    private String line(String path) {
        if (inaccessible.contains(path)) return null;
        try (var in = new BufferedReader(new FileReader(path), 256)) {
            String s = in.readLine();
            return s == null || s.length() > 1024 ? null : s.trim();
        } catch (java.io.IOException | SecurityException unavailable) {
            inaccessible.add(path); return null;
        }
    }
    private long number(String path) {
        String s = line(path);
        if (s == null || !s.matches("[0-9]{1,16}")) return -1;
        try { return Long.parseLong(s); } catch (NumberFormatException bad) { return -1; }
    }
    private String cpuClock() {
        if (!cpuDiscovered) {
            cpuDiscovered = true;
            try (var dirs = Files.newDirectoryStream(CPU,"policy*")) {
                for (Path dir : dirs) {
                    if (policies.size() >= 32) break;
                    if (dir.getFileName().toString().matches("policy[0-9]+"))
                        policies.add(dir.resolve("scaling_cur_freq").toString());
                }
            } catch (java.io.IOException | SecurityException | java.nio.file.DirectoryIteratorException unavailable) {}
        }
        long min=Long.MAX_VALUE,max=0;
        for (String path: policies) {
            long khz=number(path);
            if (khz>0 && khz<=10000000) { min=Math.min(min,khz);max=Math.max(max,khz); }
        }
        if(max==0) return NA;
        long lo=Math.round(min/1000.0),hi=Math.round(max/1000.0);
        return lo==hi ? hi+" MHz" : lo+"–"+hi+" MHz";
    }
    private String cpuLoad() {
        long now=SystemClock.elapsedRealtime(), process=android.os.Process.getElapsedCpuTime();
        long wallDelta=now-priorWall, processDelta=process-priorProcess;
        boolean comparable=priorWall>=0 && wallDelta>0 && wallDelta<=10000 && processDelta>=0;
        priorWall=now;priorProcess=process;
        String stat=line("/proc/stat");
        if(stat!=null && stat.startsWith("cpu ")) try {
            String[] fields=stat.split("\\s+");
            if(fields.length>=9) {
                long total=0,idle=0;
                for(int i=1;i<=8;i++){
                    long v=Long.parseLong(fields[i]); if(v<0) throw new NumberFormatException();
                    total=Math.addExact(total,v); if(i==4||i==5) idle=Math.addExact(idle,v);
                }
                long dt=total-priorTotal,di=idle-priorIdle;
                boolean valid=comparable&&priorTotal>=0&&dt>0&&di>=0&&di<=dt;
                priorTotal=total;priorIdle=idle;
                if(valid) return Math.round(100.0*(dt-di)/dt)+"%";
                return NA; // device counter needs a fresh baseline
            }
        } catch (RuntimeException malformed) {}
        priorTotal=priorIdle=-1;
        if(!comparable) return NA;
        double load=100.0*processDelta/(wallDelta*(double)Math.max(1,Runtime.getRuntime().availableProcessors()));
        return load>=0&&load<=100.5 ? "app "+Math.min(100,Math.round(load))+"%" : NA;
    }
    private String gpuLoad() {
        String s=line(GPU+"gpu_busy_percentage");
        if(s==null||!s.matches("[0-9]{1,3}\\s*%?")) return NA;
        try {int v=Integer.parseInt(s.replace("%","").trim());return v<=100?v+"%":NA;}
        catch(NumberFormatException bad){return NA;}
    }
    private String gpuClock() {
        if(!gpuDiscovered){
            gpuDiscovered=true;
            gpuFreq.add(GPU+"devfreq/cur_freq");gpuFreq.add(GPU+"gpuclk");
            try(var dirs=Files.newDirectoryStream(java.nio.file.Paths.get("/sys/class/devfreq"))){
                for(Path dir:dirs){
                    if(gpuFreq.size()>=18)break;
                    String leaf=dir.getFileName().toString().toLowerCase(Locale.ROOT);
                    if(leaf.matches("(?:[0-9a-f]+\\.)?(?:gpu|mali|kgsl-3d0)"))
                        gpuFreq.add(dir.resolve("cur_freq").toString());
                }
            } catch(java.io.IOException|SecurityException|java.nio.file.DirectoryIteratorException unavailable){}
        }
        for(String p:gpuFreq){long hz=number(p);if(hz>=1000000&&hz<=10000000000L)return Math.round(hz/1e6)+" MHz";}
        return NA;
    }
    private static String temperature(float c) {return Float.isFinite(c)?Math.round(c)+"°C":NA;}

    void sample(Context context,int mask) {
        String[] out=empty();
        if(HudMetrics.has(mask,HudMetrics.CPU_LOAD))out[HudMetrics.CPU_LOAD]=cpuLoad();
        if(HudMetrics.has(mask,HudMetrics.CPU_CLOCK))out[HudMetrics.CPU_CLOCK]=cpuClock();
        if(HudMetrics.has(mask,HudMetrics.GPU_LOAD))out[HudMetrics.GPU_LOAD]=gpuLoad();
        if(HudMetrics.has(mask,HudMetrics.GPU_CLOCK))out[HudMetrics.GPU_CLOCK]=gpuClock();
        if(HudMetrics.has(mask,HudMetrics.CPU_TEMP))out[HudMetrics.CPU_TEMP]=temperature(CpuTemperature.read(THERMAL));
        if(HudMetrics.has(mask,HudMetrics.GPU_TEMP))out[HudMetrics.GPU_TEMP]=temperature(CpuTemperature.readGpu(THERMAL));
        if(HudMetrics.has(mask,HudMetrics.THERMAL))out[HudMetrics.THERMAL]=ThermalWarnings.statusLabel(context);
        if(HudMetrics.has(mask,HudMetrics.GPU_MEMORY))out[HudMetrics.GPU_MEMORY]=GpuMemory.hudEstimate();
        if((mask&(HudMetrics.bit(HudMetrics.BATTERY_TEMP)|HudMetrics.bit(HudMetrics.POWER)|HudMetrics.bit(HudMetrics.BATTERY)))!=0)try{
            Intent power=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if(power!=null){
                int t=ThermalWarnings.batteryDeci(power);
                if(t!=Integer.MIN_VALUE)out[HudMetrics.BATTERY_TEMP]=Math.round(t/10f)+"°C";
                int level=BatteryWarnings.percent(power);
                if(level>=0)out[HudMetrics.BATTERY]=level+"%";
                if(HudMetrics.has(mask,HudMetrics.POWER)){
                    int mv=power.getIntExtra(BatteryManager.EXTRA_VOLTAGE,0);
                    BatteryManager manager=context.getSystemService(BatteryManager.class);
                    int ua=manager==null?Integer.MIN_VALUE:manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if(mv>0&&mv<=20000&&ua!=Integer.MIN_VALUE&&ua!=0)
                        out[HudMetrics.POWER]=String.format(Locale.US,"%+.1f W",ua*(double)mv/1e9);
                }
            }
        }catch(RuntimeException unavailable){}
        if(HudMetrics.has(mask,HudMetrics.RAM))try{
            ActivityManager manager=context.getSystemService(ActivityManager.class);
            if(manager!=null){
                var info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);
                if(info.totalMem>0&&info.availMem>=0&&info.availMem<=info.totalMem)
                    out[HudMetrics.RAM]=String.format(Locale.US,"%.1f / %.1f GiB",(info.totalMem-info.availMem)/1073741824.0,info.totalMem/1073741824.0);
            }
        }catch(RuntimeException unavailable){}
        if(HudMetrics.has(mask,HudMetrics.GAME_RAM))try{
            long pss=android.os.Debug.getPss();
            if(pss>0)out[HudMetrics.GAME_RAM]=String.format(Locale.US,"%.1f GiB",pss/1048576.0);
        }catch(RuntimeException unavailable){}
        values=out;
    }
}
