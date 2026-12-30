package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;

public final class PlainVitaSelfTest {
    private static final int WRAP = 0x1000, ELF = 0xa0, PH = 0xe0, SEGS = 0x100;
    private static final int DATA = 0x100, PAYLOAD = 0x12080;

    public static void main(String[] args) throws Exception {
        byte[] bytes = sample();
        check(bytes, PlainVitaSelf.Kind.CONTIGUOUS);
        require(PlainVitaSelf.inspect(new ByteArrayInputStream(bytes), 0) == PlainVitaSelf.Kind.CONTIGUOUS,
                "does not require provider size metadata");
        byte[] encrypted = changed(bytes, SEGS + 24, 1);
        put(encrypted).putShort(8, (short)0x540);
        put(encrypted).putLong(SEGS + 16, 2);
        check(encrypted, PlainVitaSelf.Kind.ENCRYPTED);
        check(changed(bytes, SEGS + 16, 2), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, SEGS + 24, 0), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, SEGS, WRAP + DATA + 1), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, 0x50, Long.MAX_VALUE), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, 0x50, -1), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, 0x18, Long.MAX_VALUE), PlainVitaSelf.Kind.UNSUPPORTED);
        check(changed(bytes, PH + 4, 0x7fff_ffff), PlainVitaSelf.Kind.UNSUPPORTED);
        byte[] mismatched = bytes.clone();
        put(mismatched).putInt(WRAP + 52 + 24, 0);
        check(mismatched, PlainVitaSelf.Kind.UNSUPPORTED);
        check(Arrays.copyOf(bytes, WRAP + 10), PlainVitaSelf.Kind.UNSUPPORTED);
        check(Arrays.copyOf(bytes, bytes.length - 1), PlainVitaSelf.Kind.UNSUPPORTED);
        check(Arrays.copyOf(bytes, bytes.length + 1), PlainVitaSelf.Kind.UNSUPPORTED);
        var root = Files.createTempDirectory("vita3k-plain-fixture-");
        try {
            var src = Files.write(root.resolve("untouched-origin.bin"), bytes);
            var dst = root.resolve("staged.elf");
            PlainVitaSelf.extract(src, dst, () -> {});
            require(Arrays.equals(Files.readAllBytes(dst), Arrays.copyOfRange(bytes, WRAP, bytes.length)),
                    "decoded output is the exact inner ELF");
            require(Arrays.equals(Files.readAllBytes(src), bytes), "read-only source");
            mustFail(() -> PlainVitaSelf.extract(src, dst, () -> {}));
            require(Arrays.equals(Files.readAllBytes(dst), Arrays.copyOfRange(bytes, WRAP, bytes.length)),
                    "never overwrite a sidecar");
            var interrupted = root.resolve("interrupted.elf");
            int[] checkpoints = {0};
            mustFail(() -> PlainVitaSelf.extract(src, interrupted, () -> {
                if (++checkpoints[0] == 2) throw new IOException("cancelled");
            }));
            require(!Files.exists(interrupted), "partial output cleaned on cancellation");
            var locked = Files.write(root.resolve("encrypted.bin"), encrypted);
            var empty = root.resolve("never-created.elf");
            mustFail(() -> PlainVitaSelf.extract(locked, empty, () -> {}));
            require(!Files.exists(empty), "no encrypted output created");
        } finally {
            try (var files = Files.walk(root)) {
                for (var file : files.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) Files.delete(file);
            }
        }
        System.out.println("Vita3K plaintext-wrapper acceptance and private extract tests passed.");
    }

    private static byte[] sample() {
        byte[] bytes = new byte[WRAP + PAYLOAD];
        var b = put(bytes);
        b.putInt(0,0x00454353).putInt(4,3).putShort(8,(short)0xc0).putShort(10,(short)1)
         .putInt(12,0x600).putLong(0x10,WRAP).putLong(0x18,PAYLOAD).putLong(0x20,bytes.length)
         .putLong(0x38,ELF).putLong(0x40,PH).putLong(0x50,SEGS);
        for (int e : new int[]{ELF, WRAP}) {
            b.putInt(e,0x464c457f).put(e + 4,(byte)1).put(e + 5,(byte)1).put(e + 6,(byte)1)
             .putShort(e + 16,(short)0xfe04).putShort(e + 18,(short)40).putInt(e + 20,1)
             .putInt(e + 24,8).putInt(e + 28,52).putShort(e + 40,(short)52)
             .putShort(e + 42,(short)32).putShort(e + 44,(short)1);
        }
        for (int p : new int[]{PH, WRAP + 52}) {
            b.putInt(p,1).putInt(p + 4,DATA).putInt(p + 16,PAYLOAD - DATA)
             .putInt(p + 20,PAYLOAD - DATA).putInt(p + 24,5);
        }
        b.putLong(SEGS,WRAP + DATA).putLong(SEGS + 8,PAYLOAD - DATA)
         .putLong(SEGS + 16,1).putLong(SEGS + 24,2);
        for (int i = WRAP + DATA; i < bytes.length; i++) bytes[i] = (byte)(i * 31);
        return bytes;
    }

    private static ByteBuffer put(byte[] bytes) { return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); }

    private static byte[] changed(byte[] base, int at, long value) {
        byte[] copy = base.clone();
        put(copy).putLong(at, value);
        return copy;
    }

    private static void check(byte[] bytes, PlainVitaSelf.Kind expected) throws IOException {
        require(PlainVitaSelf.inspect(new ByteArrayInputStream(bytes), bytes.length) == expected, "expected " + expected);
    }

    private interface Fallible { void run() throws IOException; }
    private static void mustFail(Fallible work) throws IOException {
        try { work.run(); } catch (IOException succeeded) { return; }
        throw new AssertionError("malformed or occupied destination accepted");
    }

    private static void require(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
