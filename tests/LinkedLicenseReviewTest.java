package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static dev.vitanative.library.LinkedLicenseReview.Result.*;

/** Original synthetic SFOs and an identifier-only stream. No license bytes or Android device needed. */
public final class LinkedLicenseReviewTest {
    private static final String TITLE = "PCSE99999", VERSION = "01.00";
    private static final String CONTENT = "UP0000-PCSE99999_00-MOCKBASE00000000";
    private static final byte[] BASE = sfo(TITLE, VERSION, "gd", CONTENT);
    private static int checks;

    static byte[] sfo(String title, String revision, String category, String content) {
        String[] keys = {"TITLE_ID", "TITLE", "APP_VER", "CATEGORY", "CONTENT_ID"};
        String[] values = {title, "Synthetic base", revision, category, content};
        int count = content == null ? 4 : 5;
        int keyStart = 20 + count * 16, valueStart = keyStart;
        for (int i = 0; i < count; i++) valueStart += keys[i].length() + 1;
        valueStart = (valueStart + 3) & ~3;
        ByteBuffer b = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46535000).putInt(0x101).putInt(keyStart).putInt(valueStart).putInt(count);
        int key = keyStart, value = valueStart;
        for (int i = 0; i < count; i++) {
            byte[] name = (keys[i] + "\0").getBytes(StandardCharsets.US_ASCII);
            byte[] text = (values[i] + "\0").getBytes(StandardCharsets.UTF_8);
            int capacity = (text.length + 3) & ~3;
            b.putShort((short) (key - keyStart)).putShort((short) 0x0204)
                    .putInt(text.length).putInt(capacity).putInt(value - valueStart);
            System.arraycopy(name, 0, b.array(), key, name.length);
            System.arraycopy(text, 0, b.array(), value, text.length);
            key += name.length;
            value += capacity;
        }
        return Arrays.copyOf(b.array(), value);
    }

    // Partial skips and reads simulate a document provider. Touching any other field fails.
    private static final class Identifier extends InputStream {
        private final byte[] id;
        private int pos;
        Identifier(String content) { this(content, 48); }
        Identifier(String content, int length) {
            id = Arrays.copyOf(content.getBytes(StandardCharsets.US_ASCII), length);
        }
        @Override public long skip(long n) {
            if (n <= 0 || pos + n > 16) throw new AssertionError("Unexpected skip");
            int count = (int) Math.min(n, 3);
            pos += count;
            return count;
        }
        @Override public int read(byte[] out, int offset, int n) {
            if (pos < 16 || pos + n > 64) throw new AssertionError("Read outside identifier");
            int count = Math.min(Math.min(n, 5), 16 + id.length - pos);
            if (count <= 0) return -1;
            System.arraycopy(id, pos - 16, out, offset, count);
            pos += count;
            return count;
        }
        @Override public int read() { throw new AssertionError("Unexpected read"); }
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError("Linked license assertion " + (checks + 1));
        checks++;
    }

    private static void rejectSource(byte[] sfo) {
        var input = new Identifier(CONTENT);
        check(!LinkedLicenseReview.validBase(sfo, TITLE, VERSION));
        check(LinkedLicenseReview.inspect(sfo, TITLE, VERSION, 512, input) == INVALID_SOURCE && input.pos == 0);
    }

    public static void main(String[] args) {
        for (String name : new String[]{"work.bin", "WORK.BIN", "copy (1).RIF", CONTENT + ".rif"})
            check(LinkedLicenseReview.candidateName(name));
        for (String name : new String[]{null, "", ".rif", "../copy.rif", "x\\copy.rif", "copy.rif.zip",
                "work.bin.bak", "work.bin\n", "a".repeat(252) + ".rif"})
            check(!LinkedLicenseReview.candidateName(name));
        check(LinkedLicenseReview.validBase(BASE, TITLE, VERSION));
        var plain = sfo(TITLE, VERSION, "gd", null);
        check(LinkedLicenseReview.validBase(plain, TITLE, VERSION));
        var unopened = new Identifier(CONTENT);
        check(LinkedLicenseReview.inspect(plain, TITLE, VERSION, 512, unopened) == INVALID_SOURCE && unopened.pos == 0);
        rejectSource(null);
        rejectSource(Arrays.copyOf(BASE, 19));
        rejectSource(Arrays.copyOf(BASE, BASE.length - 5));
        rejectSource(Arrays.copyOf(BASE, 65537));
        rejectSource(sfo("PCSE99998", VERSION, "gd", CONTENT));
        rejectSource(sfo(TITLE, "01.01", "gd", CONTENT));
        rejectSource(sfo(TITLE, VERSION, "gp", CONTENT));
        rejectSource(sfo(TITLE, VERSION, "ac", CONTENT));
        rejectSource(sfo(TITLE, VERSION, "", CONTENT));
        rejectSource(sfo(TITLE, VERSION, "gd", ""));
        rejectSource(sfo(TITLE, VERSION, "gd", CONTENT.replace(TITLE, "PCSE99998")));
        rejectSource(sfo(TITLE, VERSION, "gd", CONTENT + "\0hidden"));
        rejectSource(sfo(TITLE, VERSION, "gd", CONTENT.substring(1)));
        for (int offset : new int[]{0, 8, 12, 16, 20, 24, 28, 32, 84, 88, 92, 96}) {
            byte[] bad = BASE.clone();
            ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, Integer.MAX_VALUE);
            rejectSource(bad);
        }
        byte[] duplicate = BASE.clone();
        ByteBuffer.wrap(duplicate).order(ByteOrder.LITTLE_ENDIAN).putShort(36, (short) 0);
        rejectSource(duplicate);
        for (long size : new long[]{512, 1024}) {
            var in = new Identifier(CONTENT);
            check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, size, in) == MATCH && in.pos == 64);
        }
        for (long size : new long[]{0, 1, 511, 513, 1023, 1025, 8193, Long.MAX_VALUE}) {
            check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, size, unopened) == MALFORMED && unopened.pos == 0);
        }
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, -1, unopened) == UNREADABLE && unopened.pos == 0);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512, null) == UNREADABLE);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512,
                new Identifier(CONTENT.replace(TITLE, "PCSE99998"))) == WRONG_TITLE);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512,
                new Identifier(CONTENT.replace("UP0000", "UP0001"))) == WRONG_EDITION);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512,
                new Identifier(CONTENT.replace("BASE", "DLC0"))) == WRONG_EDITION);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512, new Identifier(CONTENT, 47)) == MALFORMED);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512, new Identifier("")) == MALFORMED);
        check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512, new Identifier("bad\0" + CONTENT)) == MALFORMED);
        for (boolean denied : new boolean[]{true, false}) {
            InputStream fault = new InputStream() {
                @Override public int read() throws IOException {
                    if (denied) throw new SecurityException("content://private/" + CONTENT);
                    throw new IOException("content://private/" + CONTENT);
                }
            };
            check(LinkedLicenseReview.inspect(BASE, TITLE, VERSION, 512, fault) == UNREADABLE);
        }
        for (var result : LinkedLicenseReview.Result.values()) {
            String text = result.detail() + result;
            check(!text.contains(TITLE) && !text.contains(CONTENT) && !text.contains("content://"));
        }
        System.out.println("LinkedLicenseReviewTest PASS " + checks + " assertions");
    }
}
