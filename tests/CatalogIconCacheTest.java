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
        installedCache();
        System.out.println("Catalog thumbnail bounds, content changes, disconnection and reuse passed.");
    }

    private static void installedCache() throws IOException {
        // Synthetic locally generated image bytes; bitmap decoding is Android-only.
        byte[] png = java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGMQqljwHwAD9AIqDQ/qfwAAAABJRU5ErkJggg==");
        var root = java.nio.file.Files.createTempDirectory("installed-icon-cache");
        try {
            var a = new Game("PCSE99996", "Fixture A", "01.00");
            var revised = new Game(a.titleId(), "Fixture A", "01.01");
            var other = new Game("PCSB99996", "Different region", a.version());
            var budget = java.nio.file.Files.createDirectory(root.resolve("budget"));
            var manual = java.nio.file.Files.write(budget.resolve("manual.png"),new byte[512]);
            CatalogInstalledIconCache.remember(budget,a,png,1,png.length+255L);
            check(CatalogInstalledIconCache.read(budget,a)==null,"byte cap declines before write");
            CatalogInstalledIconCache.remember(budget,a,png,1,png.length+256L);
            check(java.util.Arrays.equals(png,CatalogInstalledIconCache.read(budget,a)),
                    "small injected byte/entry budget accepts one bounded icon");
            CatalogInstalledIconCache.remember(budget,other,png,1,1024);
            check(CatalogInstalledIconCache.read(budget,other)==null,"entry cap declines new title without eviction");
            check(java.util.Arrays.equals(png,CatalogInstalledIconCache.read(budget,a)),"entry cap retains previous icon");
            CatalogInstalledIconCache.remember(budget,revised,png,1,png.length+256L);
            check(CatalogInstalledIconCache.read(budget,a)==null
                    && java.util.Arrays.equals(png,CatalogInstalledIconCache.read(budget,revised)),"replacement does not add entry");
            check(java.nio.file.Files.size(manual)==512,"budget never counts/removes manual file");
            CatalogInstalledIconCache.remember(budget,other,png,2,png.length+256L);
            check(CatalogInstalledIconCache.read(budget,other)==null,"aggregate byte cap declines second title");
            check(java.util.Arrays.equals(png,CatalogInstalledIconCache.read(budget,revised)),
                    "aggregate cap retains current fallback");
            CatalogInstalledIconCache.remember(root, a, png);
            check(java.util.Arrays.equals(png, CatalogInstalledIconCache.read(root, a)), "exact icon fallback");
            check(CatalogInstalledIconCache.read(root, revised) == null, "wrong revision no fallback");
            check(CatalogInstalledIconCache.read(root, other) == null, "wrong regional title no fallback");
            var file = root.resolve(a.titleId()+"-embedded-icon-v1.bin");
            long size = java.nio.file.Files.size(file);
            var mtime = java.nio.file.Files.getLastModifiedTime(file);
            CatalogInstalledIconCache.remember(root, a, png);
            check(java.nio.file.Files.getLastModifiedTime(file).equals(mtime), "unchanged bytes do not rewrite cache");
            byte[] oversized = new byte[CatalogInstalledIconCache.MAX_BYTES+1];
            System.arraycopy(png,0,oversized,0,png.length);
            CatalogInstalledIconCache.remember(root, a, oversized);
            check(java.nio.file.Files.size(file)==size && java.util.Arrays.equals(png,CatalogInstalledIconCache.read(root,a)),
                    "oversize icon never replaces good fallback");
            CatalogInstalledIconCache.remember(root, revised, png);
            check(CatalogInstalledIconCache.read(root, a)==null
                    && java.util.Arrays.equals(png,CatalogInstalledIconCache.read(root,revised)),
                    "one-file cache atomically replaces revision; previous not mislabelled");
            byte[] corrupt = java.nio.file.Files.readAllBytes(file);corrupt[corrupt.length-1]^=1;
            java.nio.file.Files.write(file,corrupt);
            check(CatalogInstalledIconCache.read(root,revised)==null,"corrupt cache rejected");
            CatalogInstalledIconCache.remember(root,revised,png);
            check(java.util.Arrays.equals(png,CatalogInstalledIconCache.read(root,revised)),"verified icon refreshes corrupt cache");
            // Keep a manually named unrelated file untouched.
            var custom = java.nio.file.Files.write(root.resolve("custom-cover.png"),new byte[]{9,8,7});
            CatalogInstalledIconCache.remember(root,other,png);
            check(java.util.Arrays.equals(java.nio.file.Files.readAllBytes(custom),new byte[]{9,8,7}),"manual artwork untouched");
            java.nio.file.Files.delete(file);
            boolean symlink = false;
            try { java.nio.file.Files.createSymbolicLink(file, custom); symlink=true; }
            catch(IOException|UnsupportedOperationException|SecurityException unsupported) {
                System.out.println("Icon cache symlink fixture unavailable on this host.");
            }
            if(symlink){
                check(CatalogInstalledIconCache.read(root,revised)==null,"symlink cache read rejected");
                CatalogInstalledIconCache.remember(root,revised,png);
                check(java.nio.file.Files.isSymbolicLink(file)
                        &&java.util.Arrays.equals(java.nio.file.Files.readAllBytes(custom),new byte[]{9,8,7}),"symlink cache write ignored");
            }
        } finally {
            try(var paths=java.nio.file.Files.walk(root)){
                for(var p:paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable()))
                    java.nio.file.Files.delete(p);
            }
        }
        System.out.println("Installed icon exact revision/cache integrity and manual art isolation passed.");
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
