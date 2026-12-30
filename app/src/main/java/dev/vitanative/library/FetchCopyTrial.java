package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** One-launch, app-private diagnostics ticket. Never a saved runtime setting.
 * Atomic consumption happens before native startup, so a crash/relaunch cannot
 * repeat the experiment; invalid, expired and unavailable state fail closed. */
public final class FetchCopyTrial {
    private FetchCopyTrial() {}
    private static final long TTL_MS = 10 * 60 * 1000L;
    public static final String ENV = "VITANATIVE_FETCH_COPY_ONCE";
    private static final AtomicBoolean GAME_PROCESS_ENTERED = new AtomicBoolean();
    /** Called only by NativActivity: the first activity in this game process may claim a ticket. */
    public static boolean enterGameProcess() { return GAME_PROCESS_ENTERED.compareAndSet(false,true); }
    private static boolean safeDirectory(Path file) {
        return Files.isDirectory(file.getParent().getParent(),LinkOption.NOFOLLOW_LINKS)
                && Files.isDirectory(file.getParent(),LinkOption.NOFOLLOW_LINKS);
    }
    private static Path ticket(Path cache,String profile,String title,String version) {
        if(cache==null || profile==null || !profile.matches("default|[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                || title==null || !title.matches("[A-Z]{4}[0-9]{5}")
                || version==null || !version.matches("[0-9]{1,4}\\.[0-9]{1,2}")) return null;
        return cache.resolve("fetch-copy-trial-v1").resolve(profile+"-"+title+"-"+version+".ticket");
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
        if(file==null||now<0)return false;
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
