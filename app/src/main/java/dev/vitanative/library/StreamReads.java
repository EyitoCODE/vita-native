package dev.vitanative.library;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;

/** Bounded reads on Android 11 and later, including short reads from document providers. */
final class StreamReads {
    static int read(InputStream in, byte[] buffer, int offset, int limit) throws IOException {
        int total = 0;
        while (total < limit) {
            int count = in.read(buffer, offset + total, limit - total);
            if (count < 0) break;
            if (count == 0) throw new IOException("File provider stopped responding.");
            total += count;
        }
        return total;
    }

    static byte[] read(InputStream in, int limit) throws IOException {
        byte[] chunk = new byte[Math.min(limit, 65536)];
        int first = read(in, chunk, 0, chunk.length);
        if (first == limit) return chunk;
        if (first < chunk.length) return java.util.Arrays.copyOf(chunk, first);
        ByteArrayOutputStream out = new ByteArrayOutputStream(chunk.length);
        out.write(chunk, 0, first);
        while (out.size() < limit) {
            int n = read(in, chunk, 0, Math.min(chunk.length, limit - out.size()));
            if (n == 0) break;
            out.write(chunk, 0, n);
        }
        return out.toByteArray();
    }
}
