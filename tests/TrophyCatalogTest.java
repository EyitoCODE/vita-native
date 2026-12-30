package dev.vitanative.library;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class TrophyCatalogTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("vn-trophy-catalog-");
        try {
            Path catalog = dir.resolve("catalog");
            Path progress = Files.createDirectory(dir.resolve("active"));
            Path other = Files.createDirectory(dir.resolve("other"));
            String set = "NPWR00042_00";
            Path trp = Files.createDirectories(catalog.resolve(set)).resolve("TROPHY.TRP");
            writeTrp(trp, "<trophyconf><trophy id=\"000\" ttype=\"B\"/><trophy id=\"033\" hidden=\"yes\" ttype=\"G\"/>"
                    + "<trophy id=\"127\" ttype=\"P\"/><trophy id=\"128\"/></trophyconf>",
                    "<trophyconf><trophy id=\"000\"><name>First &amp; Local</name><detail>First step.</detail></trophy>"
                    + "<trophy id=\"033\"><name>Secret title</name><detail>Spoiler.</detail></trophy></trophyconf>");
            byte[] data = new byte[20 + 8 * 128];
            System.arraycopy("NTR1".getBytes(StandardCharsets.US_ASCII), 0, data, 0, 4);
            data[8] = 2;
            data[19] = -128;
            long seconds=1_700_000_000L;
            java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .putLong(20+33*8,Vita3kTrophyMerge.RTC_EPOCH+seconds*1_000_000L);
            Path state = progress.resolve(set + ".dat");
            Files.write(state, data);
            var main = TrophyCatalog.read(catalog, progress);
            check(!main.partial() && main.trophies().size() == 3, "three valid definitions");
            check(main.trophies().get(0).name().equals("First & Local") &&
                    main.trophies().get(0).state() == TrophyCatalog.State.LOCKED, "decoded locked trophy");
            check(main.trophies().get(1).name().equals("Secret title") &&
                    main.trophies().get(1).state() == TrophyCatalog.State.UNLOCKED, "unlocked secret");
            check(main.trophies().get(1).unlockedAtMillis()==1_700_000_000_000L
                    &&main.trophies().get(2).unlockedAtMillis()==null,"RTC date decoded and unknown date retained");
            check(main.trophies().get(2).id() == 127 && main.trophies().get(2).state() == TrophyCatalog.State.UNLOCKED,
                    "high bit flag");
            var isolated = TrophyCatalog.read(catalog, other);
            check(isolated.trophies().get(1).name().equals("Hidden trophy") &&
                    isolated.trophies().get(1).detail().isEmpty() &&
                    isolated.trophies().get(1).state() == TrophyCatalog.State.LOCKED, "profile isolation and no spoiler");
            var hidden = isolated.trophies().get(1);
            check(hidden.concealed() && hidden.icon(false) == null, "no icon before explicit reveal");
            check(hidden.name(true).equals("Secret title") && hidden.detail(true).equals("Spoiler.")
                    && hidden.icon(true) != null && hidden.state() == TrophyCatalog.State.LOCKED,
                    "reveal exact local title, description and icon without earning");
            check(hidden.name().equals("Hidden trophy") && hidden.icon(false) == null
                    && Files.notExists(other.resolve(set + ".dat")), "reveal is not persisted");
            Files.write(state, new byte[]{'N', 'T', 'R', '1'});
            var truncated = TrophyCatalog.read(catalog, progress);
            check(truncated.partial() && truncated.trophies().stream()
                    .allMatch(t -> t.state() == TrophyCatalog.State.UNAVAILABLE), "bad progress is not false locked");
            Files.write(state, data);
            var progressOnly = TrophyCatalog.read(dir.resolve("missing"), progress);
            check(progressOnly.partial() && progressOnly.trophies().size() == 2 &&
                    progressOnly.trophies().stream().allMatch(t -> t.state() == TrophyCatalog.State.UNLOCKED),
                    "no fake locks from missing catalog");
            writeTrp(trp, "<!DOCTYPE trophyconf><trophyconf/>", "<trophyconf/>");
            check(TrophyCatalog.read(catalog, other).partial(), "reject trophy DTDs");
            check(TrophyCatalog.read(dir.resolve("missing"), other).trophies().isEmpty(), "empty title");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) Files.delete(path);
            }
        }
    }

    private static void writeTrp(Path p, String config, String text) throws Exception {
        String[] names = {"TROPCONF.SFM", "TROP_01.SFM", "TROP033.PNG"};
        byte[][] content = {config.getBytes(StandardCharsets.UTF_8), text.getBytes(StandardCharsets.UTF_8),
                java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aYuoAAAAASUVORK5CYII=")};
        try (var out = new RandomAccessFile(p.toFile(), "rw")) {
            out.setLength(0);
            out.writeInt(0xdca24d00);
            out.seek(16);
            out.writeInt(names.length);
            out.writeInt(64);
            int offset = 64 + names.length * 64;
            for (int i = 0; i < names.length; i++) {
                byte[] raw = content[i];
                out.seek(64L + 64 * i);
                out.write(names[i].getBytes(StandardCharsets.US_ASCII));
                out.seek(96L + 64 * i);
                out.writeLong(offset);
                out.writeLong(raw.length);
                out.seek(offset);
                out.write(raw);
                offset += raw.length;
            }
        }
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
