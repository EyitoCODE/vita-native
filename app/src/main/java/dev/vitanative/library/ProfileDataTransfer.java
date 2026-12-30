package dev.vitanative.library;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Explicit, title-lock protected profile export/transfer. Source progress is
 * never moved or deleted. Only verified staged destination trees are published. */
final class ProfileDataTransfer {
    private static final LinkOption LOCAL=LinkOption.NOFOLLOW_LINKS;
    private static final int MAX_TITLES=512,MAX_ENTRIES=20000;
    enum Choice { SKIP_CONFLICTS, KEEP_BOTH, BACKUP_REPLACE }
    record TitleData(String titleId,boolean hasSaves,boolean hasBackups,boolean hasTrophies){}
    private record Tree(Path root,boolean exists,boolean directory,Map<String,String> entries){
        boolean hasData(){return entries.values().stream().anyMatch(v->!v.isEmpty());}
    }
    private record TitleState(String title,Tree saves,Tree backups,Tree trophies,Map<String,Tree> preserved){
        boolean hasData(){return saves.hasData()||backups.hasData()||trophies.hasData()||preserved.values().stream().anyMatch(Tree::hasData);}
    }
    record Proof(String profile,List<TitleState> states){
        List<TitleData> items(){return states.stream().filter(TitleState::hasData)
                .map(s->new TitleData(s.title(),s.saves().hasData(),s.backups().hasData(),s.trophies().hasData())).collect(StreamLists.immutable());}
    }
    record Plan(String source,String target,Proof sourceProof,Proof targetProof,List<String> conflicts,int backupCollisions){}
    record TransferResult(int transferredTitles,int skippedConflicts,int backupFilesCopied,Proof proof){}
    record ExportResult(int fileCount,Proof proof){}
    interface Guard {void check()throws IOException;}
    private interface Work<T>{T run(List<Path> roots)throws IOException;}
    private ProfileDataTransfer(){}
    private static void validate(String id){
        if(id==null||!id.matches("default|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))throw new IllegalArgumentException("Invalid profile ID.");
    }
    private static BasicFileAttributes attrs(Path p)throws IOException{
        try{return Files.readAttributes(p,BasicFileAttributes.class,LOCAL);}
        catch(NoSuchFileException absent){return null;}
    }
    private static boolean exists(Path p)throws IOException{return attrs(p)!=null;}
    private static void requireDirectory(Path p)throws IOException{
        var a=attrs(p);if(a==null||!a.isDirectory()||a.isSymbolicLink())throw new IOException("Profile storage folder is unavailable or redirected.");
    }
    private static List<Path> roots(File files)throws IOException{
        Path games=files.toPath().resolve("games");if(!exists(games))return List.of();requireDirectory(games);
        var found=new ArrayList<Path>();
        try(var stream=Files.newDirectoryStream(games)){
            for(Path path:stream)if(HostedBuild.validTitle(path.getFileName().toString())){
                requireDirectory(path);if(found.size()>=MAX_TITLES)throw new IOException("Too many hosted titles for one profile operation.");
                found.add(path);
            }
        }
        found.sort(Comparator.comparing(p->p.getFileName().toString()));return List.copyOf(found);
    }
    private static <T>T locked(File files,String source,String destination,Work<T> work)throws IOException{
        validate(source);if(destination!=null)validate(destination);
        var roots=roots(files);var locks=new ArrayList<FileChannel>();
        try{
            for(Path root:roots){
                String title=root.getFileName().toString();
                if(AndroidBuildService.building(title)||Files.isSymbolicLink(root.resolve("save.lock")))
                    throw new IOException("Quit the game or wait for its build before managing profile data.");
                locks.add(new HostedSaves(files,title,source).openShaderPreparationSession());
                if(AndroidBuildService.building(title))throw new IOException("Build started during profile review.");
                if(destination!=null){
                    String suffix="default".equals(destination)?"":"-"+destination;
                    if(exists(root.resolve("fs").resolve(".savedata-recovery"+suffix)))
                        throw new IOException("Finish pending target save recovery before profile transfer.");
                }
            }
            if(!roots.equals(roots(files)))throw new IOException("Installed titles changed. Review again.");
            return work.run(roots);
        }finally{
            for(int i=locks.size()-1;i>=0;i--)try{locks.get(i).close();}catch(IOException ignored){}
        }
    }
    private static Path scoped(Path root,String profile,String kind)throws IOException{
        Path fs=root.resolve("fs");if(exists(fs))requireDirectory(fs);
        if(kind.equals("backups"))return root.resolve(profile.equals("default")?"save-backups":"save-backups-"+profile);
        Path current=fs.resolve(kind.equals("saves")?"savedata-"+profile:TrophyProgress.folder(profile));
        Path legacy=fs.resolve(kind.equals("saves")?"savedata0":"trophy");
        if(profile.equals("default")){
            var a=attrs(legacy);
            if(a!=null&&!a.isSymbolicLink()){
                if(exists(current))throw new IOException("Two default profile folders exist; both were preserved.");
                return legacy;
            }
        }
        return current;
    }
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static String copyHash(Path source,OutputStream output)throws IOException{
        var md=digest();byte[] buf=new byte[65536];
        try(var in=Files.newInputStream(source,LOCAL)){
            for(int n;(n=in.read(buf))!=-1;){md.update(buf,0,n);if(output!=null)output.write(buf,0,n);}
        }
        return Base64.getEncoder().encodeToString(md.digest());
    }
    private static String name(Path root,Path item)throws IOException{
        String n=root.relativize(item).toString().replace(File.separatorChar,'/');
        if(n.indexOf('\\')>=0)throw new IOException("Unsafe profile data path.");
        if(!n.isEmpty())for(String part:n.split("/",-1))
            if(part.isEmpty()||part.equals(".")||part.equals("..")||part.contains(":")||part.indexOf(0)>=0)
                throw new IOException("Unsafe profile data path.");
        return n;
    }
    private static Tree scan(Path root)throws IOException{
        var a=attrs(root);if(a==null)return new Tree(root,false,false,Map.of());
        if(a.isSymbolicLink()||!a.isDirectory()&&!a.isRegularFile())throw new IOException("Unsupported profile file was preserved.");
        var entries=new TreeMap<String,String>();
        if(a.isRegularFile()){entries.put("",copyHash(root,null));return new Tree(root,true,false,Map.copyOf(entries));}
        Files.walkFileTree(root,new SimpleFileVisitor<>(){
            private void limit()throws IOException{if(entries.size()>=MAX_ENTRIES)throw new IOException("Profile data has too many entries.");}
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                if(!dir.equals(root)){limit();entries.put(name(root,dir),"");}
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f,BasicFileAttributes a)throws IOException{
                if(!a.isRegularFile()||a.isSymbolicLink())throw new IOException("Redirected or unreadable profile data was preserved.");
                limit();entries.put(name(root,f),copyHash(f,null));return FileVisitResult.CONTINUE;
            }
        });
        return new Tree(root,true,true,Map.copyOf(entries));
    }
    private static Tree relocate(Tree original,Path path){return new Tree(path,original.exists(),original.directory(),original.entries());}
    private static Proof capture(List<Path> roots,String profile)throws IOException{
        var states=new ArrayList<TitleState>();
        for(Path root:roots){
            Path fs=root.resolve("fs");var preserved=new TreeMap<String,Tree>();
            if(exists(fs)){
                requireDirectory(fs);
                try(var dirs=Files.newDirectoryStream(fs)){
                    for(Path item:dirs){
                        String n=item.getFileName().toString();
                        if(n.startsWith(".savedata-preserved-"+profile+"-")||n.startsWith(".trophy-preserved-"+profile+"-"))
                            preserved.put(n,scan(item));
                    }
                }
            }
            states.add(new TitleState(root.getFileName().toString(),scan(scoped(root,profile,"saves")),
                    scan(scoped(root,profile,"backups")),scan(scoped(root,profile,"trophies")),Map.copyOf(preserved)));
        }
        return new Proof(profile,List.copyOf(states));
    }
    static Proof inspect(File files,String profile)throws IOException{
        return locked(files,profile,null,roots->capture(roots,profile));
    }
    static List<TitleData> inventory(File files,String profile)throws IOException{return inspect(files,profile).items();}
    private static boolean conflict(Tree source,Tree target){
        return source.hasData()&&target.hasData()&&(!source.entries().equals(target.entries())||source.directory()!=target.directory());
    }
    private static Plan plan(List<Path> roots,String source,String target)throws IOException{
        Proof a=capture(roots,source),b=capture(roots,target);
        var conflicts=new ArrayList<String>();int backupCollisions=0;
        for(int i=0;i<a.states().size();i++){
            var x=a.states().get(i);var y=b.states().get(i);
            for(var entry:x.backups().entries().entrySet()){
                String previous=y.backups().entries().get(entry.getKey());
                if(!entry.getValue().isEmpty()&&previous!=null&&!previous.equals(entry.getValue()))backupCollisions++;
            }
            if(conflict(x.saves(),y.saves())||conflict(x.trophies(),y.trophies()))conflicts.add(x.title());
            else if(x.saves().hasData()&&y.saves().exists()&&!y.saves().directory()
                    ||x.trophies().hasData()&&y.trophies().exists()&&!y.trophies().directory())conflicts.add(x.title());
        }
        return new Plan(source,target,a,b,List.copyOf(conflicts),backupCollisions);
    }
    static Plan review(File files,String source,String target)throws IOException{
        if(source.equals(target))throw new IOException("Source and target must differ.");
        return locked(files,source,target,roots->plan(roots,source,target));
    }
    private static void writeTree(ZipOutputStream zip,Tree tree,String prefix,int[] count)throws IOException{
        if(!tree.exists())return;
        if(!tree.directory()){
            zip.putNextEntry(new ZipEntry(prefix+"damaged-root"));
            if(!tree.entries().get("").equals(copyHash(tree.root(),zip)))throw new IOException("Profile data changed during export.");
            zip.closeEntry();count[0]++;return;
        }
        for(var e:new TreeMap<>(tree.entries()).entrySet()){
            String relative=e.getKey();boolean dir=e.getValue().isEmpty();
            zip.putNextEntry(new ZipEntry(prefix+relative+(dir?"/":"")));
            if(!dir){
                if(!e.getValue().equals(copyHash(tree.root().resolve(relative),zip)))throw new IOException("Profile data changed during export.");
                count[0]++;
            }
            zip.closeEntry();
        }
    }
    static ExportResult exportVerified(File files,String source,VerifiedSaveExport.Destination destination,Guard guard)throws IOException{
        return locked(files,source,null,roots->{
            guard.check();Proof proof=capture(roots,source);
            Path archive=Files.createTempFile(files.toPath(),".profile-export-",".zip");
            int[] count={0};
            try{
                try(var zip=new ZipOutputStream(Files.newOutputStream(archive))){
                    zip.putNextEntry(new ZipEntry("profile-export.txt"));
                    zip.write(("Vita Native local profile export v2\nSelect the nested title folder within each game's savedata directory for compatible folder import. "
                            +"Backup ZIPs remain individually restorable. Raw trophy state and preserved damaged files are included; "
                            +"verified compatible .vntrophy files (where local definitions are available) are under portable-trophies.\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zip.closeEntry();
                    for(var item:proof.states()){
                        if(!item.hasData())continue;String title=item.title()+"/";
                        writeTree(zip,item.saves(),item.saves().directory()?title+"savedata/"+item.title()+"/":title+"preserved/damaged-active-save/",count);
                        writeTree(zip,item.backups(),title+"save-backups/",count);
                        writeTree(zip,item.trophies(),item.trophies().directory()?title+"trophy/":title+"preserved/damaged-trophy-root/",count);
                        if(item.trophies().directory()){
                            Path definitions=roots.stream().filter(root->root.getFileName().toString().equals(item.title()))
                                    .findFirst().orElseThrow().resolve("fs/app0/sce_sys/trophy");
                            for(String name:item.trophies().entries().keySet()){
                                if(!name.matches(Vita3kTrophyMerge.SET+"\\.dat"))continue;
                                String set=name.substring(0,name.length()-4);
                                byte[] portable;
                                try{
                                    var defs=TrophyCatalog.importDefinitions(definitions,set);
                                    byte[] nativeData=TrophyImportStore.read(item.trophies().root().resolve(name));
                                    portable=TrophyTransfer.portableArchive(item.title(),set,defs,nativeData);
                                }catch(IOException unsupported){continue;}
                                zip.putNextEntry(new ZipEntry(title+"portable-trophies/"+set+".vntrophy"));
                                zip.write(portable);zip.closeEntry();count[0]++;
                            }
                        }
                        for(var e:item.preserved().entrySet())writeTree(zip,e.getValue(),title+"preserved/"+e.getKey()+"/",count);
                    }
                }
                verifyZip(archive,count[0]+1);
                if(!proof.equals(capture(roots,source)))throw new IOException("Profile changed during export. Nothing was deleted.");
                guard.check();
                try(InputStream in=Files.newInputStream(archive)){VerifiedSaveExport.copy(in,Files.size(archive),destination);}
                guard.check();
                return new ExportResult(count[0],proof);
            }finally{Files.deleteIfExists(archive);}
        });
    }
    private static void verifyZip(Path archive,int expectedFiles)throws IOException{
        int files=0;
        try(var zip=new java.util.zip.ZipFile(archive.toFile())){
            var seen=new HashSet<String>();var entries=zip.entries();
            byte[] buffer=new byte[65536];
            while(entries.hasMoreElements()){
                var e=entries.nextElement();
                if(!seen.add(e.getName()))throw new IOException("Duplicate profile export entry.");
                if(e.isDirectory())continue;
                files++;long size=0;var crc=new java.util.zip.CRC32();
                try(var in=zip.getInputStream(e)){
                    for(int n;(n=in.read(buffer))!=-1;){size+=n;crc.update(buffer,0,n);}
                }
                if(size!=e.getSize()||crc.getValue()!=e.getCrc())throw new IOException("Profile export CRC did not verify.");
            }
        }
        if(files!=expectedFiles)throw new IOException("Profile export file count did not verify.");
    }
    static void removeReviewed(File files,Proof proof,Guard guard,Guard remove)throws IOException{
        locked(files,proof.profile(),null,roots->{
            guard.check();
            if(!proof.equals(capture(roots,proof.profile())))throw new IOException("Profile data changed since review. Export or review it again.");
            guard.check();remove.check();return null;
        });
    }
    private static void copyTo(Tree source,Path stage)throws IOException{
        if(!source.directory())throw new IOException("Damaged source root cannot become an active save; export it instead.");
        for(var e:new TreeMap<>(source.entries()).entrySet()){
            Path target=stage.resolve(e.getKey());
            if(e.getValue().isEmpty())Files.createDirectories(target);
            else{
                Files.createDirectories(target.getParent());
                try(var out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)){
                    if(!e.getValue().equals(copyHash(source.root().resolve(e.getKey()),out)))throw new IOException("Source changed during transfer.");
                }
            }
        }
        if(!source.entries().equals(scan(stage).entries()))throw new IOException("Staged profile tree did not verify.");
    }
    private static void move(Path from,Path to)throws IOException{Files.move(from,to,StandardCopyOption.ATOMIC_MOVE);}
    private static void eraseStage(Path stage)throws IOException{
        if(!exists(stage))return;
        // Only freshly created private temporary staging, never profile roots.
        Files.walkFileTree(stage,new SimpleFileVisitor<>(){
            @Override public FileVisitResult visitFile(Path f,BasicFileAttributes a)throws IOException{Files.delete(f);return FileVisitResult.CONTINUE;}
            @Override public FileVisitResult postVisitDirectory(Path d,IOException e)throws IOException{if(e!=null)throw e;Files.delete(d);return FileVisitResult.CONTINUE;}
        });
    }
    private static Path preserved(Path dest,String profile,boolean trophy){
        return dest.resolveSibling((trophy?".trophy-preserved-":".savedata-preserved-")+profile+"-"+UUID.randomUUID());
    }
    private static void publish(Path stage,Path dest,String profile,boolean trophy)throws IOException{
        Path previous=null;
        if(exists(dest)){previous=preserved(dest,profile,trophy);move(dest,previous);}
        try{move(stage,dest);}
        catch(IOException failed){
            if(previous!=null&&!exists(dest))try{move(previous,dest);}catch(IOException rollback){failed.addSuppressed(rollback);}
            throw failed;
        }
    }
    private static void replaceTree(Tree source,Tree target,String profile,boolean trophy)throws IOException{
        if(!source.hasData()||source.entries().equals(target.entries()))return;
        Files.createDirectories(target.root().getParent());requireDirectory(target.root().getParent());
        Path stage=Files.createTempDirectory(target.root().getParent(),".profile-transfer-");
        try{copyTo(source,stage);publish(stage,target.root(),profile,trophy);}
        finally{eraseStage(stage);}
    }
    private static void preserveCopy(Tree source,Path dest)throws IOException{
        if(!source.hasData())return;
        Files.createDirectories(dest.getParent());requireDirectory(dest.getParent());
        if(source.directory()){
            Path stage=Files.createTempDirectory(dest.getParent(),".profile-preserve-");
            try{copyTo(source,stage);move(stage,dest);}finally{eraseStage(stage);}
        }else{
            Path temp=Files.createTempFile(dest.getParent(),".profile-preserve-",".part");
            try{
                try(var out=Files.newOutputStream(temp)){
                    if(!source.entries().get("").equals(copyHash(source.root(),out)))throw new IOException("Preserved file changed.");
                }
                if(!source.entries().get("").equals(copyHash(temp,null)))throw new IOException("Preserved file did not verify.");
                move(temp,dest);
            }finally{Files.deleteIfExists(temp);}
        }
    }
    private static void mergeTrophies(Tree source,Tree target,String profile,Path definitions)throws IOException{
        if(!source.directory()||!target.directory())throw new IOException("Damaged trophy root cannot be merged; use backup and replace or export.");
        Path stage=Files.createTempDirectory(target.root().getParent(),".profile-trophy-merge-");
        try{
            copyTo(target,stage);
            long now=java.time.Instant.now().getEpochSecond();
            for(var e:source.entries().entrySet()){
                String n=e.getKey();
                if(!n.matches(Vita3kTrophyMerge.SET+"\\.dat"))continue;
                String set=n.substring(0,n.length()-4);var defs=TrophyCatalog.importDefinitions(definitions,set);
                byte[] src=TrophyImportStore.read(source.root().resolve(n)),dst=TrophyImportStore.read(stage.resolve(n));
                if(src==null)throw new IOException("Source trophy set unavailable.");
                var merged=Vita3kTrophyMerge.previewNative(src,dst,defs,now);
                Files.write(stage.resolve(n),merged.nativeBytes());
                if(!Arrays.equals(merged.nativeBytes(),TrophyImportStore.read(stage.resolve(n))))throw new IOException("Merged trophy set did not verify.");
            }
            // Preserve the complete incoming tree, including unsupported metadata.
            preserveCopy(source,preserved(target.root(),profile,true));
            publish(stage,target.root(),profile,true);
        }finally{eraseStage(stage);}
    }
    private static int transferBackups(Tree source,Tree target)throws IOException{
        if(!source.hasData())return 0;
        if(!source.directory()||target.exists()&&!target.directory())throw new IOException("Backup folder needs repair before transfer.");
        Files.createDirectories(target.root());requireDirectory(target.root());
        var known=new HashSet<>(scan(target.root()).entries().values());int copies=0;
        for(var e:source.entries().entrySet()){
            if(e.getValue().isEmpty()||known.contains(e.getValue()))continue;
            String filename="profile-transfer-"+UUID.randomUUID()+(e.getKey().endsWith(".zip")?".zip":".bak");
            // Copied automatic ZIPs are intentionally manual restore points in
            // the target; their original auto marker never matches this name.
            Path temp=Files.createTempFile(target.root(),".profile-backup-",".part");
            try{
                try(var out=Files.newOutputStream(temp)){
                    if(!e.getValue().equals(copyHash(source.root().resolve(e.getKey()),out)))throw new IOException("Source backup changed.");
                }
                if(!e.getValue().equals(copyHash(temp,null)))throw new IOException("Backup copy failed verification.");
                move(temp,target.root().resolve(filename));known.add(e.getValue());copies++;
            }finally{Files.deleteIfExists(temp);}
        }
        return copies;
    }
    static TransferResult transfer(File files,Plan approved,Choice choice,Guard guard)throws IOException{
        return locked(files,approved.source(),approved.target(),roots->{
            guard.check();
            if(!approved.equals(plan(roots,approved.source(),approved.target())))throw new IOException("Profile data changed. Review transfer conflicts again.");
            int moved=0,skipped=0,copied=0;
            for(int i=0;i<approved.sourceProof().states().size();i++){
                var a=approved.sourceProof().states().get(i);var b=approved.targetProof().states().get(i);
                if(!a.hasData())continue;
                boolean conflicting=approved.conflicts().contains(a.title());
                if(conflicting&&choice==Choice.SKIP_CONFLICTS){skipped++;continue;}
                guard.check();Path root=roots.get(i);
                if(a.saves().hasData()){
                    if(choice==Choice.KEEP_BOTH&&conflict(a.saves(),b.saves())){
                        // Whole incoming save is a separate manual restore point.
                        new HostedSaves(files,a.title(),approved.target()).copyAsManualRestorePointLocked(a.saves().root());
                    }else replaceTree(a.saves(),b.saves(),approved.target(),false);
                }
                if(a.trophies().hasData()){
                    if(choice==Choice.KEEP_BOTH&&conflict(a.trophies(),b.trophies()))
                        mergeTrophies(a.trophies(),b.trophies(),approved.target(),root.resolve("fs/app0/sce_sys/trophy"));
                    else replaceTree(a.trophies(),b.trophies(),approved.target(),true);
                }
                copied+=transferBackups(a.backups(),b.backups());
                for(var entry:a.preserved().entrySet())preserveCopy(entry.getValue(),preserved(b.saves().root(),approved.target(),entry.getKey().startsWith(".trophy-")));
                moved++;
            }
            if(!approved.sourceProof().equals(capture(roots,approved.source())))throw new IOException("Source data changed; review again. Existing source was not removed.");
            return new TransferResult(moved,skipped,copied,approved.sourceProof());
        });
    }
}
