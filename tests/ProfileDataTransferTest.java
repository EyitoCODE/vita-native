package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Synthetic fixture only. Execute with the existing final-candidate save
 * test harness when explicitly authorized; never against installed user data. */
public final class ProfileDataTransferTest {
    private static final String TITLE="PCSE00240", SOURCE="12345678-1234-1234-1234-123456789abc", TARGET="default";
    private static final String SAVE="NinPri_PSV.dat";
    private interface Action {void run()throws IOException;}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void reject(Action action)throws IOException{
        try{action.run();throw new AssertionError("Expected rejection");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("vn-profile-transfer-");
        try{
            var from=new HostedSaves(root.toFile(),TITLE,SOURCE);
            var to=new HostedSaves(root.toFile(),TITLE,TARGET);
            Path src=FixtureFiles.write(Files.createDirectories(from.location()).resolve(SAVE),"source save");
            Path dst=FixtureFiles.write(Files.createDirectories(to.location()).resolve(SAVE),"target save");
            String originalBackup=to.backup();
            var plan=ProfileDataTransfer.review(root.toFile(),SOURCE,TARGET);
            check(plan.conflicts().equals(java.util.List.of(TITLE)),"exact conflict identified");
            FixtureFiles.write(src,"source changed after review");
            reject(()->ProfileDataTransfer.transfer(root.toFile(),plan,ProfileDataTransfer.Choice.BACKUP_REPLACE,()->{}));
            check(FixtureFiles.read(dst).equals("target save"),"stale review did not touch target");
            var fresh=ProfileDataTransfer.review(root.toFile(),SOURCE,TARGET);
            var kept=ProfileDataTransfer.transfer(root.toFile(),fresh,ProfileDataTransfer.Choice.KEEP_BOTH,()->{});
            check(kept.transferredTitles()==1&&FixtureFiles.read(dst).equals("target save"),"Keep Both did not mix active saves");
            check(to.backups().stream().anyMatch(n->n.contains("_profile-transfer_")),"incoming whole save available as restore point");
            check(to.backups().contains(originalBackup),"manual target restore point preserved");
            var again=ProfileDataTransfer.review(root.toFile(),SOURCE,TARGET);
            var replaced=ProfileDataTransfer.transfer(root.toFile(),again,ProfileDataTransfer.Choice.BACKUP_REPLACE,()->{});
            check(FixtureFiles.read(dst).equals(FixtureFiles.read(src)),"whole replacement matches source");
            try(var siblings=Files.list(to.location().getParent())){
                Path preserved=siblings.filter(p->p.getFileName().toString().startsWith(".savedata-preserved-default-"))
                        .findFirst().orElseThrow();
                check(FixtureFiles.read(preserved.resolve(SAVE)).equals("target save"),"prior destination preserved separately");
            }
            check(FixtureFiles.read(src).equals("source changed after review"),"source never modified");
            try(var session=from.openSession()){
                reject(()->ProfileDataTransfer.review(root.toFile(),SOURCE,TARGET));
            }
            var out=new ByteArrayOutputStream();
            var result=ProfileDataTransfer.exportVerified(root.toFile(),SOURCE,new VerifiedSaveExport.Destination(){
                public java.io.OutputStream openForWrite(){return out;}
                public java.io.InputStream reopenForRead(){return new ByteArrayInputStream(out.toByteArray());}
            },()->{});
            check(result.fileCount()>0&&out.size()>0,"verified local export");
            FixtureFiles.write(src,"new progress after export");
            reject(()->ProfileDataTransfer.removeReviewed(root.toFile(),result.proof(),()->{},
                    ()->{throw new AssertionError("Stale proof must not allow removal");}));
            check(FixtureFiles.read(src).equals("new progress after export"),"original source remains");
        }finally{
            // Only the synthetic temp fixture created by this test.
            try(var paths=Files.walk(root)){
                for(Path path:paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))Files.delete(path);
            }
        }
    }
}
