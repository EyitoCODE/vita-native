package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** PC model of the embedded-icon path, not an Android SAF or UI benchmark. */
public final class LibraryArtworkBench {
    private static final int EDGE = 128;

    private static final class Counts {
        int opens, bounds, decodes, hashes;
        long ms;
        void print(String mode, int titles) {
            System.out.printf(Locale.ROOT, "%s,%d,%d,%d,%d,%d,%d%n",
                    mode, titles, opens, bounds, decodes, hashes, ms);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Path root;
        final Path parent;
        final List<Path> files = new ArrayList<>();
        Fixture(Path parent) throws IOException {
            this.parent = Files.createDirectories(parent).toRealPath();
            root = Files.createTempDirectory(this.parent, "cover-probe-");
        }

        void make(int size) throws IOException {
            for (int i = 0; i < size; i++) {
                var image = new BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_ARGB);
                var random = new Random(62233L + i);
                for (int y = 0; y < EDGE; y++) {
                    for (int x = 0; x < EDGE; x++) {
                        int grain = random.nextInt(8);
                        image.setRGB(x, y, 0xff000000 | ((i * 13 + x + grain) & 255) << 16
                                | ((y * 2 + x / 3 + grain) & 255) << 8 | ((x ^ y ^ i) & 255));
                    }
                }
                Path file = root.resolve(i + ".png");
                if (!ImageIO.write(image, "png", file.toFile())) throw new IOException("PNG encoder unavailable");
                files.add(file);
            }
        }

        @Override public void close() throws IOException {
            if (!root.toRealPath().getParent().equals(parent)
                    || !root.getFileName().toString().startsWith("cover-probe-")) {
                throw new IOException("Refusing cleanup outside benchmark fixture root.");
            }
            try (var tree = Files.walk(root)) {
                for (Path path : tree.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void bounds(BufferedInputStream in, Counts count) throws IOException {
        try (ImageInputStream image = ImageIO.createImageInputStream(in)) {
            var readers = ImageIO.getImageReaders(image);
            if (!readers.hasNext()) throw new IOException("No image reader");
            ImageReader reader = readers.next();
            try {
                reader.setInput(image, true, true);
                if (reader.getWidth(0) != EDGE || reader.getHeight(0) != EDGE) {
                    throw new IOException("Unexpected fixture size");
                }
                count.bounds++;
            } finally {
                reader.dispose();
            }
        }
    }

    private static Counts baseline(List<Path> tiles) throws IOException {
        var count = new Counts();
        long start = System.nanoTime();
        for (Path path : tiles) {
            try (var in = new BufferedInputStream(Files.newInputStream(path))) {
                count.opens++;
                bounds(in, count);
            }
            try (var in = new BufferedInputStream(Files.newInputStream(path))) {
                count.opens++;
                BufferedImage image = ImageIO.read(in);
                if (image == null) throw new IOException("Bad fixture image");
                count.decodes++;
                checkPixels(image, count);
            }
        }
        count.ms = (System.nanoTime() - start) / 1_000_000;
        return count;
    }

    private static Counts withCache(List<Path> tiles, CatalogIconCache<BufferedImage> cache) throws IOException {
        var count = new Counts();
        long start = System.nanoTime();
        cache.beginScan();
        try {
            for (Path path : tiles) {
                BufferedImage icon = cache.thumbnail(() -> {
                    count.opens++;
                    return new BufferedInputStream(Files.newInputStream(path));
                }, bytes -> {
                    try (var header = new BufferedInputStream(new ByteArrayInputStream(bytes))) {
                        bounds(header, count);
                    }
                    BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
                    if (image == null) throw new IOException("Bad fixture image");
                    count.decodes++;
                    return image;
                }, () -> { throw new IOException("Unexpected oversized fixture"); });
                checkPixels(icon, count);
            }
        } finally {
            cache.finishScan();
        }
        count.ms = (System.nanoTime() - start) / 1_000_000;
        return count;
    }

    private static volatile int fingerprintSink;

    private static void checkPixels(BufferedImage image, Counts count) {
        fingerprintSink = Arrays.hashCode(image.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE));
        count.hashes++;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Supply a scratch benchmark directory");
        ImageIO.setUseCache(false);
        System.out.println("model,titles,source_opens,bounds_decodes,pixel_decodes,pixel_hashes,pc_ms");
        try (var fixture = new Fixture(Path.of(args[0]))) {
            fixture.make(500);
            baseline(fixture.files.subList(0, 10)); // Warm the JVM, not an application cache.
            for (int size : new int[]{10, 100, 500}) {
                var tiles = fixture.files.subList(0, size);
                baseline(tiles).print("baseline_first_scan", size);
                for (int repeat = 0; repeat < 3; repeat++) baseline(tiles).print("baseline_rescan", size);
                var cache = new CatalogIconCache<BufferedImage>(image -> EDGE * EDGE * 4L);
                withCache(tiles, cache).print("candidate_first_scan", size);
                for (int repeat = 0; repeat < 3; repeat++) withCache(tiles, cache).print("candidate_rescan", size);
            }
        }
    }
}
