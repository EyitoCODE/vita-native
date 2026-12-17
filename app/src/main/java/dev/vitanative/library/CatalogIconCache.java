package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.ToLongFunction;

/** A bounded, activity-local thumbnail cache. A fresh byte read is required for every hit. */
final class CatalogIconCache<T> {
    static final int MAX_ENCODED = 512 * 1024;
    private static final long DEFAULT_BYTES = 8L * 1024 * 1024;
    private static final int DEFAULT_ICONS = 256;

    @FunctionalInterface interface Source { InputStream open() throws IOException; }
    @FunctionalInterface interface Decoder<T> { T decode(byte[] content) throws IOException; }
    @FunctionalInterface interface Oversized<T> { T decode() throws IOException; }

    private record Entry<T>(T icon, long bytes) {}
    private final long limit;
    private final int maxEntries;
    private final ToLongFunction<T> weight;
    private final LinkedHashMap<ByteBuffer, Entry<T>> cache = new LinkedHashMap<>();
    private final Set<ByteBuffer> seen = new HashSet<>();
    private long retained;

    CatalogIconCache(ToLongFunction<T> weight) { this(DEFAULT_BYTES, DEFAULT_ICONS, weight); }

    CatalogIconCache(long limit, int maxEntries, ToLongFunction<T> weight) {
        this.limit = limit;
        this.maxEntries = maxEntries;
        this.weight = weight;
    }

    // Calls are confined to the activity's single catalog-scan lane.
    void beginScan() { seen.clear(); }

    T thumbnail(Source input, Decoder<T> decode, Oversized<T> fallback) throws IOException {
        byte[] bytes;
        try (InputStream in = input.open()) {
            if (in == null) return null;
            bytes = StreamReads.read(in, MAX_ENCODED + 1);
        }
        // Preserve streamed decoding for larger legacy icons. Do not retain their bytes or output here.
        if (bytes.length > MAX_ENCODED) return fallback.decode();
        if (bytes.length == 0) return null;

        ByteBuffer key = fingerprint(bytes);
        Entry<T> existing = cache.get(key);
        if (existing != null) {
            seen.add(key);
            return existing.icon();
        }
        T bitmap = decode.decode(bytes);
        if (bitmap != null) {
            long cost = weight.applyAsLong(bitmap);
            // Do not evict earlier hits during an ordered scan of a larger-than-cache library.
            // This keeps the first fitting covers warm instead of cycling through every entry.
            if (cost > 0 && cost <= limit - retained && cache.size() < maxEntries) {
                cache.put(key, new Entry<>(bitmap, cost));
                retained += cost;
                seen.add(key);
            }
        }
        return bitmap;
    }

    void finishScan() {
        for (var entries = cache.entrySet().iterator(); entries.hasNext();) {
            var entry = entries.next();
            if (!seen.contains(entry.getKey())) {
                retained -= entry.getValue().bytes();
                entries.remove();
            }
        }
        seen.clear();
    }

    private static ByteBuffer fingerprint(byte[] bytes) {
        try { return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(bytes)).asReadOnlyBuffer(); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
