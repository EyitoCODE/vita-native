package dev.vitanative.library;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class GpuAttributionTrialTest {
    static final String P="aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", OTHER="bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", T="PCSA00011", V="01.00";
    static final long NOW=1_000_000L;
    static void ok(boolean b){if(!b)throw new AssertionError();}
    static GpuAttributionTrial.Mode select(Path r,String p,String t,String v,boolean fresh,boolean cap,boolean logOff){return GpuAttributionTrial.select(r,p,t,v,NOW,fresh,true,cap,logOff);}
    static boolean marker(String text,String p){return GpuAttributionTrial.capability(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)),p);}
    static final GpuAttributionTrial.Mode NONE=GpuAttributionTrial.Mode.NONE,GPU=GpuAttributionTrial.Mode.ATTRIBUTION,COPY=GpuAttributionTrial.Mode.FETCH_COPY;
    static final class Env implements GpuAttributionTrial.TrialEnv{
        Map<String,String> vars=new HashMap<>(); boolean failOn,failOff;
        public boolean off(String k){if(failOff)return false;vars.remove(k);return true;}
        public boolean on(String k){vars.put(k,"1");return !failOn;}
    }
    public static void main(String[] unused)throws Exception{
        Path r=Files.createTempDirectory("qa-attribution-test");
        String magic="gpu-attribution-qa-v1\nselected-nondefault-profile\n";
        ok(marker(magic,P)&&marker(magic,OTHER)&&!marker(magic,"default")&&!marker(magic+"x",P)&&!marker("",P));
        ok(!marker(magic.substring(0,magic.length()-1),P));
        ok(!GpuAttributionTrial.arm(r,"default",T,V,NOW));
        ok(!GpuAttributionTrial.arm(r,P,"../escape",V,NOW)&&!GpuAttributionTrial.arm(r,P,T,"../escape",NOW));
        ok(select(r,P,T,V,true,true,true)==NONE);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));
        ok(select(r,OTHER,T,V,true,true,true)==NONE&&select(r,P,"PCSA00012",V,true,true,true)==NONE&&select(r,P,T,"01.01",true,true,true)==NONE);
        ok(select(r,P,T,V,false,true,true)==NONE&&select(r,P,T,V,true,false,true)==NONE); // recreation and non-QA leave ticket
        ok(GpuAttributionTrial.armed(r,P,T,V,NOW));
        ok(select(r,P,T,V,true,true,false)==NONE); // already logging: consume without enabling, no automatic retry
        ok(!GpuAttributionTrial.armed(r,P,T,V,NOW)&&select(r,P,T,V,true,true,true)==NONE);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));ok(select(r,P,T,V,true,true,true)==GPU&&select(r,P,T,V,true,true,true)==NONE);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));ok(GpuAttributionTrial.cancel(r,P,T,V));ok(select(r,P,T,V,true,true,true)==NONE);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));ok(!GpuAttributionTrial.consume(r,P,T,V,NOW+600001));
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));ok(!GpuAttributionTrial.consume(r,P,T,V,NOW-1));
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));
        var pool=Executors.newFixedThreadPool(8); var wins=new AtomicInteger(); var start=new CountDownLatch(1); List<Future<?>> jobs=new ArrayList<>();
        for(int i=0;i<8;i++)jobs.add(pool.submit(()->{try{start.await();if(select(r,P,T,V,true,true,true)==GPU)wins.incrementAndGet();}catch(Exception e){throw new RuntimeException(e);}}));
        start.countDown();for(var f:jobs)f.get();pool.shutdown();ok(wins.get()==1);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW)); Path ticket=r.resolve("gpu-attribution-trial-v1/"+P+"-"+T+"-"+V+".ticket");
        // Simulate abrupt process death after atomic claim but before removal: original is absent and must never be retried.
        Files.move(ticket,ticket.resolveSibling("claim-dead.tmp"),StandardCopyOption.ATOMIC_MOVE);
        ok(select(r,P,T,V,true,true,true)==NONE);
        Files.writeString(ticket,"broken");ok(select(r,P,T,V,true,true,true)==NONE);
        Files.createDirectory(ticket);ok(!GpuAttributionTrial.arm(r,P,T,V,NOW)&&!GpuAttributionTrial.cancel(r,P,T,V)&&select(r,P,T,V,true,true,true)==NONE);Files.delete(ticket);
        Path outside=r.resolve("sentinel");Files.writeString(outside,"KEEP");
        try{Files.createSymbolicLink(ticket,outside);ok(select(r,P,T,V,true,true,true)==NONE&&Files.isSymbolicLink(ticket)&&Files.readString(outside).equals("KEEP"));Files.delete(ticket);}catch(java.nio.file.FileSystemException unavailable){System.out.println("Symlink privilege unavailable; no privilege change.");}
        Path otherRoot=Files.createTempDirectory("qa-attribution-parent-test");
        try{Files.createSymbolicLink(otherRoot.resolve("gpu-attribution-trial-v1"),r);ok(!GpuAttributionTrial.arm(otherRoot,P,T,V,NOW)&&!GpuAttributionTrial.cancel(otherRoot,P,T,V)&&select(otherRoot,P,T,V,true,true,true)==NONE);ok(Files.readString(outside).equals("KEEP"));}catch(java.nio.file.FileSystemException unavailable){System.out.println("Parent symlink privilege unavailable; no privilege change.");}
        // A concurrent or stale cross-mode arm fails closed at launch, never stacks experiments.
        ok(FetchCopyTrial.arm(r,P,T,V,NOW));ok(!GpuAttributionTrial.arm(r,P,T,V,NOW));ok(select(r,P,T,V,true,true,true)==COPY);
        ok(GpuAttributionTrial.arm(r,P,T,V,NOW));ok(FetchCopyTrial.arm(r,P,T,V,NOW));ok(select(r,P,T,V,true,true,true)==NONE&&select(r,P,T,V,true,true,true)==NONE);
        Env e=new Env();e.vars.put(GpuAttributionTrial.ENV,"1");e.vars.put(FetchCopyTrial.ENV,"1");ok(GpuAttributionTrial.clear(e)&&e.vars.isEmpty());
        ok(GpuAttributionTrial.activate(e,NONE,false)&&e.vars.isEmpty());
        ok(GpuAttributionTrial.activate(e,GPU,false)&&e.vars.isEmpty()); // never activate without standard sink
        ok(GpuAttributionTrial.activate(e,GPU,true)&&e.vars.equals(Map.of(GpuAttributionTrial.ENV,"1")));
        ok(GpuAttributionTrial.clear(e));e.failOn=true;ok(GpuAttributionTrial.activate(e,GPU,true)&&e.vars.isEmpty());
        e.failOff=true;ok(!GpuAttributionTrial.activate(e,GPU,true)&&!GpuAttributionTrial.clear(e));
        Map<String,String> nativeVars=new HashMap<>();nativeVars.put("RECOMP_PERF_LOG","0");
        GpuAttributionTrial.SinkEnv sink = new GpuAttributionTrial.SinkEnv(){
            public String get(String k){return nativeVars.get(k);}
            public boolean set(String k,String v){nativeVars.put(k,v);return true;}
        };
        Path dir=Files.createDirectory(r.resolve("native-report"));
        ok(GpuAttributionTrial.bindNativeSink(dir,sink)&&nativeVars.get("RECOMP_PERF_LOG_DIR").equals(dir.toString())&&nativeVars.get("RECOMP_PERF_LOG").equals("0"));
        nativeVars.put("RECOMP_PERF_LOG","1");ok(!GpuAttributionTrial.bindNativeSink(dir,sink));nativeVars.put("RECOMP_PERF_LOG","0");
        ok(!GpuAttributionTrial.bindNativeSink(dir.resolve("missing"),sink)&&!GpuAttributionTrial.bindNativeSink(Path.of("relative"),sink));
        GpuAttributionTrial.SinkEnv failSink=new GpuAttributionTrial.SinkEnv(){public String get(String k){return "0";}public boolean set(String k,String v){return false;}};
        GpuAttributionTrial.SinkEnv badReadback=new GpuAttributionTrial.SinkEnv(){public String get(String k){return "0";}public boolean set(String k,String v){return true;}};
        ok(!GpuAttributionTrial.bindNativeSink(dir,failSink)&&!GpuAttributionTrial.bindNativeSink(dir,badReadback));
        Path link=r.resolve("sink-link");try{Files.createSymbolicLink(link,dir);ok(!GpuAttributionTrial.bindNativeSink(link,sink));Files.delete(link);}catch(java.nio.file.FileSystemException unavailable){System.out.println("Sink symlink privilege unavailable on host.");}
        ok(GpuAttributionTrial.reservedEnv(GpuAttributionTrial.ENV)&&GpuAttributionTrial.reservedEnv(FetchCopyTrial.ENV)&&!GpuAttributionTrial.reservedEnv("RECOMP_PERF_LOG"));
        // UI request is one-shot, waits only for bounded resume/focus and never re-arms.
        var observation=new GpuAttributionTrial.Observation(10);
        ok(!observation.ready(9)&&observation.ready(10)&&!observation.ready(590010));
        ok(observation.request(50)&&observation.pending()&&!observation.request(51));
        ok(observation.waiting(2049)&&!observation.waiting(2050)&&!observation.take(2050));
        observation.end();ok(!observation.ready(55)&&!observation.take(55));
        observation=new GpuAttributionTrial.Observation(10);
        ok(observation.request(589999)&&!observation.waiting(590010));observation.end();
        observation=new GpuAttributionTrial.Observation(10);
        ok(observation.request(50)&&observation.take(100)&&observation.attempted()&&!observation.take(101)&&!observation.request(102));
        observation.end();ok(!observation.attempted()&&!observation.ready(100));
        System.out.println("PASS profile capability, title/version, logger-off-only, default/no-duplicate, expiry/cancel, process-death/restart, concurrent claim, malformed/symlink, conflict and env failure");
    }
}
