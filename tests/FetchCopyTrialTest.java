package dev.vitanative.library;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class FetchCopyTrialTest{
    static void require(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("fetch-copy-test");
        require(FetchCopyTrial.enterGameProcess());
        require(!FetchCopyTrial.enterGameProcess());
        long now=1000000L;
        String p="default",t="PCSA00011",v="01.00",other="aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
        require(!FetchCopyTrial.consume(root,p,t,v,now));
        require(!FetchCopyTrial.arm(root,"../escape",t,v,now));
        require(!FetchCopyTrial.arm(root,p,"../escape",v,now));
        require(!FetchCopyTrial.arm(root,p,t,"../escape",now));
        require(FetchCopyTrial.arm(root,p,t,v,now));
        require(FetchCopyTrial.armed(root,p,t,v,now));
        require(!FetchCopyTrial.consume(root,other,t,v,now));
        require(!FetchCopyTrial.consume(root,p,"PCSA00012",v,now));
        require(!FetchCopyTrial.consume(root,p,t,"01.01",now));
        require(FetchCopyTrial.consume(root,p,t,v,now));
        require(!FetchCopyTrial.consume(root,p,t,v,now));
        require(FetchCopyTrial.arm(root,p,t,v,now));
        require(!FetchCopyTrial.consume(root,p,t,v,now+600001));
        require(FetchCopyTrial.arm(root,p,t,v,now));
        require(!FetchCopyTrial.consume(root,p,t,v,now-1));
        require(FetchCopyTrial.arm(root,p,t,v,now));
        require(FetchCopyTrial.cancel(root,p,t,v));
        require(!FetchCopyTrial.consume(root,p,t,v,now));
        require(FetchCopyTrial.arm(root,p,t,v,now));
        var pool=Executors.newFixedThreadPool(8);
        var wins=new AtomicInteger();var start=new CountDownLatch(1);
        var tasks=new Future<?>[8];
        for(int i=0;i<tasks.length;i++)tasks[i]=pool.submit(()->{try{start.await();if(FetchCopyTrial.consume(root,p,t,v,now))wins.incrementAndGet();}catch(InterruptedException e){throw new RuntimeException(e);}});
        start.countDown();for(var f:tasks)f.get();pool.shutdown();require(wins.get()==1);
        require(!FetchCopyTrial.armed(root,p,t,v,now));
        Path outside=root.resolve("sentinel");Files.writeString(outside,"KEEP");
        Path path=root.resolve("fetch-copy-trial-v1/default-PCSA00011-01.00.ticket");
        try{Files.createSymbolicLink(path,outside);require(!FetchCopyTrial.consume(root,p,t,v,now));require(Files.readString(outside).equals("KEEP"));require(Files.isSymbolicLink(path));Files.delete(path);}catch(java.nio.file.FileSystemException unavailable){System.out.println("Symlink creation unavailable on host; no privilege change.");}
        Files.createDirectory(path);require(!FetchCopyTrial.consume(root,p,t,v,now));require(!FetchCopyTrial.cancel(root,p,t,v));require(!FetchCopyTrial.arm(root,p,t,v,now));require(Files.isDirectory(path));Files.delete(path);
        Files.writeString(path,"broken");require(!FetchCopyTrial.consume(root,p,t,v,now));
        Path otherRoot=Files.createTempDirectory("fetch-copy-parent-test");
        try{Files.createSymbolicLink(otherRoot.resolve("fetch-copy-trial-v1"),root);require(!FetchCopyTrial.arm(otherRoot,p,t,v,now));require(!FetchCopyTrial.consume(otherRoot,p,t,v,now));require(!FetchCopyTrial.cancel(otherRoot,p,t,v));require(Files.readString(outside).equals("KEEP"));}catch(java.nio.file.FileSystemException unavailable){System.out.println("Parent symlink creation unavailable on host; no privilege change.");}
        System.out.println("PASS scoped 10-minute one-shot, expiry/cancel, concurrent consume, malformed/symlink fail-closed;");
    }
}
