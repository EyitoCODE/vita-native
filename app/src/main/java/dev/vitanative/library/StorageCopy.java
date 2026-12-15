package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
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

    static <T> void replace(Destination<T> destination, String name, Writer writer) throws Exception {
        String transaction = UUID.randomUUID().toString();
        T temp = destination.create("copy-" + transaction + ".part");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = destination.openWrite(temp)) {
                if (stream == null) throw new IOException("Android could not open the destination.");
                writer.write(new DigestOutputStream(stream, digest));
            }
            byte[] expected = digest.digest();
            try (var input = destination.openRead(temp)) {
                if (input == null) throw new IOException("Android could not reopen the destination.");
                var verified = new DigestInputStream(input, digest);
                byte[] buffer = new byte[128 * 1024];
                while (verified.read(buffer) != -1) { /* Feed the digest. */ }
            }
            if (!MessageDigest.isEqual(expected, digest.digest())) throw new IOException("The storage copy did not verify.");
            T old = destination.find(name);
            T previous = old == null ? null : destination.rename(old, "previous-" + transaction + ".zip");
            try {
                destination.rename(temp, name);
                temp = null;
            } catch (IOException | RuntimeException failure) {
                if (previous != null) {
                    try { destination.rename(previous, name); }
                    catch (IOException | RuntimeException restoreFailed) {
                        // Keep the verified previous copy under its temporary name for manual recovery.
                        if (restoreFailed != failure) failure.addSuppressed(restoreFailed);
                    }
                }
                throw failure;
            }
            if (previous != null) destination.discard(previous);
        } finally {
            if (temp != null) destination.discard(temp);
        }
    }
}
