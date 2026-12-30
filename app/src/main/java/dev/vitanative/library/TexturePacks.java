package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.system.Os;
import android.widget.Toast;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Imported files are immutable, title/version/profile scoped, and never extracted by archive path. */
public final class TexturePacks {
    private static final long MIB = 1L << 20, MAX_IMAGE = 64*MIB, MAX_ZIP = 512*MIB,
            MAX_PACK = 1024*MIB, MAX_SCOPE = 2048*MIB, MAX_DUMPS = 512*MIB;
    private static final int MAX_FILES = 4096, MAX_PACKS = 16, MAX_DUMP_SESSIONS = 8;
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final String UUID_PATTERN = "[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}";
    private static final String IMAGE = "[a-f0-9]{16}\\.(?:png|dds)";
    private static FileChannel sessionChannel;
    private static FileLock sessionLock;
    private TexturePacks() {}

    record Scope(String profile, String title, String version) {
        Scope {
            if (profile == null || !(profile.equals("default") || profile.matches(UUID_PATTERN))
                    || !HostedBuild.validTitle(title) || version == null || !version.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){1,3}"))
                throw new IllegalArgumentException("Texture packs need a known local profile, title ID and game version.");
        }
    }
    record Pack(String id, String label, int count, long bytes, long created, boolean enabled) {}
    record Dump(String id, int count, long bytes, long created) {}
    record State(boolean master, boolean dump, int budget, int side, Set<String> enabled) {}
    record Snapshot(State state, List<Pack> packs, List<Dump> dumps) {}
    private record Item(Path file, String name, long bytes) {}
    private interface Work<T> { T run(Path root) throws Exception; }

