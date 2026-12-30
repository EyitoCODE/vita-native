package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.system.Os;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** Explicitly opted-in, app-private, per-profile/title measurement. No
 * recording when disabled; presentation modes are not a recording switch. */
public final class PerformanceLog {
    private static final int MAX_SESSIONS=12, FRAME_CAP=8<<20, SAMPLE_CAP=2<<20, NATIVE_CAP=(8<<20)+65536,
            MAX_INTERVALS=250000;
    private static final String ROOT="performance-v1";
    private static final String FRAMES="frames.csv", SAMPLES="samples.csv";
    private static final String FRAME_HEADER="elapsed_guest_ns,guest_frame_ns,segment\n";
    private static final String SAMPLE_HEADER="elapsed_ms,guest_fps_recent,generated_fps,posted_fps,generated_counter_kind,spv_cache_misses_total,pipeline_prepared_total,pipeline_live_total,hitches_ge_50ms,long_stalls_gt_500ms,ring_overwritten_intervals,cpu_load,cpu_clock,gpu_load,gpu_clock,system_ram,app_pss,gpu_sampled_texture_estimate,cpu_temp,gpu_temp,battery_temp,android_thermal,battery_percent,battery_power,render_buffer\n";

    record Report(String profile,String title,String id) {}
    private final Context context;
    private final Report report;
    private final Path session;
    private final boolean nativeOnly;
    private final ScheduledExecutorService io=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"vita-performance"));
    private final HudFrameSamples frames=new HudFrameSamples();
    private final GuestFrameTrace trace=new GuestFrameTrace();
    private final HudSensors sensors=new HudSensors();
    private final long[] ring=new long[HudFrameSamples.RING_SIZE];
    private final long startNs=System.nanoTime(), startMs=SystemClock.elapsedRealtime();
    private final BufferedWriter frameOut,sampleOut;
    private ScheduledFuture<?> future;
    private volatile boolean active,closed,full;
    private boolean flipApi=true,shaderApi=true,pipelineApi=true,renderApi=true;
    private long frameBytes=FRAME_HEADER.length(),sampleBytes=SAMPLE_HEADER.length(),captured,lastSample,lastResources;
    private long oldGenerated=-1,oldPosted=-1,oldSession=-1;
    private boolean oldKind;
    private volatile long[] pendingGuest;
    private long[] previousTrace;
    private PerformanceLog(Context c,Report report,Path dir,BufferedWriter f,BufferedWriter s,boolean nativeOnly){
        context=c.getApplicationContext();this.report=report;session=dir;frameOut=f;sampleOut=s;this.nativeOnly=nativeOnly;
    }
    private static boolean validProfile(String p){return p!=null&&(p.equals("default")||p.matches("[a-f0-9-]{36}"));}
    private static boolean validId(String id){return id!=null&&id.matches("session-[a-f0-9-]{36}");}
    private static boolean enabled(Activity a){
        var b=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if(b==null)return false;
        try {
            String raw=b.getString("runtime_settings","{}");
            return raw.length()<=32768&&"1".equals(new org.json.JSONObject(raw).optString("perf_log","0"));
        }catch(RuntimeException|org.json.JSONException malformed){return false;}
    }
    private static Path dir(Path base,String name,boolean create)throws IOException{
        Path p=base.resolve(name);
        if(create&&!Files.exists(p,LinkOption.NOFOLLOW_LINKS)){
            try{Files.createDirectory(p);}catch(FileAlreadyExistsException concurrent){}
        }
        if(!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p))throw new IOException("Unsafe or unavailable report directory");
        return p;
    }
    private static Path scope(Context c,String profile,String title,boolean create)throws IOException{
        if(!validProfile(profile)||!HostedBuild.validTitle(title))throw new IOException("Invalid report scope");
        return dir(dir(dir(c.getFilesDir().toPath(),ROOT,create),profile,create),title,create);
    }
    private static Path session(Context c,Report r)throws IOException{
        if(!validId(r.id()))throw new IOException("Invalid report ID");
        return dir(scope(c,r.profile(),r.title(),false),r.id(),false);
    }
    /** Configure before SDL, override old saved native settings even when
     * disabled, and route the existing Build 55 native log into this unique
     * private session for actual renderer compile/wait data. */
    public static PerformanceLog configure(Activity a,String title,String profile){
        return configure(a,title,profile,false);
    }
    /** Called only after a valid internal attribution ticket has been consumed.
     * Create the normal bounded private report sink, leave native logger OFF,
     * and do not schedule Java measurement. Manual native log toggle owns timing. */
    public static PerformanceLog configureQaNativeOnly(Activity a,String title,String profile){
        return configure(a,title,profile,true);
    }
    private static PerformanceLog configure(Activity a,String title,String profile,boolean nativeOnly){
        try {Os.setenv("RECOMP_PERF_LOG","0",true);Os.unsetenv("RECOMP_PERF_LOG_DIR");}
        catch(Exception unavailable){return null;}
        if(nativeOnly?enabled(a):!enabled(a))return null;
        BufferedWriter f=null,s=null;
        try {
            Path base=scope(a,profile,title,true);
            Path lock=base.resolve(".create.lock");
            Report report;
            Path target;
            try(var ch=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                    var held=ch.tryLock()){
                if(held==null)throw new IOException("Report storage is busy");
                int count=0;
                try(var ds=Files.newDirectoryStream(base,"session-*")){
                    for(Path p:ds)if(validId(p.getFileName().toString()))count++;
                }
                if(count>=MAX_SESSIONS)throw new IOException("Report limit reached (12 per game/profile)");
                report=new Report(profile,title,"session-"+UUID.randomUUID());
                target=dir(base,report.id(),true);
            }
            Path nativePath=dir(target,"native",true);
            f=Files.newBufferedWriter(target.resolve(FRAMES),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            s=Files.newBufferedWriter(target.resolve(SAMPLES),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            f.write(FRAME_HEADER);f.flush();s.write(SAMPLE_HEADER);s.flush();
            // The archived C logger has a bounded path buffer and 8 MiB cap.
            String dest=nativePath.toString();
            if(nativeOnly){
                if(!GpuAttributionTrial.bindNativeSink(nativePath,new GpuAttributionTrial.SinkEnv(){
                    public String get(String k){return Os.getenv(k);}
                    public boolean set(String k,String v){try{Os.setenv(k,v,true);return true;}catch(android.system.ErrnoException unavailable){return false;}}
                }))throw new IOException("QA native report sink unavailable");
            }else if(dest.getBytes(StandardCharsets.UTF_8).length<500){
                Os.setenv("RECOMP_PERF_LOG_DIR",dest,true);
                Os.setenv("RECOMP_PERF_LOG","1",true);
            }
            return new PerformanceLog(a,report,target,f,s,nativeOnly);
        }catch(Exception unavailable){
            try{Os.setenv("RECOMP_PERF_LOG","0",true);Os.unsetenv("RECOMP_PERF_LOG_DIR");}catch(Exception ignored){}
            try{if(f!=null)f.close();}catch(IOException ignored){}
            try{if(s!=null)s.close();}catch(IOException ignored){}
            Toast.makeText(a,R.string.perf_unavailable,Toast.LENGTH_LONG).show();
            android.util.Log.w("VitaPerf","Performance log not started",unavailable);
            return null;
        }
    }
    public synchronized void resume(){
        if(nativeOnly||closed||full||active)return;
        active=true;
        io.execute(()->{frames.discontinuity();trace.reset();oldSession=-1;lastSample=lastResources=0;});
        future=io.scheduleWithFixedDelay(this::tick,0,200,TimeUnit.MILLISECONDS);
    }
    public synchronized void pause(){
        if(nativeOnly)return;
        active=false;if(future!=null){future.cancel(false);future=null;}
        if(!closed)io.execute(()->{
            long[] data=trace.snapshot();
            if(data.length>=101)previousTrace=data;
            flush();
        });
    }
    public synchronized void close(){
        if(closed)return;
        pause();closed=true;
        io.execute(()->{
            flush();
            try{frameOut.close();}catch(IOException ignored){}
            try{sampleOut.close();}catch(IOException ignored){}
            try {
                Path file=session.resolve("summary.txt");
                Files.write(file,summary(report,readComplete(session.resolve(FRAMES),FRAME_CAP)).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            }catch(IOException ignored){} // recover from raw logs if process exits first
        });
        io.shutdown();
    }
    private void flush(){try{frameOut.flush();sampleOut.flush();}catch(IOException failure){stopAtLimit();}}
    private synchronized void stopAtLimit(){
        if(full)return;full=true;active=false;
        if(future!=null){future.cancel(false);future=null;}
        try{Files.write(session.resolve("capture-status.txt"),"Java capture stopped at size/sample limit or write failure. Report covers recorded prefix only.\n".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);}catch(IOException ignored){}
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->Toast.makeText(context,R.string.perf_limit,Toast.LENGTH_LONG).show());
    }
    private void frame(long end,long ns,long segment){
        if(full)return;
        String row=Math.max(0,end-startNs)+","+ns+","+segment+"\n";
        if(captured>=MAX_INTERVALS||frameBytes+row.length()>FRAME_CAP){stopAtLimit();return;}
        try{frameOut.write(row);captured++;frameBytes+=row.length();}catch(IOException failure){stopAtLimit();}
    }
    private static String num(double n){return Double.isFinite(n)&&n>=0?String.format(Locale.US,"%.2f",n):"";}
    private static String csv(String s){
        // Labels are local sensor strings, not identifiers or file paths.
        if(s==null||s.equals("-"))return "";
        return "\""+s.replace("\"","\"\"").replace("\r"," ").replace("\n"," ")+"\"";
    }
    private void tick(){
        if(!active||full||closed)return;
        try{
            long now=SystemClock.elapsedRealtime();
            long flips=0;
            if(flipApi)try{flips=GameHud.snapshot(ring);frames.sampleTimed(flips,ring,this::frame);trace.sample(flips,ring);}
            catch(UnsatisfiedLinkError absent){flipApi=false;}
            if(now-lastResources>=2000||lastResources==0){sensors.sample(context,HudMetrics.SENSORS);lastResources=now;}
            if(lastSample!=0&&now-lastSample<1000)return;
            var fg=FrameGeneration.counters();long dt=now-lastSample;
            double gen=Double.NaN,post=Double.NaN;
            if(fg!=null){
                if(lastSample>0&&fg.session()==oldSession){
                    if(oldKind==fg.generatedPosted())gen=HudPresentation.counterRate(oldGenerated,fg.generated(),dt);
                    post=HudPresentation.counterRate(oldPosted,fg.posted(),dt);
                }
                oldSession=fg.session();oldKind=fg.generatedPosted();oldGenerated=fg.generated();oldPosted=fg.posted();
            }else oldSession=-1;
            String miss="",prepared="",live="",resolution="";
            if(shaderApi)try{long q=GameHud.shaderCounts();miss=Long.toString(Math.max(0,(q&0xffffffffL)-(q>>>32)));}
            catch(UnsatisfiedLinkError absent){shaderApi=false;}
            if(pipelineApi)try{long q=GameHud.pipelineCounts();prepared=Long.toString(q>>>32);live=Long.toString(q&0xffffffffL);}
            catch(UnsatisfiedLinkError absent){pipelineApi=false;}
            if(renderApi)try{var d=RenderResolution.unpack(GameHud.renderDimensions());if(d!=null)resolution=d.label();}
            catch(UnsatisfiedLinkError absent){renderApi=false;}
            StringBuilder row=new StringBuilder().append(now-startMs).append(',').append(flipApi&&flips>0?num(frames.recentRate(ring,System.nanoTime())):"")
                    .append(',').append(num(gen)).append(',').append(num(post)).append(',').append(fg==null?"unavailable":fg.generatedPosted()?"posted":"engine")
                    .append(',').append(miss).append(',').append(prepared).append(',').append(live)
                    .append(',').append(frames.hitches()).append(',').append(frames.longStalls()).append(',').append(frames.overwritten());
            String[] v=sensors.values;
            for(int i:new int[]{HudMetrics.CPU_LOAD,HudMetrics.CPU_CLOCK,HudMetrics.GPU_LOAD,HudMetrics.GPU_CLOCK,HudMetrics.RAM,HudMetrics.GAME_RAM,HudMetrics.GPU_MEMORY,HudMetrics.CPU_TEMP,HudMetrics.GPU_TEMP,HudMetrics.BATTERY_TEMP,HudMetrics.THERMAL,HudMetrics.BATTERY,HudMetrics.POWER})
                row.append(',').append(csv(v[i]));
            row.append(',').append(csv(resolution)).append('\n');
            int bytes=row.toString().getBytes(StandardCharsets.UTF_8).length;
            if(sampleBytes+bytes>SAMPLE_CAP){stopAtLimit();flush();return;}
            sampleOut.write(row.toString());sampleBytes+=bytes;lastSample=now;flush();
        }catch(IOException|RuntimeException failure){stopAtLimit();flush();}
    }

    static List<Report> reports(Context c,String profile,String title){
        var found=new ArrayList<Report>();
        try(var ds=Files.newDirectoryStream(scope(c,profile,title,false),"session-*")){
            for(Path p:ds)if(validId(p.getFileName().toString())&&Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)
                    &&Files.isRegularFile(p.resolve(FRAMES),LinkOption.NOFOLLOW_LINKS))
                found.add(new Report(profile,title,p.getFileName().toString()));
            found.sort((a,b)->Long.compare(modified(c,b),modified(c,a)));
        }catch(IOException|RuntimeException absent){}
        return List.copyOf(found);
    }
    private static long modified(Context c,Report r){try{return Files.getLastModifiedTime(session(c,r).resolve(FRAMES),LinkOption.NOFOLLOW_LINKS).toMillis();}catch(IOException e){return 0;}}
    static String label(Context c,Report r){return java.text.DateFormat.getDateTimeInstance().format(new Date(modified(c,r)));}

    /** Snapshot a bounded complete-line prefix even while native writer
     * appends. Never include arbitrary files, symlinks, paths or game data. */
    private static byte[] readComplete(Path p,int cap)throws IOException{
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p))throw new IOException("Report file missing");
        byte[] data;
        try(var in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){data=StreamReads.read(in,cap+1);}
        if(data.length>cap)throw new IOException("Report exceeds limit");
        int n=data.length;while(n>0&&data[n-1]!='\n')n--;
        return Arrays.copyOf(data,n);
    }
    static String latestStatistics(Context context, String profile, String title) {
        try {
            var list = reports(context, profile, title);
            if (!list.isEmpty()) {
                var report = list.get(0);
                return previewStatistics(report, readComplete(session(context, report).resolve(FRAMES), FRAME_CAP));
            }
        } catch (IOException | RuntimeException unavailable) {
            // Missing, changed or invalid evidence must never be presented as measured zero.
        }
        return "Guest FPS unavailable";
    }

    static String previewStatistics(Report report, byte[] bytes) throws IOException {
        String summary = summary(report, bytes);
        return summary.substring(summary.indexOf("Complete intervals:"), summary.indexOf("\nIntervals exclude"));
    }

    private static String summary(Report report,byte[] raw)throws IOException{
        long[] ns=new long[MAX_INTERVALS];int n=0;double sum=0;long min=Long.MAX_VALUE,max=0,hitches=0,longStalls=0;
        try(var in=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(raw),StandardCharsets.UTF_8))){
            if(!FRAME_HEADER.trim().equals(in.readLine()))throw new IOException("Invalid frame log");
            String line;
            while((line=in.readLine())!=null){
                String[] f=line.split(",",-1);if(f.length!=3||n>=ns.length)throw new IOException("Invalid bounded frame entry");
                long dt;
                try{dt=Long.parseLong(f[1]);}catch(NumberFormatException bad){throw new IOException("Invalid frame interval",bad);}
                if(dt<=0)throw new IOException("Invalid frame interval");
                ns[n++]=dt;sum+=dt;min=Math.min(min,dt);max=Math.max(max,dt);
                if(dt>=HudFrameSamples.HITCH_NS)hitches++;
                if(dt>HudFrameSamples.LONG_STALL_NS)longStalls++;
            }
        }
        Arrays.sort(ns,0,n);
        return "Vita Native performance report (guest flips)\nTitle: "+report.title()+"\n"
                +"Complete intervals: "+n+"\nAverage FPS: "+(n==0?"unavailable":num(n*1e9/sum))
                +"\nMinimum instantaneous FPS: "+(n==0?"unavailable":num(1e9/max))
                +"\nMaximum instantaneous FPS: "+(n==0?"unavailable":num(1e9/min))
                +"\n1% low FPS: "+tail(ns,n,100)+"\n0.1% low FPS: "+tail(ns,n,1000)
                +"\nLongest frame ms: "+(n==0?"unavailable":num(max/1e6))
                +"\nFrame spikes >=50 ms: "+hitches+"\nLong stalls >500 ms: "+longStalls
                +"\nIntervals exclude paused scenes and lost ring entries; gaps remain visible in segment IDs."
                +"\nPercentile lows are reciprocal mean of slowest floor(n/divisor) frames; unavailable if sample count is insufficient."
                +"\nSamples include device or explicitly labeled app CPU, resource/temperature history and live shader/pipeline counts."
                +"\nNative CSV (if present) reports actual build and wait ms per guest frame on its own runtime clock; not all frame spikes are shader stalls."
                +"\nUnavailable readings are blank/dash or native -1. No panel refresh inferred from guest timing.\n";
    }
    private static String tail(long[] sorted,int n,int divisor){
        if(n<divisor)return "unavailable";
        int count=n/divisor;double sum=0;for(int i=n-count;i<n;i++)sum+=sorted[i];
        return num(count*1e9/sum);
    }
    private static void entry(ZipOutputStream z,String name,byte[] b)throws IOException{
        z.putNextEntry(new ZipEntry(name));z.write(b);z.closeEntry();
    }
    /** Existing engine CSV records average shader build/wait milliseconds
     * per guest frame during each native sample. These are not per-frame
     * causality claims. Summarize only valid nonnegative native fields. */
    private static String nativeWaitSummary(Collection<byte[]> logs)throws IOException{
        double maxWait=-1,maxBuild=-1;long positive=0,known=0;
        for(byte[] log:logs)try(var in=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(log),StandardCharsets.UTF_8))){
            int wait=-1,build=-1;String line;
            while((line=in.readLine())!=null){
                if(line.startsWith("#"))continue;
                String[] row=line.split(",",-1);
                if(line.startsWith("t_s,")){
                    wait=Arrays.asList(row).indexOf("wait_ms");
                    build=Arrays.asList(row).indexOf("build_ms");continue;
                }
                if(wait<0||build<0||row.length<=Math.max(wait,build))continue;
                try{
                    double w=Double.parseDouble(row[wait]),b=Double.parseDouble(row[build]);
                    if(Double.isFinite(w)&&w>=0){maxWait=Math.max(maxWait,w);known++;if(w>0)positive++;}
                    if(Double.isFinite(b)&&b>=0)maxBuild=Math.max(maxBuild,b);
                }catch(NumberFormatException unavailable){}
            }
        }
        if(known==0&&maxBuild<0)return "Native shader compile/wait statistics: unavailable.\n";
        return "Native maximum sampled mean shader build ms/frame: "+(maxBuild<0?"unavailable":num(maxBuild))
                +"\nNative maximum sampled mean shader/pipeline wait ms/frame: "+(known==0?"unavailable":num(maxWait))
                +"\nNative sample windows reporting positive build wait: "+positive+" / "+known
                +"\nThese are native interval averages, not proof that a specific guest frame spike was shader-related.\n";
    }
    static void export(Context c,Report r,Uri uri)throws IOException{
        if(uri==null||!"content".equals(uri.getScheme()))throw new IOException("Choose a document destination");
        Path d=session(c,r);
        byte[] raw=readComplete(d.resolve(FRAMES),FRAME_CAP),samples=readComplete(d.resolve(SAMPLES),SAMPLE_CAP);
        var nativeFiles=new LinkedHashMap<String,byte[]>();
        Path nativeDir=d.resolve("native");
        if(Files.isDirectory(nativeDir,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(nativeDir)){
            try(var ds=Files.newDirectoryStream(nativeDir,"perf-*.csv")){
                for(Path p:ds){
                    if(nativeFiles.size()>=2)break;
                    String name=p.getFileName().toString();
                    if(!name.matches("perf-[0-9]{8}-[0-9]{6}\\.csv")||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p))continue;
                    nativeFiles.put("native/"+name,readComplete(p,NATIVE_CAP));
                }
            }
        }
        String summary=summary(r,raw)+nativeWaitSummary(nativeFiles.values());
        Path status=d.resolve("capture-status.txt");
        byte[] stopped=Files.isRegularFile(status,LinkOption.NOFOLLOW_LINKS)?readComplete(status,1024):null;
        if(stopped!=null)summary+=new String(stopped,StandardCharsets.UTF_8);
        try(var stream=c.getContentResolver().openOutputStream(uri,"wt")){
            if(stream==null)throw new IOException("No report output");
            try(var z=new ZipOutputStream(stream)){
                entry(z,"summary.txt",summary.getBytes(StandardCharsets.UTF_8));entry(z,FRAMES,raw);entry(z,SAMPLES,samples);
                for(var file:nativeFiles.entrySet())entry(z,file.getKey(),file.getValue());
            }
        }
    }
    public void chooseExport(Activity a,int request){
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE,"vita-native-"+report.title()+"-performance.zip");
        try{a.startActivityForResult(picker,request);}
        catch(android.content.ActivityNotFoundException unavailable){Toast.makeText(a,R.string.perf_unavailable,Toast.LENGTH_SHORT).show();}
    }
    public void saveReport(Activity a,Uri uri){
        if(uri==null||closed)return;
        io.execute(()->{flush();try{export(context,report,uri);message(a,R.string.perf_exported);}
            catch(Exception failure){message(a,R.string.perf_export_failed);}});
    }
    public void chooseGuestFrames(Activity a,int request){
        if(closed)return;
        io.execute(()->{
            long[] traceCopy=trace.snapshot();
            if(traceCopy.length<101 && previousTrace!=null)traceCopy=previousTrace;
            if(traceCopy.length<101){message(a,R.string.perf_trace_insufficient);return;}
            pendingGuest=traceCopy;
            a.runOnUiThread(()->{
                if(a.isFinishing()||a.isDestroyed()){pendingGuest=null;return;}
                Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/csv").putExtra(Intent.EXTRA_TITLE,"vita-native-guest-frame-times.csv");
                try{a.startActivityForResult(picker,request);}
                catch(android.content.ActivityNotFoundException absent){pendingGuest=null;message(a,R.string.perf_unavailable);}
            });
        });
    }
    public void saveGuestFrames(Activity a,Uri uri){
        long[] data=pendingGuest;pendingGuest=null;
        if(uri==null||data==null||closed)return;
        io.execute(()->{
            try(var stream=context.getContentResolver().openOutputStream(uri,"wt")){
                if(stream==null)throw new IOException("No output");
                var out=new BufferedWriter(new OutputStreamWriter(stream,StandardCharsets.UTF_8));
                out.write("elapsed_guest_ns,guest_frame_ns\n");
                for(int i=1;i<data.length;i++)out.write((data[i]-data[0])+","+(data[i]-data[i-1])+"\n");
                out.flush();message(a,R.string.perf_exported);
            }catch(Exception failure){message(a,R.string.perf_export_failed);}
        });
    }
    private static void message(Activity a,int id){a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed())Toast.makeText(a,id,Toast.LENGTH_SHORT).show();});}
}
