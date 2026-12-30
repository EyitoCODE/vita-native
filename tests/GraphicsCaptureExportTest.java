package dev.vitanative.library;
import java.io.*;
import java.nio.file.*;
import java.util.*;
class GraphicsCaptureExportTest {
    static void put(DataOutputStream d, String tag, int n) throws IOException {
        d.writeBytes(tag); d.writeInt(Integer.reverseBytes(n));
        for (int i=0;i<n;i++) d.writeByte(0);
    }
    static File fixture(Path dir,String name,boolean done,boolean extra) throws IOException {
        File f=dir.resolve(name).toFile();
        try(DataOutputStream d=new DataOutputStream(new FileOutputStream(f))) {
            d.writeBytes("VFCP"); d.writeInt(Integer.reverseBytes(1));
            put(d,"MEMP",10); put(d,"SCEN",4); put(d,"DRAW",4); put(d,"ENDS",0); put(d,"PRES",20);
            if(done) put(d,"DONE",0); if(extra) d.writeByte(1);
        }
        return f;
    }
    static void check(boolean ok,String why) {if(!ok)throw new AssertionError(why);}
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("vn-capture-export");
        Path dir=Files.createDirectories(root.resolve("games/PCSA99999"));
        Path sub=Files.createDirectories(dir.resolve("captures"));
        File valid=fixture(dir,"capture_21.vfc",true,false);
        fixture(sub,"frame_22.vfc",true,false);
        fixture(dir,"capture_23.vfc",false,false);
        fixture(dir,"capture_24.vfc",true,true);
        fixture(dir,"private-save.vfc",true,false);
        File unknown=fixture(dir,"capture_25.vfc",true,false);
        try(RandomAccessFile r=new RandomAccessFile(unknown,"rw")){r.seek(8);r.writeBytes("XXXX");}
        File meta=dir.resolve("capture_state_123_4.vfm").toFile();
        try(DataOutputStream d=new DataOutputStream(new FileOutputStream(meta))){
            d.writeBytes("VFCM"); d.writeInt(Integer.reverseBytes(1)); put(d,"SCEN",4); put(d,"DRAW",4); put(d,"ENDS",0); put(d,"PRES",20);put(d,"DONE",0);
        }
        File badMeta=dir.resolve("capture_state_123_5.vfm").toFile();
        try(DataOutputStream d=new DataOutputStream(new FileOutputStream(badMeta))){
            d.writeBytes("VFCM");d.writeInt(Integer.reverseBytes(1));put(d,"MEMP",10);put(d,"PRES",20);put(d,"DONE",0);
        }
        var captures=GraphicsCaptureExport.find(root.toFile(),"PCSA99999");
        check(captures.size()==3,"only complete correctly named frames");
        check(captures.stream().allMatch(c->c.frames()==1),"frame count");
        var cap=captures.stream().filter(c->c.file().equals(valid)).findFirst().orElseThrow();
        var out=new ByteArrayOutputStream();
        GraphicsCaptureExport.copy(root.toFile(),cap,out);
        check(Arrays.equals(Files.readAllBytes(valid.toPath()),out.toByteArray()),"exact bytes");
        try(RandomAccessFile r=new RandomAccessFile(valid,"rw")){r.setLength(r.length()-1);}
        try { GraphicsCaptureExport.copy(root.toFile(),cap,new ByteArrayOutputStream()); throw new AssertionError("changed file exported"); }
        catch(IOException expected){}
        try { GraphicsCaptureExport.find(root.toFile(),"../bad");throw new AssertionError("traversal accepted"); }
        catch(IOException expected){}
        // Remove only the test-owned tree, bottom-up via Java, from its freshly-created temp directory.
        try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        System.out.println("PASS complete VFC, exact export, malformed/truncated/private name and changed source rejection");
    }
}

