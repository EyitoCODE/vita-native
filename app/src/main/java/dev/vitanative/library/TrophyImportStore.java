package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Caller holds the native title lock; only an explicitly reviewed exact file can be replaced. */
final class TrophyImportStore {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;

    static byte[] read(Path path) throws IOException {
        if (Files.notExists(path, LOCAL)) return null;
        if (!Files.isRegularFile(path, LOCAL)) throw new IOException("Existing trophy data was preserved.");
        try (var source = Files.newInputStream(path, LOCAL)) {
            return StreamReads.read(source, Vita3kTrophyMerge.NATIVE_BYTES + 1);
        }
    }

    static void commit(Path target, byte[] reviewed, Vita3kTrophyMerge.Merge merged, Checkpoint check)
            throws IOException {
        if (!Arrays.equals(reviewed, read(target))) throw new IOException("Local trophies changed. Review the import again.");
        if (!merged.changed()) return;
        check.check();
        Path folder = target.getParent();
        if (Files.notExists(folder, LOCAL)) Files.createDirectory(folder);
        if (!Files.isDirectory(folder, LOCAL)) throw new IOException("The local trophy folder is unavailable.");
        if(reviewed!=null){
            Path backups=folder.resolve(".import-backups");
            if(Files.notExists(backups,LOCAL))Files.createDirectory(backups);
            if(!Files.isDirectory(backups,LOCAL))throw new IOException("Trophy backup folder unavailable; progress was preserved.");
            Path backup=backups.resolve(target.getFileName()+"-"+java.util.UUID.randomUUID()+".bak");
            try(var output=FileChannel.open(backup,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LOCAL)){
                ByteBuffer bytes=ByteBuffer.wrap(reviewed);while(bytes.hasRemaining())output.write(bytes);output.force(true);
            }
            if(!Arrays.equals(reviewed,read(backup)))throw new IOException("Could not verify the trophy safety backup.");
        }
        Path temporary = Files.createTempFile(folder, ".import-trophies-", ".tmp");
        try {
            try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE, LOCAL)) {
                ByteBuffer buffer = ByteBuffer.wrap(merged.nativeBytes());
                while (buffer.hasRemaining()) output.write(buffer);
                output.force(true);
            }
            check.check();
            if(!Arrays.equals(reviewed,read(target)))throw new IOException("Local trophies changed before publication.");
            if(!Arrays.equals(merged.nativeBytes(),read(temporary)))throw new IOException("Could not verify the staged trophies.");
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    interface Checkpoint { void check() throws IOException; }
}
