package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** One-launch, app-private diagnostics ticket. Never a saved runtime setting.
 * Atomic consumption happens before native startup, so a crash/relaunch cannot
 * repeat the experiment; invalid, expired and unavailable state fail closed. */
public final class GpuAttributionTrial {
    private GpuAttributionTrial() {}
    private static final long TTL_MS = 10 * 60 * 1000L;
    public static final String ENV = "VITANATIVE_GPU_ATTRIBUTION_ONCE";
    public static final String CAPABILITY = "qa/gpu-attribution-v1.txt";
    private static final String MAGIC = "gpu-attribution-qa-v1\nselected-nondefault-profile\n";
    public enum Mode { NONE, FETCH_COPY, ATTRIBUTION }
    /** Private internal marker permits only an explicitly selected non-default UUID. */
    public static boolean capability(java.io.InputStream in,String profile) {
        if(profile==null||!profile.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))return false;
        try {
            byte[] expected=MAGIC.getBytes(StandardCharsets.US_ASCII);
            for(byte b:expected)if(in.read()!=(b&255))return false;
            return in.read()==-1;
        } catch(IOException|RuntimeException invalid){return false;}
    }
    /** A first-process launch may claim each eligible ticket once. If both
     * exist (including a concurrent arm), consume both and select neither. */
    public static Mode select(Path cache,String profile,String title,String version,long now,
                              boolean fresh,boolean fetchEligible,boolean attributionScoped,boolean startupLoggerOff) {
        if(!fresh)return Mode.NONE;
        boolean gpu=attributionScoped&&consume(cache,profile,title,version,now);
        boolean fetch=fetchEligible&&FetchCopyTrial.consume(cache,profile,title,version,now);
        if(gpu==fetch || (gpu&&!startupLoggerOff))return Mode.NONE;
        return gpu?Mode.ATTRIBUTION:Mode.FETCH_COPY;
    }
    public static boolean reservedEnv(String key){return ENV.equals(key)||FetchCopyTrial.ENV.equals(key);}
    /** Never allow inherited/launch descriptor trial flags. A failed clear
     * blocks SDL startup instead of trusting stale process state. */
    public interface TrialEnv { boolean off(String key); boolean on(String key); }
    public static boolean clear(TrialEnv env) {
        boolean a=env.off(ENV),b=env.off(FetchCopyTrial.ENV);return a&&b;
    }
    public static boolean activate(TrialEnv env,Mode mode,boolean sinkReady) {
        if(mode==Mode.NONE)return true;
        if(mode==Mode.ATTRIBUTION&&!sinkReady)return clear(env);
        if(env.on(mode==Mode.ATTRIBUTION?ENV:FetchCopyTrial.ENV))return true;
        return clear(env); // no retry; ticket already consumed; block startup if off failed
    }
    /** Native log initially OFF, but subsequent manual toggle must write to
     * the bounded private report directory verified by PerformanceLog. */
    public interface SinkEnv { String get(String key); boolean set(String key,String value); }
    public static boolean bindNativeSink(Path dir,SinkEnv env) {
        try {
            if(dir==null||!dir.isAbsolute()||!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(dir))return false;
            String path=dir.toString();
            if(path.getBytes(StandardCharsets.UTF_8).length>=500||!"0".equals(env.get("RECOMP_PERF_LOG")))return false;
            return env.set("RECOMP_PERF_LOG_DIR",path)&&path.equals(env.get("RECOMP_PERF_LOG_DIR"))&&"0".equals(env.get("RECOMP_PERF_LOG"));
        } catch(RuntimeException unavailable){return false;}
    }
    /** Main-thread only, process-local control; no permission survives recreation. */
    public static final class Observation {
        private final long armedAt;
        private long requestedAt;
        private int state; // 0 ready, 1 requested, 2 native attempt issued, 3 ended
        public Observation(long now){armedAt=now;}
        public boolean ready(long now){return state==0&&now>=armedAt&&now-armedAt<590_000L;}
        public boolean request(long now){if(!ready(now))return false;requestedAt=now;state=1;return true;}
        public boolean waiting(long now){return state==1&&now>=requestedAt&&now-requestedAt<2000L&&now>=armedAt&&now-armedAt<590_000L;}
        public boolean take(long now){if(!waiting(now))return false;state=2;return true;}
        public boolean attempted(){return state==2;}
        public boolean pending(){return state==1;}
        public void end(){state=3;}
    }
    private static boolean safeDirectory(Path file) {
        return Files.isDirectory(file.getParent().getParent(),LinkOption.NOFOLLOW_LINKS)
                && Files.isDirectory(file.getParent(),LinkOption.NOFOLLOW_LINKS);
    }
    private static Path ticket(Path cache,String profile,String title,String version) {
        if(cache==null || profile==null || !profile.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                || title==null || !title.matches("[A-Z]{4}[0-9]{5}")
                || version==null || !version.matches("[0-9]{1,4}\\.[0-9]{1,2}")) return null;
        return cache.resolve("gpu-attribution-trial-v1").resolve(profile+"-"+title+"-"+version+".ticket");
    }
    private static boolean fresh(Path file,long now) {
        try {
            if(now<0 || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return false;
            byte[] bytes;
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){var b=new java.io.ByteArrayOutputStream(33);for(int i=0;i<33;i++){int c=in.read();if(c<0)break;b.write(c);}bytes=b.toByteArray();}
            if(bytes.length>32)return false;
            String text=new String(bytes,StandardCharsets.US_ASCII);
            if(!text.matches("[0-9]{1,19}"))return false;
            long t=Long.parseLong(text);
            return t>=0 && t<=now && now-t<=TTL_MS;
        } catch(IOException|RuntimeException invalid){return false;}
    }
    public static boolean armed(Path cache,String profile,String title,String version,long now){
        Path file=ticket(cache,profile,title,version);
        return file!=null && safeDirectory(file) && fresh(file,now);
    }
    public static boolean arm(Path cache,String profile,String title,String version,long now) {
        Path file=ticket(cache,profile,title,version);
        if(file==null||now<0||FetchCopyTrial.armed(cache,profile,title,version,now))return false;
        Path tmp=null;
        try {
            if(!Files.isDirectory(file.getParent().getParent(),LinkOption.NOFOLLOW_LINKS))return false;
            if(Files.exists(file.getParent(),LinkOption.NOFOLLOW_LINKS) && !safeDirectory(file))return false;
            Files.createDirectories(file.getParent());
            if(!safeDirectory(file) || Files.isDirectory(file,LinkOption.NOFOLLOW_LINKS))return false;
            tmp=Files.createTempFile(file.getParent(),"arm-",".tmp");
            Files.write(tmp,Long.toString(now).getBytes(StandardCharsets.US_ASCII));
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch(IOException|RuntimeException unavailable){return false;}
        finally{if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(IOException|RuntimeException ignored){}}
    }
    public static boolean cancel(Path cache,String profile,String title,String version){
        Path file=ticket(cache,profile,title,version);
        if(file==null)return false;
        try{if(!safeDirectory(file)||Files.isDirectory(file,LinkOption.NOFOLLOW_LINKS))return false;Files.deleteIfExists(file);return true;}catch(IOException|RuntimeException unavailable){return false;}
    }
    public static boolean consume(Path cache,String profile,String title,String version,long now) {
        Path file=ticket(cache,profile,title,version);
        if(file==null||!safeDirectory(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return false;
        Path claim=file.resolveSibling("claim-"+UUID.randomUUID()+".tmp");
        boolean moved=false;
        try {
            Files.move(file,claim,StandardCopyOption.ATOMIC_MOVE);
            moved=true;
            boolean valid=fresh(claim,now);
            // Only a successfully removed claim can enable a trial. Another process
            // cannot claim the original name again, even if this process crashes.
            return Files.deleteIfExists(claim)&&valid;
        } catch(IOException|RuntimeException unavailable){return false;}
        finally{if(moved)try{Files.deleteIfExists(claim);}catch(IOException|RuntimeException ignored){}}
    }
}