    static Scope forGame(String profile, Game game) { return new Scope(profile, game.titleId(), game.version()); }
    private static Path directory(Path parent, String name) throws IOException {
        Path next = parent.resolve(name);
        if (!Files.exists(next, NOFOLLOW)) {
            try { Files.createDirectory(next); } catch (FileAlreadyExistsException racing) { /* check below */ }
        }
        if (!Files.isDirectory(next, NOFOLLOW)) throw new IOException("Unexpected texture directory.");
        return next;
    }
    private static Path root(Context c, Scope s) throws IOException {
        return directory(directory(directory(directory(c.getFilesDir().toPath().toRealPath(),
                "texture-packs-v1"), s.profile()), s.title()), s.version());
    }
    private static FileChannel lockChannel(Path root) throws IOException {
        return FileChannel.open(root.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, NOFOLLOW);
    }
    private static <T> T locked(Context c, Scope s, Work<T> work) throws Exception {
        Path root = root(c,s);
        try (var ch = lockChannel(root); var lock = ch.tryLock()) {
            if (lock == null) throw new IOException("Exit the game before changing its texture packs.");
            return work.run(root);
        } catch (OverlappingFileLockException busy) { throw new IOException("Exit the game before changing its texture packs.", busy); }
    }
    private static State defaults() { return new State(false, false, 256, 2048, Set.of()); }
    private static JSONObject json(Path p, int limit) throws Exception {
        if (!Files.isRegularFile(p, NOFOLLOW) || Files.size(p) > limit) throw new IOException("Invalid texture metadata.");
        try (var in = Files.newInputStream(p, NOFOLLOW)) {
            byte[] b = StreamReads.read(in, limit+1);
            if (b.length > limit) throw new IOException("Texture metadata too large.");
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        }
    }
    private static State state(Path root) throws Exception {
        Path f = root.resolve("settings.json");
        if (!Files.exists(f, NOFOLLOW)) return defaults();
        JSONObject doc = json(f,8192);
        int budget = doc.optInt("budget",256), side = doc.optInt("side",2048);
        if (!Set.of(64,128,256,512,768,1024).contains(budget) || !Set.of(1024,2048,4096).contains(side))
            throw new IOException("Invalid texture limits.");
        JSONArray array = doc.getJSONArray("enabled");
        if (array.length() > MAX_PACKS) throw new IOException("Too many enabled packs.");
        Set<String> enabled = new HashSet<>();
        for (int i=0;i<array.length();i++) {
            String id = array.getString(i);
            if (!id.matches(UUID_PATTERN) || !enabled.add(id)) throw new IOException("Invalid texture pack ID.");
        }
        return new State(doc.getBoolean("master"), doc.optBoolean("dump"), budget, side, Set.copyOf(enabled));
    }
    private static void save(Path root, State s) throws Exception {
        Path tmp = Files.createTempFile(root,".settings-", ".tmp");
        try {
            JSONObject doc = new JSONObject().put("master",s.master()).put("dump",s.dump())
                    .put("budget",s.budget()).put("side",s.side()).put("enabled",new JSONArray(new TreeSet<>(s.enabled())));
            Files.write(tmp,doc.toString().getBytes(StandardCharsets.UTF_8),StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tmp,root.resolve("settings.json"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    private static List<Path> children(Path p, int limit) throws IOException {
        if (!Files.isDirectory(p,NOFOLLOW)) throw new IOException("Invalid texture directory.");
        try (var stream = Files.list(p)) {
            List<Path> list = stream.limit((long)limit+1).collect(StreamLists.immutable());
            if (list.size()>limit) throw new IOException("Too many texture entries.");
            return list;
        }
    }
    private static String name(Path p) { return p.getFileName().toString(); }
    private static boolean knownImage(String n) { return n.matches(IMAGE); }
    private static List<Item> images(Path folder) throws IOException {
        var out = new ArrayList<Item>();
        for (Path p : children(folder,MAX_FILES+2)) {
            String n = name(p);
            if (!knownImage(n)) { if (n.equals("pack.json") || n.equals("dump.json") || n.equals(".generated")
                    || n.matches("\\.dump-[A-Za-z0-9]{6}") && Files.isRegularFile(p,NOFOLLOW)) continue;
                throw new IOException("Unexpected texture entry."); }
            if (!Files.isRegularFile(p,NOFOLLOW)) throw new IOException("Unexpected non-file texture.");
            long bytes = Files.size(p);
            if (bytes<=0 || bytes>MAX_IMAGE) throw new IOException("Invalid texture size.");
            out.add(new Item(p,n,bytes));
        }
        return out;
    }
    private static List<Pack> packs(Path root, Scope scope, State state) throws Exception {
        Path folder = directory(root,"packs");
        var out = new ArrayList<Pack>();
        for (Path p : children(folder,MAX_PACKS+8)) {
            String id = name(p);
            if (!id.matches(UUID_PATTERN)) continue; // no recovery/deletion of interrupted imports
            if (!Files.isDirectory(p,NOFOLLOW)) throw new IOException("Invalid pack directory.");
            JSONObject doc = json(p.resolve("pack.json"),4096);
            if (!scope.title().equals(doc.getString("title")) || !scope.version().equals(doc.getString("version"))
                    || !id.equals(doc.getString("id"))) throw new IOException("Texture pack belongs to another edition.");
            List<Item> list = images(p);
            if (list.isEmpty()) throw new IOException("Empty texture pack.");
            out.add(new Pack(id,doc.getString("label"),list.size(),list.stream().mapToLong(Item::bytes).sum(),
                    doc.getLong("created"),state.enabled().contains(id)));
        }
        out.sort(Comparator.comparingLong(Pack::created).thenComparing(Pack::id));
        return List.copyOf(out);
    }
    private static List<Dump> dumps(Path root, Scope scope) throws Exception {
        var out = new ArrayList<Dump>();
        for (Path p : children(directory(root,"dumps"),MAX_DUMP_SESSIONS+8)) {
            if (!name(p).matches(UUID_PATTERN) || !Files.isDirectory(p,NOFOLLOW)) continue;
            JSONObject doc = json(p.resolve("dump.json"),4096);
            if (!scope.title().equals(doc.getString("title")) || !scope.version().equals(doc.getString("version"))) continue;
            List<Item> list = images(p);
            long bytes=list.stream().mapToLong(Item::bytes).sum();
            for(Path f:children(p,MAX_FILES+8))if(name(f).matches("\\.dump-[A-Za-z0-9]{6}")&&Files.isRegularFile(f,NOFOLLOW))
                bytes+=Files.size(f);
            out.add(new Dump(name(p),list.size(),bytes,doc.getLong("created")));
        }
        out.sort(Comparator.comparingLong(Dump::created).reversed());
        return List.copyOf(out);
    }
    static Snapshot snapshot(Context c,Scope s) throws Exception {
        return locked(c,s,r->{State st=state(r);return new Snapshot(st,packs(r,s,st),dumps(r,s));});
    }
    private static String cleanLabel(String raw) {
        String s = raw == null ? "Texture pack" : raw.replaceAll("[\\p{Cntrl}/\\\\]", "_").trim();
        return s.isEmpty() ? "Texture pack" : s.substring(0,Math.min(s.length(),64));
    }
    private static String label(Context c, Uri uri) {
        try (var cursor = c.getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if (cursor != null && cursor.moveToFirst()) return cleanLabel(cursor.getString(0));
        } catch (RuntimeException ignored) {}
        return "Texture pack";
    }
    private static long copy(InputStream in,Path out,long max) throws IOException {
        long total=0; byte[] bytes=new byte[65536];
        try (var file=Files.newOutputStream(out,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
            for (int n;(n=in.read(bytes))!=-1;) {
                if (n==0) continue;
                total+=n;if(total>max)throw new IOException("Texture import exceeds its size limit.");
                file.write(bytes,0,n);
            }
        }
        return total;
    }
    private static void room(Path root,long bytes) throws IOException {
        if (bytes < 0 || new android.os.StatFs(root.toString()).getAvailableBytes() < bytes+256*MIB)
            throw new IOException("Not enough private storage for textures.");
    }
    private static String entryName(String path, Scope s) throws IOException {
        if (path.length()>500 || path.startsWith("/") || path.contains("\\") || path.indexOf(':')>=0
                || path.codePoints().anyMatch(Character::isISOControl)) throw new IOException("Unsafe texture archive entry.");
        String[] parts=path.split("/",-1);
        if(parts.length>10)throw new IOException("Texture archive nesting is too deep.");
        for(int i=0;i<parts.length;i++){
            String x=parts[i];
            if(x.equals(".")||x.equals("..")||(x.isEmpty()&&i!=parts.length-1))
                throw new IOException("Unsafe texture archive entry.");
            if(x.matches("(?i)PCS[A-I][0-9]{5}")&&!x.equalsIgnoreCase(s.title()))
                throw new IOException("Texture archive names a different title ID.");
        }
        return parts[parts.length-1].toLowerCase(Locale.ROOT);
    }
    /** Bound the central directory before ZipFile parses it. No split or ZIP64 archive. */
    private static void zipBounds(Path archive)throws IOException{
        try(var file=new RandomAccessFile(archive.toFile(),"r")){
            long length=file.length();int count=(int)Math.min(65557,length);
            if(count<22)throw new IOException("Invalid ZIP directory.");
            byte[] tail=new byte[count];file.seek(length-count);file.readFully(tail);
            for(int i=count-22;i>=0;i--){
                if(le(tail,i)!=0x06054b50)continue;
                int comment=u16(tail,i+20);
                if(i+22+comment!=count)continue;
                int entries=u16(tail,i+10);long central=Integer.toUnsignedLong(le(tail,i+12));
                long offset=Integer.toUnsignedLong(le(tail,i+16));
                if(u16(tail,i+4)!=0||u16(tail,i+6)!=0||u16(tail,i+8)!=entries||entries<1
                        ||entries>MAX_FILES+512||central>8*MIB||offset+central>length-count+i)
                    throw new IOException("Unsupported or oversized ZIP directory.");
                return;
            }
            throw new IOException("ZIP directory not found.");
        }
    }
    private static int u16(byte[] b,int at){return (b[at]&255)|((b[at+1]&255)<<8);}
    private static int le(byte[] b,int at){return ByteBuffer.wrap(b,at,4).order(ByteOrder.LITTLE_ENDIAN).getInt();}
    private static int be(byte[] b,int at){return ByteBuffer.wrap(b,at,4).order(ByteOrder.BIG_ENDIAN).getInt();}
    private static boolean ascii(byte[] b,int at,String value){
        byte[] wanted=value.getBytes(StandardCharsets.US_ASCII);
        if(at+wanted.length>b.length)return false;
        for(int i=0;i<wanted.length;i++)if(b[at+i]!=wanted[i])return false;
        return true;
    }
    /** Validate format, dimensions and compressed mip payload before native decoding. */
    private static String validateImage(Path p) throws IOException {
        long size=Files.size(p);
        if(size<33||size>MAX_IMAGE)throw new IOException("Invalid texture file length.");
        byte[] h;try(var in=Files.newInputStream(p,NOFOLLOW)){h=StreamReads.read(in,148);}
        if(h.length>=33 && h[0]==(byte)137 && ascii(h,1,"PNG") && h[4]==13 && h[5]==10 && h[6]==26 && h[7]==10
                && be(h,8)==13 && ascii(h,12,"IHDR")) {
            int w=be(h,16),ht=be(h,20); dimensions(w,ht);
            var options=new android.graphics.BitmapFactory.Options();options.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeFile(p.toString(),options);
            if(options.outWidth!=w||options.outHeight!=ht||!"image/png".equals(options.outMimeType))
                throw new IOException("Invalid PNG texture.");
            return ".png";
        }
        if(h.length<128||!ascii(h,0,"DDS ")||le(h,4)!=124||le(h,76)!=32)
            throw new IOException("Only valid PNG or supported DDS textures are accepted.");
        int w=le(h,16),ht=le(h,12);dimensions(w,ht);
        if(le(h,24)>1 || (le(h,112)&0x0020fe00)!=0)throw new IOException("Volume/cubemap DDS is not supported.");
        int mips=le(h,28);if(mips==0)mips=1;
        int maxMips=32-Integer.numberOfLeadingZeros(Math.max(w,ht));
        if(mips<1||mips>maxMips)throw new IOException("Invalid DDS mip count.");
        int block,off=128;
        if(ascii(h,84,"DXT1"))block=8;
        else if(ascii(h,84,"DXT3")||ascii(h,84,"DXT5"))block=16;
        else if(ascii(h,84,"DX10")&&h.length>=148){
            int format=le(h,128);
            if(le(h,132)!=3||le(h,140)!=1||(le(h,136)&4)!=0)throw new IOException("Only single 2D DDS textures are supported.");
            if(format==71||format==72)block=8;
            else if(Set.of(74,75,77,78,98,99).contains(format))block=16;
            else throw new IOException("Unsupported DDS block format; use PNG or BC1/2/3/7.");
            off=148;
        }else throw new IOException("Unsupported DDS block format; use PNG or BC1/2/3/7.");
        long want=off;
        for(int i=0;i<mips;i++){want+=(long)((w+3)/4)*((ht+3)/4)*block;w=Math.max(1,w/2);ht=Math.max(1,ht/2);}
        if(want!=size)throw new IOException("Truncated or unexpected DDS payload.");
        return ".dds";
    }
    private static void dimensions(int w,int h)throws IOException{
        if(w<1||h<1||w>4096||h>4096||(long)w*h>16777216)throw new IOException("Texture dimensions exceed 4096 pixels.");
    }
    /** Delete only a caller-created flat staging directory; no recursive traversal. */
    private static void discardFlat(Path folder) throws IOException {
        if(!Files.exists(folder,NOFOLLOW))return;
        for(Path p:children(folder,MAX_FILES+8)){
            if(!Files.isRegularFile(p,NOFOLLOW))throw new IOException("Unexpected staged entry; preserved.");
            Files.delete(p);
        }
        Files.delete(folder);
    }
    static String importPack(Context c,Scope s,Uri uri,String customHash) throws Exception {
        if(!"content".equals(uri.getScheme()))throw new IOException("Select a document with Android's file picker.");
        if(customHash!=null&&!customHash.matches("[a-f0-9]{16}"))throw new IOException("Enter a 16-digit texture hash.");
        return locked(c,s,r->{
            State st=state(r);List<Pack> existing=packs(r,s,st);
            if(existing.size()>=MAX_PACKS)throw new IOException("Maximum 16 imported packs for this edition.");
            long remaining=MAX_SCOPE-existing.stream().mapToLong(Pack::bytes).sum();
            if(remaining<=0)throw new IOException("Texture pack storage limit reached.");
            Path packRoot=directory(r,"packs"), stage=Files.createTempDirectory(packRoot,".import-");
            Path archive=stage.resolve("import.tmp");
            String id=UUID.randomUUID().toString();
            boolean published=false;
            try {
                room(r,customHash==null?Math.min(MAX_ZIP,remaining):Math.min(MAX_IMAGE,remaining));
                try(var in=c.getContentResolver().openInputStream(uri)){
                    if(in==null)throw new IOException("Cannot open texture document.");
                    copy(in,archive,customHash==null?MAX_ZIP:Math.min(MAX_IMAGE,remaining));
                }
                int count=0;long total=0;
                if(customHash!=null){
                    String ext=validateImage(archive);total=Files.size(archive);
                    Files.move(archive,stage.resolve(customHash+ext),StandardCopyOption.ATOMIC_MOVE);count=1;
                }else{
                    zipBounds(archive);
                    try(var zip=new ZipFile(archive.toFile())){
                        if(zip.size()>MAX_FILES+512)throw new IOException("Too many archive entries.");
                        ZipEntry manifest=zip.getEntry("vita-native-textures.json");
                        if(manifest!=null){
                            if(manifest.getSize()<1||manifest.getSize()>4096)throw new IOException("Invalid texture manifest.");
                            try(var in=zip.getInputStream(manifest)){
                                JSONObject meta=new JSONObject(new String(StreamReads.read(in,4097),StandardCharsets.UTF_8));
                                if(!s.title().equals(meta.getString("title"))||!s.version().equals(meta.getString("version")))
                                    throw new IOException("Texture pack manifest belongs to a different title/version.");
                            }
                        }
                        var names=new HashSet<String>();
                        var entries=zip.entries();int manifests=0;
                        while(entries.hasMoreElements()){
                            ZipEntry e=entries.nextElement();
                            if(e.getName().equals("vita-native-textures.json")&&++manifests>1)
                                throw new IOException("Duplicate texture manifest.");
                            String n=entryName(e.getName(),s);
                            if(e.isDirectory()||!knownImage(n))continue;
                            if(!names.add(n)||++count>MAX_FILES)throw new IOException("Duplicate or too many hashed textures.");
                            long declared=e.getSize();
                            if(declared<1||declared>MAX_IMAGE||total+declared>Math.min(MAX_PACK,remaining))
                                throw new IOException("Texture archive exceeds the storage limit.");
                            room(r,declared);
                            Path dest=stage.resolve(n);
                            try(var in=new CheckedInputStream(zip.getInputStream(e),new CRC32())){
                                long bytes=copy(in,dest,declared);
                                if(bytes!=declared||e.getCrc()!=in.getChecksum().getValue())
                                    throw new IOException("Texture archive checksum failed.");
                                if(!n.endsWith(validateImage(dest)))throw new IOException("Texture file extension does not match its format.");
                                total+=bytes;
                            }
                        }
                    }
                    Files.delete(archive);
                }
                if(count==0)throw new IOException("No supported 16-hex-hash PNG/DDS textures found.");
                JSONObject meta=new JSONObject().put("id",id).put("title",s.title()).put("version",s.version())
                        .put("label",label(c,uri)).put("created",System.currentTimeMillis());
                Files.write(stage.resolve("pack.json"),meta.toString().getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);
                Files.move(stage,packRoot.resolve(id),StandardCopyOption.ATOMIC_MOVE);published=true;
                return c.getString(R.string.texture_pack_imported,count,android.text.format.Formatter.formatFileSize(c,total));
            } finally { if(!published)discardFlat(stage); }
        });
    }
    private static String viewKey(Set<String> ids)throws Exception{
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(String.join("\\n",new TreeSet<>(ids)).getBytes(StandardCharsets.US_ASCII));
        StringBuilder b=new StringBuilder();for(byte x:digest)b.append(String.format(Locale.ROOT,"%02x",x&255));return "view-"+b;
    }
    private static boolean viewValid(Path p,String key)throws IOException{
        Path marker=p.resolve(".generated");
        if(!Files.isDirectory(p,NOFOLLOW)||!Files.isRegularFile(marker,NOFOLLOW)||Files.size(marker)>80)return false;
        try(var in=Files.newInputStream(marker,NOFOLLOW)){ return new String(StreamReads.read(in,81),StandardCharsets.US_ASCII).equals(key); }
    }
    private static void prepareView(Path root,Scope s,State state)throws Exception{
        if(state.enabled().isEmpty())return;
        String key=viewKey(state.enabled());Path dest=root.resolve(key);
        if(viewValid(dest,key))return;
        if(Files.exists(dest,NOFOLLOW))throw new IOException("Unexpected active pack view.");
        List<Pack> list=packs(root,s,state);
        var selected=new TreeMap<String,Item>();int found=0;
        for(Pack pack:list){
            if(!pack.enabled())continue;found++;
            var local=new TreeMap<String,Item>();
            for(Item file:images(root.resolve("packs").resolve(pack.id()))){
                String hash=file.name().substring(0,16);
                Item previous=local.get(hash);
                if(previous==null||file.name().endsWith(".png"))local.put(hash,file);
            }
            selected.putAll(local); // stable import time order; newest enabled wins
            if(selected.size()>MAX_FILES)throw new IOException("Too many enabled texture hashes.");
        }
        if(found!=state.enabled().size()||selected.isEmpty())throw new IOException("An enabled pack is missing.");
        Path stage=Files.createTempDirectory(root,".view-");boolean published=false;
        try{
            for(Item file:selected.values())Files.createLink(stage.resolve(file.name()),file.file());
            Files.write(stage.resolve(".generated"),key.getBytes(StandardCharsets.US_ASCII),StandardOpenOption.CREATE_NEW);
            Files.move(stage,dest,StandardCopyOption.ATOMIC_MOVE);published=true;
        }finally{if(!published)discardFlat(stage);}
    }
    private static void cleanupViews(Path root,State st)throws Exception{
        String keep=st.enabled().isEmpty()?"":viewKey(st.enabled());
        for(Path p:children(root,64)){
            String n=name(p);
            if(n.matches("view-[a-f0-9]{64}")&&!n.equals(keep)&&viewValid(p,n)){
                Files.delete(p.resolve(".generated"));discardFlat(p);
            }
        }
    }
    static String update(Context c,Scope s,String action,String id,int value)throws Exception{
        return locked(c,s,r->{State old=state(r);boolean master=old.master(),dump=old.dump();int budget=old.budget(),side=old.side();
            Set<String> enabled=new HashSet<>(old.enabled());
            switch(action){
                case "master" -> master=!master;
                case "dump" -> {if(!dumpAvailable(c))throw new IOException("Texture dumping requires the rebuilt native renderer."); dump=!dump;}
                case "budget" -> {if(!Set.of(64,128,256,512,768,1024).contains(value))throw new IOException("Invalid budget.");budget=value;}
                case "side" -> {if(!Set.of(1024,2048,4096).contains(value))throw new IOException("Invalid size limit.");side=value;}
                case "pack" -> {
                    if(id==null||packs(r,s,old).stream().noneMatch(p->p.id().equals(id)))throw new IOException("Pack no longer available.");
                    if(!enabled.remove(id))enabled.add(id);
                }
                default -> throw new IOException("Unknown texture setting.");
            }
            State next=new State(master,dump,budget,side,Set.copyOf(enabled));
            prepareView(r,s,next);save(r,next);
            try{cleanupViews(r,next);}catch(Exception cleanup){android.util.Log.w("VitaTextures","Old derived view retained",cleanup);}
            return c.getString(R.string.texture_pack_saved);
        });
    }
    static String removeCopy(Context c,Scope s,String id,boolean dump)throws Exception{
        if(id==null||!id.matches(UUID_PATTERN))throw new IOException("Invalid texture copy ID.");
        return locked(c,s,r->{
            State old=state(r);
            if(dump){
                if(dumps(r,s).stream().noneMatch(d->d.id().equals(id)))throw new IOException("Dump no longer available.");
                Path folder=r.resolve("dumps").resolve(id);images(folder);discardFlat(folder);
            }else{
                if(packs(r,s,old).stream().noneMatch(p->p.id().equals(id)))throw new IOException("Pack no longer available.");
                Set<String> ids=new HashSet<>(old.enabled());ids.remove(id);
                State next=new State(old.master(),old.dump(),old.budget(),old.side(),Set.copyOf(ids));
                prepareView(r,s,next);save(r,next);cleanupViews(r,next);
                Path folder=r.resolve("packs").resolve(id);images(folder);discardFlat(folder);
            }
            return c.getString(R.string.texture_copy_removed);
        });
    }
    public static boolean dumpAvailable(Context c){
        try(var in=c.getAssets().open("nativ/texture-dump-v1.txt")){
            return "VITANATIVE_TEXTURE_DUMP_V1".equals(new String(StreamReads.read(in,128),StandardCharsets.US_ASCII).trim());
        }catch(IOException missing){return false;}
    }
    /** Called before SDL loads. This lock remains owned until process exit, preventing view changes
     * or export while the native decoder is using hard-linked immutable files. */
    private static void requireInstalledEdition(Context c,Scope scope)throws Exception{
        var build=new HostedBuild(c,scope.title(),null,scope.version());
        GameDataStorage.requireAvailable(build);
        var prepared=build.preparedEdition();
        if(prepared!=null&&!scope.version().equals(prepared.version()))throw new IOException("Prepared edition changed.");
        Path sfo=build.fs.resolve("app0/sce_sys/param.sfo");
        if(!Files.isRegularFile(sfo,NOFOLLOW))throw new IOException("Installed title metadata unavailable.");
        try(var in=Files.newInputStream(sfo,NOFOLLOW)){
            byte[] metadata=StreamReads.read(in,65537);
            if(metadata.length>65536||!scope.title().equals(LibraryFiles.readSfoTitleId(metadata))
                    ||!scope.version().equals(LibraryFiles.readSfoString(metadata,"APP_VER")))
                throw new IOException("Installed title or version does not match the texture pack assignment.");
        }
    }
    public static synchronized void configure(Activity activity,String title) throws Exception {
        Os.unsetenv("RECOMP_TEXTURE_PACK");Os.unsetenv("VITANATIVE_TEXTURE_DUMP_DIR");
        if(sessionLock!=null || activity.getIntent().getBundleExtra("dev.vitanative.graphics.v1")==null)return;
        var intent=activity.getIntent();
        Scope scope=new Scope(intent.getStringExtra("vita_profile"),title,intent.getStringExtra("vita_cache_version"));
        Path r=root(activity,scope);
        FileChannel channel=lockChannel(r);FileLock lock=null;boolean keep=false;
        try{
            lock=channel.tryLock();if(lock==null)throw new IOException("Texture packs busy.");
            State st=state(r);
            if(st.master()&&!st.enabled().isEmpty()||st.dump()&&dumpAvailable(activity))
                requireInstalledEdition(activity,scope);
            if(st.master()&&!st.enabled().isEmpty()){
                String key=viewKey(st.enabled());Path view=r.resolve(key);
                if(!viewValid(view,key))throw new IOException("Texture pack view unavailable; open Texture packs to refresh.");
                var manager=activity.getSystemService(android.app.ActivityManager.class);
                var info=new android.app.ActivityManager.MemoryInfo();manager.getMemoryInfo(info);
                int safe=(int)Math.max(64,Math.min(1024,info.totalMem/(8*MIB)));
                if(info.lowMemory||manager.isLowRamDevice())safe=Math.min(safe,128);
                Os.setenv("RECOMP_TEXPACK_MAX_SIZE",Integer.toString(st.side()),true);
                Os.setenv("RECOMP_TEXPACK_BUDGET_MB",Integer.toString(Math.min(st.budget(),safe)),true);
                Os.setenv("RECOMP_TEXTURE_PACK",view.toString(),true);keep=true;
            }
            if(st.dump()&&dumpAvailable(activity)){
                List<Dump> old=dumps(r,scope);
                if(old.size()>=MAX_DUMP_SESSIONS||old.stream().mapToLong(Dump::bytes).sum()>MAX_DUMPS-256*MIB)
                    Toast.makeText(activity,R.string.texture_dump_full,Toast.LENGTH_LONG).show();
                else {
                    room(r,256*MIB);
                    Path dir=directory(directory(r,"dumps"),UUID.randomUUID().toString());
                    JSONObject meta=new JSONObject().put("title",scope.title()).put("version",scope.version()).put("created",System.currentTimeMillis());
                    Files.write(dir.resolve("dump.json"),meta.toString().getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);
                    save(r,new State(st.master(),false,st.budget(),st.side(),st.enabled()));
                    Os.setenv("VITANATIVE_TEXTURE_DUMP_DIR",dir.toString(),true);keep=true;
                }
            }
            if(keep){sessionChannel=channel;sessionLock=lock;}
        }catch(Exception failure){
            Os.unsetenv("RECOMP_TEXTURE_PACK");Os.unsetenv("VITANATIVE_TEXTURE_DUMP_DIR");keep=false;throw failure;
        }finally{if(!keep){if(lock!=null)lock.close();channel.close();}}
    }
    static String exportDump(Context c,Scope s,String id,Uri uri)throws Exception{
        if(id==null||!id.matches(UUID_PATTERN)||!"content".equals(uri.getScheme()))throw new IOException("Invalid dump export.");
        return locked(c,s,r->{
            if(dumps(r,s).stream().noneMatch(d->d.id().equals(id)&&d.count()>0))throw new IOException("No texture dump available.");
            try(var raw=c.getContentResolver().openOutputStream(uri,"wt")){
                if(raw==null)throw new IOException("Could not open export document.");
                try(var out=new ZipOutputStream(raw)){
                    out.putNextEntry(new ZipEntry("vita-native-textures.json"));
                    out.write(new JSONObject().put("title",s.title()).put("version",s.version()).toString().getBytes(StandardCharsets.UTF_8));out.closeEntry();
                    for(Item item:images(r.resolve("dumps").resolve(id))){
                        out.putNextEntry(new ZipEntry(item.name()));
                        try(var in=Files.newInputStream(item.file(),NOFOLLOW)){byte[] buf=new byte[65536];for(int n;(n=in.read(buf))!=-1;)if(n>0)out.write(buf,0,n);}out.closeEntry();
                    }
                }
            }
            return c.getString(R.string.texture_dump_exported);
        });
    }
}
