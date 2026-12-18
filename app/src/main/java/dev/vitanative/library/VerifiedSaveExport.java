package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Check that the selected destination reads back exactly the bytes copied from a local ZIP. */
final class VerifiedSaveExport {
    interface Destination {
        OutputStream openForWrite() throws IOException;
        InputStream reopenForRead() throws IOException;
    }

    private VerifiedSaveExport() {}

    static void copy(InputStream backup, long size, Destination destination) throws IOException {
        if (size <= 0) throw new IOException("The local backup is empty.");
        byte[] source;
        try (var output = destination.openForWrite()) {
            if (output == null) throw new IOException("No export output stream.");
            source = digest(backup, output, size);
        } catch (IOException | SecurityException writeFailed) {
            throw new IOException("Couldn't finish writing the export. The destination may contain an incomplete copy. "
                    + "Your local backup was kept.", writeFailed);
        }

        try (var input = destination.reopenForRead()) {
            if (input == null || !MessageDigest.isEqual(source, digest(input, null, size)))
                throw new IOException("Export did not match the local backup.");
        } catch (IOException | SecurityException readFailed) {
            throw new IOException("Couldn't verify the exported ZIP. Don't use this copy for a transfer. "
                    + "Your local backup was kept. Try exporting to a different folder.", readFailed);
        }
    }

    private static byte[] digest(InputStream input, OutputStream output, long size) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] buffer = new byte[64 * 1024];
        long remaining = size;
        while (remaining != 0) {
            int n = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
            if (n <= 0) throw new IOException("The export stream ended early.");
            digest.update(buffer, 0, n);
            if (output != null) output.write(buffer, 0, n);
            remaining -= n;
        }
        if (input.read() != -1) throw new IOException("The export stream contains extra bytes.");
        return digest.digest();
    }
}
