package dev.vitanative.library;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;

/** Portable one-set archive with explicit title and exact definition identity.
 * Compatible raw Vita3K-format progress is imported only against a selected
 * local set; unknown/encrypted PS Vita formats are not guessed. */
final class TrophyTransfer {
    private static final int MAGIC=0x564e5431; // VNT1
    private static final LinkOption LOCAL=LinkOption.NOFOLLOW_LINKS;
    static final int MAX=4096;
    record Review(String title,String profile,String set,byte[] supplied,byte[] existing,
                  byte[] definitions,long reviewedAt,Vita3kTrophyMerge.Merge merge){}
    private record Target(Path progress,Map<Integer,Vita3kTrophyMerge.Definition> definitions){}
    private static Target target(Context c,String title,String profile,String set)throws IOException{
        if(!HostedBuild.validTitle(title)||!set.matches(Vita3kTrophyMerge.SET)
                ||!new UserProfiles(c).active().id().equals(profile))throw new IOException("Game or active profile changed.");
        Path games=c.getFilesDir().toPath().resolve("games"),root=games.resolve(title),fs=root.resolve("fs");
        if(!Files.isDirectory(games,LOCAL)||!Files.isDirectory(root,LOCAL)||!Files.isDirectory(fs,LOCAL)||Files.isSymbolicLink(root.resolve("save.lock")))
            throw new IOException("The installed trophy set is unavailable.");
        Path folder=fs.resolve(TrophyProgress.folder(profile)),legacy=fs.resolve("trophy");
        if("default".equals(profile)&&Files.isDirectory(legacy,LOCAL)){
            if(Files.exists(folder,LOCAL))throw new IOException("Two default trophy folders exist; both were preserved.");
            folder=legacy;
        }
        if(Files.exists(folder,LOCAL)&&!Files.isDirectory(folder,LOCAL))throw new IOException("The local trophy folder is unavailable.");
        return new Target(folder.resolve(set+".dat"),TrophyCatalog.importDefinitions(fs.resolve("app0/sce_sys/trophy"),set));
    }
    private static byte[] digest(byte[] bytes){
        try{return MessageDigest.getInstance("SHA-256").digest(bytes);}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static byte[] definitions(Map<Integer,Vita3kTrophyMerge.Definition> values){
        var out=new ByteArrayOutputStream();
        new java.util.TreeMap<>(values).forEach((id,v)->{out.write(id);out.write(v.grade());out.write(v.hidden()?1:0);});
        return digest(out.toByteArray());
    }
    static byte[] export(Context c,String title,String profile,String set)throws IOException{
        try(var lock=new HostedSaves(c.getFilesDir(),title,profile).openTrophyImportSession()){
            var target=target(c,title,profile,set);
            byte[] nativeData=TrophyImportStore.read(target.progress());
            if(nativeData==null)throw new IOException("No unlocked progress to export for this set.");
            return portableArchive(title,set,target.definitions(),nativeData);
        }
    }
    static byte[] portableArchive(String title,String set,Map<Integer,Vita3kTrophyMerge.Definition> defs,
                                  byte[] nativeData)throws IOException{
        if(!HostedBuild.validTitle(title)||!set.matches(Vita3kTrophyMerge.SET))throw new IOException("Invalid trophy identity.");
        Vita3kTrophyMerge.previewNative(nativeData,null,defs,java.time.Instant.now().getEpochSecond());
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){
            out.writeInt(MAGIC);out.writeUTF(title);out.writeUTF(set);
            out.write(definitions(defs));out.write(nativeData);
        }
        byte[] body=bytes.toByteArray();bytes.write(digest(body));return bytes.toByteArray();
    }
    private static byte[] unpack(byte[] supplied,String title,String set,byte[] defs)throws IOException{
        if(supplied.length<32||supplied.length>MAX)throw new IOException("Unsupported trophy file.");
        byte[] body=Arrays.copyOf(supplied,supplied.length-32);
        if(!MessageDigest.isEqual(digest(body),Arrays.copyOfRange(supplied,body.length,supplied.length)))
            throw new IOException("Trophy archive checksum did not verify.");
        try(var input=new DataInputStream(new ByteArrayInputStream(body))){
            if(input.readInt()!=MAGIC||!title.equals(input.readUTF())||!set.equals(input.readUTF())
                    ||!Arrays.equals(defs,readExact(input,32)))throw new IOException("Trophy archive is for a different game or set.");
            byte[] source=readExact(input,Vita3kTrophyMerge.NATIVE_BYTES);
            if(source.length!=Vita3kTrophyMerge.NATIVE_BYTES||input.read()!=-1)throw new IOException("Invalid trophy archive length.");
            return source;
        }
    }
    private static byte[] readExact(DataInputStream in,int n)throws IOException{byte[] b=new byte[n];in.readFully(b);return b;}
    private static Vita3kTrophyMerge.Merge merge(byte[] supplied,Target target,String title,String set,long now)throws IOException{
        byte[] existing=TrophyImportStore.read(target.progress());
        if(supplied.length==Vita3kTrophyMerge.SOURCE_BYTES)
            return Vita3kTrophyMerge.preview(supplied,existing,target.definitions(),now);
        return Vita3kTrophyMerge.previewNative(unpack(supplied,title,set,definitions(target.definitions())),existing,target.definitions(),now);
    }
    static Review preview(Context c,String title,String profile,String set,byte[] supplied)throws IOException{
        if(!HostedBuild.validTitle(title))throw new IOException("Invalid title.");
        try(var lock=new HostedSaves(c.getFilesDir(),title,profile).openTrophyImportSession()){
            var target=target(c,title,profile,set);long now=java.time.Instant.now().getEpochSecond();
            return new Review(title,profile,set,supplied.clone(),TrophyImportStore.read(target.progress()),
                    definitions(target.definitions()),now,merge(supplied,target,title,set,now));
        }
    }
    static Vita3kTrophyMerge.Merge commit(Context c,Review review,byte[] current)throws IOException{
        if(!Arrays.equals(current,review.supplied()))throw new IOException("Source changed. Review again.");
        try(var lock=new HostedSaves(c.getFilesDir(),review.title(),review.profile()).openTrophyImportSession()){
            var target=target(c,review.title(),review.profile(),review.set());
            if(!Arrays.equals(review.definitions(),definitions(target.definitions()))
                    ||!Arrays.equals(review.existing(),TrophyImportStore.read(target.progress())))
                throw new IOException("Trophy definitions or local progress changed. Review again.");
            var merged=merge(current,target,review.title(),review.set(),review.reviewedAt());
            if(!Arrays.equals(merged.nativeBytes(),review.merge().nativeBytes()))throw new IOException("Trophy merge changed.");
            TrophyImportStore.commit(target.progress(),review.existing(),merged,()->{
                if(!new UserProfiles(c).active().id().equals(review.profile()))throw new IOException("Active profile changed.");
            });
            return merged;
        }
    }
}
