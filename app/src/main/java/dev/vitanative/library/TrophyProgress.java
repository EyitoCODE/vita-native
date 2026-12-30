package dev.vitanative.library;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.TreeSet;

public final class TrophyProgress {
    static String folder(String id) {
        return id != null && id.matches("[0-9a-f-]{36}") ? "trophy-" + id : "trophy-default";
    }

    // Native runtimes predating VITA_TROPHY_FOLDER always open fs/trophy.
    // Switch that private link only after acquiring the game's session lock.
    public static void mount(Context context, String title, String profile) throws IOException {
        if (!HostedBuild.validTitle(title)) throw new IOException("Invalid trophy title.");
        var fs = context.getFilesDir().toPath().resolve("games").resolve(title).resolve("fs");
        var link = fs.resolve("trophy");
        var legacy = fs.resolve("trophy-default");
        if (profile == null) profile = new UserProfiles(context).active().id();
        if(!profile.matches("default|[a-f0-9-]{36}"))throw new IOException("Invalid trophy profile.");
        var destination = fs.resolve(folder(profile));
        if (Files.isDirectory(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(legacy)) throw new IOException("Two default trophy folders exist. Both were preserved.");
            HostedBuild.move(link, legacy);
        }
        if (Files.isSymbolicLink(destination)) throw new IOException("Invalid profile trophy folder.");
        Files.createDirectories(destination);
        if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(destination)) return;
        if (!Files.isSymbolicLink(link) && Files.exists(link)) throw new IOException("Unexpected trophy file.");
        var temp = fs.resolve(".trophy-link");
        if (Files.isSymbolicLink(temp)) Files.delete(temp);
        Files.createSymbolicLink(temp, destination);
        Files.move(temp, link, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static TrophyCatalog.View achievements(Context context, String title, String profile) throws IOException {
        if(!HostedBuild.validTitle(title)||profile==null||!profile.matches("default|[a-f0-9-]{36}"))
            throw new IOException("Invalid trophy title or profile.");
        var fs = context.getFilesDir().toPath().resolve("games").resolve(title).resolve("fs");
        var progress = fs.resolve(folder(profile));
        var legacy = fs.resolve("trophy");
        if ("default".equals(profile) && Files.notExists(progress, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && Files.isDirectory(legacy, java.nio.file.LinkOption.NOFOLLOW_LINKS)) progress = legacy;
        return TrophyCatalog.read(fs.resolve("app0/sce_sys/trophy"), progress);
    }

    // The game's big-endian TRP table points to a small XML definition file.
    // Only read that entry; icons and localized text can be much larger.
    private static int countDefinitions(File trp) {
        try (var file = new java.io.RandomAccessFile(trp, "r")) {
            if (file.readInt() != 0xdca24d00) return 0;
            file.seek(16);
            int entries = file.readInt(), stride = file.readInt();
            if (entries < 1 || entries > 4096 || stride < 52 || 64L + (long) entries * stride > file.length()) return 0;
            byte[] name = new byte[32];
            for (int i = 0; i < entries; i++) {
                file.seek(64L + (long) i * stride);
                file.readFully(name);
                if (!new String(name, java.nio.charset.StandardCharsets.US_ASCII).startsWith("TROPCONF.SFM\0")) continue;
                long offset = file.readLong(), size = file.readLong();
                if (offset < 0 || size <= 0 || size > 1048576 || offset > file.length() - size) return 0;
                byte[] bytes = new byte[(int) size];
                file.seek(offset);
                file.readFully(bytes);
                var xml = android.util.Xml.newPullParser();
                xml.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
                xml.setInput(new java.io.ByteArrayInputStream(bytes), "UTF-8");
                var ids = new java.util.BitSet(128);
                while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (xml.getEventType() == org.xmlpull.v1.XmlPullParser.START_TAG && "trophy".equals(xml.getName())) {
                        int id = Integer.parseInt(xml.getAttributeValue(null, "id"));
                        if (id >= 0 && id < 128) ids.set(id);
                    }
                }
                return ids.cardinality();
            }
        } catch (Exception unavailable) { return 0; }
        return 0;
    }

    static String summary(Context context, String title) throws IOException {
        UserProfiles profiles = new UserProfiles(context);
        File fs = new File(context.getFilesDir(), "games/" + title + "/fs");
        StringBuilder text = new StringBuilder();
        var totals = new java.util.TreeMap<String, Integer>();
        File catalog = new File(fs, "app0/sce_sys/trophy");
        String[] folders = catalog.list();
        if (folders != null) for (String set : folders) {
            if (!set.matches("[A-Za-z0-9]{9}_[0-9]{2}")) continue;
            int total = countDefinitions(new File(new File(catalog, set), "TROPHY.TRP"));
            if (total > 0) totals.put(set, total);
        }
        String active = profiles.active().id();
        for (var profile : profiles.all()) {
            File dir = new File(fs, folder(profile.id()));
            if ("default".equals(profile.id()) && !dir.exists() && !Files.isSymbolicLink(new File(fs, "trophy").toPath()))
                dir = new File(fs, "trophy");
            text.append(profile.name());
            if (profile.id().equals(active)) text.append(" · active");
            text.append('\n');
            var sets = new TreeSet<String>(totals.keySet());
            String[] names = dir.list();
            if (names != null) for (String name : names) {
                if (name.matches("[A-Za-z0-9_-]+\\.(dat|count)")) sets.add(name.substring(0, name.lastIndexOf('.')));
            }
            if (sets.isEmpty()) text.append("No trophy data yet\n");
            for (String set : sets) {
                var data = new File(dir, set + ".dat");
                var count = new File(dir, set + ".count");
                int total = totals.getOrDefault(set, 0);
                if (count.isFile() && count.length() <= 3) {
                    String raw = new String(Files.readAllBytes(count.toPath()), java.nio.charset.StandardCharsets.US_ASCII);
                    if (raw.matches("[0-9]{1,3}")) total = Math.min(128, Integer.parseInt(raw));
                }
                int earned = 0;
                if (data.isFile()) {
                    try (var in = Files.newInputStream(data.toPath())) {
                        byte[] header = StreamReads.read(in, 20);
                        if (header.length != 20 || header[0] != 'N' || header[1] != 'T' || header[2] != 'R' || header[3] != '1') {
                            text.append(set).append(" · Unavailable\n");
                            continue;
                        }
                        for (int i = 4; i < 20; i++) earned += Integer.bitCount(header[i] & 255);
                    }
                }
                text.append(set).append(" · ").append(earned);
                if (total >= earned && total > 0) text.append(" / ").append(total);
                text.append(" unlocked\n");
            }
            text.append('\n');
        }
        return text.append("Offline progress. Earlier unlocks remain with the default profile.").toString();
    }
}
