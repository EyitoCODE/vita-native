package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Unwraps only the documented, contiguous, already-decoded Vita3K FSELF layout. No crypto. */
final class PlainVitaSelf {
    private static final int HEADER = 0x1000, PREFIX = 0x4000, EHDR = 52, PHDR = 32, SEGMENT = 32;
    private static final long MAX_PAYLOAD = 128L * 1024 * 1024;
    enum Kind { CONTIGUOUS, ENCRYPTED, UNSUPPORTED }
    private record Probe(Kind kind, long bytes) {
        static Probe of(Kind kind) { return new Probe(kind, 0); }
    }

    private PlainVitaSelf() {}

    static Kind inspect(InputStream in, long sourceSize) throws IOException {
        return inspect(StreamReads.read(in, PREFIX), sourceSize).kind();
    }

    private static Probe inspect(byte[] prefix, long sourceSize) {
        if (prefix.length < 0x80) return Probe.of(Kind.UNSUPPORTED);
        ByteBuffer buf = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getInt(0) != 0x00454353 || buf.getInt(4) != 3 || u16(buf, 0x0a) != 1)
            return Probe.of(Kind.UNSUPPORTED);
        long header = buf.getLong(0x10), bytes = buf.getLong(0x18), advertised = buf.getLong(0x20);
        long elf = buf.getLong(0x38), program = buf.getLong(0x40), segment = buf.getLong(0x50);
        if (header < 0x80 || !range(elf, EHDR, header) || elf < 0x80
                || !range(elf, EHDR, prefix.length) || !armElf(buf, (int)elf))
            return Probe.of(Kind.UNSUPPORTED);
        int items = u16(buf, (int)elf + 44);
        long table = (long) items * PHDR;
        if (items < 1 || items > 128 || program < elf + EHDR || segment < program
                || !range(program, table, segment)
                || !range(segment, (long)items * SEGMENT, Math.min(header, prefix.length)))
            return Probe.of(Kind.UNSUPPORTED);
        boolean encrypted = false, plain = true;
        for (int i = 0; i < items; i++) {
            int e = (int)segment + i * SEGMENT;
            long compression = buf.getLong(e + 16), encryption = buf.getLong(e + 24);
            encrypted |= encryption == 1;
            plain &= encryption == 2 && compression == 1;
        }
        if (encrypted) return Probe.of(Kind.ENCRYPTED);
        if (!plain || header != HEADER || u16(buf, 8) != 0xc0 || buf.getInt(0x0c) != 0x600
                || bytes < EHDR + table || bytes > MAX_PAYLOAD || advertised != HEADER + bytes
                || prefix.length > advertised || prefix.length < PREFIX && prefix.length != advertised
                || sourceSize > 0 && advertised != sourceSize
                || !range(HEADER, EHDR + table, prefix.length) || !armElf(buf, HEADER)
                || buf.getInt(HEADER + 28) != EHDR || u16(buf, HEADER + 40) != EHDR
                || u16(buf, HEADER + 42) != PHDR || u16(buf, HEADER + 44) != items
                || u16(buf, (int)elf + 16) != u16(buf, HEADER + 16)
                || buf.getInt((int)elf + 24) != buf.getInt(HEADER + 24))
            return Probe.of(Kind.UNSUPPORTED);
        // Old Vita3K embeds an exact ELF and pairs each program segment with a
        // matching uncompressed, non-encrypted copy inside that same ELF.
        boolean executable = false;
        for (int i = 0; i < items; i++) {
            int p = HEADER + EHDR + i * PHDR;
            int wrapped = (int) program + i * PHDR;
            int e = (int) segment + i * SEGMENT;
            for (int j = 0; j < 28; j += 4) {
                if (buf.getInt(wrapped + j) != buf.getInt(p + j)) return Probe.of(Kind.UNSUPPORTED);
            }
            long offset = u32(buf, p + 4), size = u32(buf, p + 16);
            if (!range(offset, size, bytes) || buf.getLong(e) != HEADER + offset || buf.getLong(e + 8) != size)
                return Probe.of(Kind.UNSUPPORTED);
            if (buf.getInt(p) == 1) {
                if (size > u32(buf, p + 20)) return Probe.of(Kind.UNSUPPORTED);
                executable |= size != 0 && (buf.getInt(p + 24) & 1) != 0;
            }
        }
        long sections = u32(buf, HEADER + 32);
        int sectionEntry = u16(buf, HEADER + 46), sectionCount = u16(buf, HEADER + 48);
        if (!executable || (sections != 0 || sectionCount != 0)
                && (sections == 0 || sectionCount == 0 || sectionEntry != 40
                    || !range(sections, (long)sectionCount * sectionEntry, bytes)))
            return Probe.of(Kind.UNSUPPORTED);
        return new Probe(Kind.CONTIGUOUS, bytes);
    }

    /** Destination must be a new path in the build's private work directory. */
    static void extract(Path input, Path output, Checkpoint checkpoint) throws IOException {
        if (!Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        long size = Files.size(input);
        try (var in = Files.newInputStream(input, LinkOption.NOFOLLOW_LINKS)) {
            byte[] prefix = StreamReads.read(in, PREFIX);
            Probe probe = inspect(prefix, size);
            if (probe.kind() != Kind.CONTIGUOUS) throw invalid();
            boolean created = false, complete = false;
            try {
                try (var out = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    created = true;
                    checkpoint.check();
                    int fromPrefix = (int)Math.min(probe.bytes(), prefix.length - HEADER);
                    out.write(prefix, HEADER, fromPrefix);
                    long remaining = probe.bytes() - fromPrefix;
                    byte[] chunk = new byte[64 * 1024];
                    while (remaining > 0) {
                        checkpoint.check();
                        int bytes = (int)Math.min(remaining, chunk.length);
                        if (StreamReads.read(in, chunk, 0, bytes) != bytes) throw invalid();
                        out.write(chunk, 0, bytes);
                        remaining -= bytes;
                    }
                    if (in.read() != -1) throw invalid();
                    checkpoint.check();
                }
                complete = true;
            } finally {
                if (created && !complete) Files.deleteIfExists(output);
            }
        }
    }

    interface Checkpoint { void check() throws IOException; }

    private static boolean armElf(ByteBuffer buf, int offset) {
        return buf.getInt(offset) == 0x464c457f && buf.get(offset + 4) == 1
                && buf.get(offset + 5) == 1 && buf.get(offset + 6) == 1
                && u16(buf, offset + 18) == 40 && buf.getInt(offset + 20) == 1;
    }

    private static boolean range(long start, long size, long limit) {
        return start >= 0 && size >= 0 && start <= limit && size <= limit - start;
    }

    private static int u16(ByteBuffer buf, int offset) { return Short.toUnsignedInt(buf.getShort(offset)); }
    private static long u32(ByteBuffer buf, int offset) { return Integer.toUnsignedLong(buf.getInt(offset)); }
    private static IOException invalid() { return new IOException("The staged SELF could not be verified as an uncompressed, decrypted Vita ELF."); }
}
