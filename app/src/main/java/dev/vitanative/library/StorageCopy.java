package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.UUID;

/** Replaces a document only after a verified copy, without touching private working files. */
final class StorageCopy {
    @FunctionalInterface
    interface Writer { void write(OutputStream output) throws Exception; }

    interface Destination<T> {
        T create(String name) throws IOException;
        OutputStream openWrite(T file) throws IOException;
        InputStream openRead(T file) throws IOException;
        T find(String name) throws IOException;
        T rename(T file, String name) throws IOException;
        void discard(T file);
    }

    static void checkSize(long actual, long advertised) throws IOException {
        if (advertised >= 0 && actual != advertised) throw new IOException("File size changed during copy.");
    }

    static long transfer(InputStream input, OutputStream output, long expected, long advertised) throws IOException {
        long total = 0;
        byte[] buffer = new byte[128 * 1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (output != null) output.write(buffer, 0, count);
            total += count;
        }
        checkSize(total, expected);
        checkSize(total, advertised);
        return total;
    }

    private static byte[] digest(InputStream stream) throws Exception {
        if (stream == null) throw new IOException("Android could not reopen the destination.");
        try (stream) {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[128 * 1024];
            for (int count; (count = stream.read(buffer)) != -1;) digest.update(buffer, 0, count);
            return digest.digest();
        }
    }

    private static <T> void requireName(Destination<T> destination, T file, String name) throws IOException {
        if (file == null || !file.equals(destination.find(name)))
            throw new IOException("Could not confirm storage document: " + name);
    }

    static <T> void copyBackup(Destination<T> destination, String name, Path source) throws Exception {
        T existing = destination.find(name);
        if (existing != null) {
            byte[] expected = digest(Files.newInputStream(source));
            if (!MessageDigest.isEqual(expected, digest(destination.openRead(existing))))
                throw new IOException("Existing backup differs: " + name + ". Both files were kept.");
            requireName(destination, existing, name);
            return;
        }
        publish(destination, name, output -> Files.copy(source, output), false);
    }

    /** Only replace the managed automatic file if it is an exact copy of a
     * locally verified predecessor. Never overwrite an unknown user document. */
    static <T> void replaceAutomatic(Destination<T> destination,String name,Path source,
                                     java.util.List<Path> verifiedPrevious) throws Exception{
        T old=destination.find(name);
        byte[] previous=null;
        if(old!=null){
            previous=digest(destination.openRead(old));
            requireName(destination,old,name);
            if(MessageDigest.isEqual(previous,digest(Files.newInputStream(source))))return;
            boolean known=false;
            for(Path candidate:verifiedPrevious){
                if(Files.isRegularFile(candidate,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        &&MessageDigest.isEqual(previous,digest(Files.newInputStream(candidate)))){known=true;break;}
            }
            if(!known)throw new IOException("Existing automatic backup is not a recognized copy. It was preserved.");
        }
        publish(destination,name,output->Files.copy(source,output),true,old,true,previous);
    }

    static <T> void replace(Destination<T> destination, String name, Writer writer) throws Exception {
        publish(destination, name, writer, true);
    }

    private static <T> void publish(Destination<T> destination, String name, Writer writer,
                                    boolean replaceExisting) throws Exception {
        publish(destination,name,writer,replaceExisting,null,false,null);
    }

    private static <T> void publish(Destination<T> destination,String name,Writer writer,
            boolean replaceExisting,T expectedOld,boolean checkOld,byte[] expectedDigest) throws Exception{
        String transaction = UUID.randomUUID().toString();
        String staging = "copy-" + transaction + ".part";
        String recovery = "previous-" + transaction + ".zip";
        T old = destination.find(name);
        if(checkOld&&!java.util.Objects.equals(old,expectedOld))throw new IOException("Automatic backup changed during review.");
        if (!replaceExisting && old != null) throw new IOException("Backup appeared during sync.");
        T temp = destination.create(staging);
        requireName(destination, temp, staging);
        if (temp.equals(old)) throw new IOException("Unsafe staging document.");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = destination.openWrite(temp)) {
                if (stream == null) throw new IOException("Android could not open the destination.");
                writer.write(new DigestOutputStream(stream, digest));
            }
            byte[] expected = digest.digest();
            if (!MessageDigest.isEqual(expected, digest(destination.openRead(temp))))
                throw new IOException("The storage copy did not verify.");
            T previous = null;
            if (old != null) {
                requireName(destination, old, name);
                if(checkOld&&!MessageDigest.isEqual(expectedDigest,digest(destination.openRead(old))))
                    throw new IOException("Automatic backup bytes changed during review.");
                previous = destination.rename(old, recovery);
                requireName(destination, previous, recovery);
                if (temp.equals(previous)) throw new IOException("Unsafe recovery document.");
            }
            try {
                if (destination.find(name) != null) throw new IOException("Destination is occupied.");
                requireName(destination, temp, staging);
                T published = destination.rename(temp, name);
                temp = null;
                requireName(destination, published, name);
                if (published.equals(previous) || !MessageDigest.isEqual(expected, digest(destination.openRead(published))))
                    throw new IOException("Published backup did not verify.");
                requireName(destination, published, name);
                if (previous != null) requireName(destination, previous, recovery);
            } catch (Exception failure) {
                // Never overwrite an occupied or ambiguous destination during recovery.
                if (previous != null) {
                    try {
                        if (destination.find(name) == null) {
                            requireName(destination, previous, recovery);
                            requireName(destination, destination.rename(previous, name), name);
                        }
                    } catch (IOException | RuntimeException restoreFailed) {
                        if (restoreFailed != failure) failure.addSuppressed(restoreFailed);
                    }
                }
                throw failure;
            }
            if (previous != null) destination.discard(previous);
        } finally {
            if (temp != null) {
                try {
                    if (temp.equals(destination.find(staging)) && !temp.equals(destination.find(recovery))
                            && !temp.equals(destination.find(name))) destination.discard(temp);
                } catch (IOException | RuntimeException ignored) { /* Leave uncertain documents intact. */ }
            }
        }
    }
}
