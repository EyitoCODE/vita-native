package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class CatalogIconCacheTest {
    private static int opens, decodes, fallbacks;

    public static void main(String[] args) throws Exception {
        var cache = new CatalogIconCache<String>(2, 2, icon -> 1);
        cache.beginScan();
        icon(cache, "a"); icon(cache, "b"); icon(cache, "c");
        cache.finishScan();
        check(decodes == 3 && opens == 3, "cold icons use a single fresh read each");
        cache.beginScan();
        icon(cache, "a"); icon(cache, "b"); icon(cache, "c");
        cache.finishScan();
        check(decodes == 4 && opens == 6, "warm pass retains bounded first hits without thrashing");

        cache.beginScan();
        check(icon(cache, "z").equals("z"), "same-size changed bytes are freshly decoded");
        cache.finishScan(); // missing covers a/b are no longer retained
        cache.beginScan();
        try {
            cache.thumbnail(() -> { throw new IOException("disconnected"); }, b -> "wrong", () -> "wrong");
            throw new AssertionError("Unavailable source must not return a previous thumbnail");
        } catch (IOException expected) {}
        cache.finishScan();
        cache.beginScan();
        icon(cache, "a");
        icon(cache, "a");
        byte[] large = new byte[CatalogIconCache.MAX_ENCODED + 1];
        check(cache.thumbnail(() -> new ByteArrayInputStream(large), b -> "wrong", () -> {
            fallbacks++; return "streamed";
        }).equals("streamed"), "large legacy input keeps its streaming path");
        check(fallbacks == 1 && decodes == 6, "disconnected entries prune and identical bytes share work");
        cache.finishScan();

        cache.beginScan();
        check(cache.thumbnail(() -> new ByteArrayInputStream(new byte[]{44}), b -> null, () -> "wrong") == null,
                "bad image yields no bitmap");
        check(cache.thumbnail(() -> new ByteArrayInputStream(new byte[]{44}), b -> "decoded", () -> "wrong")
                .equals("decoded"), "failed decode is not kept as a cache hit");
        cache.finishScan();
        System.out.println("Catalog thumbnail bounds, content changes, disconnection and reuse passed.");
    }

    private static String icon(CatalogIconCache<String> cache, String text) throws IOException {
        return cache.thumbnail(() -> {
            opens++;
            return new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII));
        }, b -> {
            decodes++;
            return new String(b, StandardCharsets.US_ASCII);
        }, () -> { throw new AssertionError("Unexpected streaming fallback"); });
    }

    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
}
