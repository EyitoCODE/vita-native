package dev.vitanative.library;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Read-only browser for local, already-readable trophy definitions and native unlock flags. */
final class TrophyCatalog {
    private static final int IDS = 128;
    private static final int MAX_SETS = 32;
    private static final int XML_LIMIT = 1024 * 1024;
    private static final String SET = "[A-Za-z0-9]{9}_[0-9]{2}";
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;

    enum State {
        LOCKED("Locked"), UNLOCKED("Unlocked"), UNAVAILABLE("Status unavailable");
        final String label;
        State(String label) { this.label = label; }
    }

    record Trophy(String set, int id, String title, String grade, String description, State state,
            boolean hidden, IconSource artwork, Long unlockedAtMillis) {
        boolean concealed() { return hidden && state != State.UNLOCKED; }
        String name() { return name(false); }
        String name(boolean reveal) { return concealed() && !reveal ? "Hidden trophy" : title; }
        String detail() { return detail(false); }
        String detail(boolean reveal) { return concealed() && !reveal ? "" : description; }
        byte[] icon(boolean reveal) {
            if (concealed() && !reveal || artwork == null) return null;
            return artwork.bytes();
        }
    }
    private record IconSource(Path path, long offset, int length) {
        byte[] bytes() {
            if (!Files.isRegularFile(path, NO_LINKS)) return null;
            try (var file = new RandomAccessFile(path.toFile(), "r")) {
                if (offset > file.length() - length) return null;
                file.seek(offset);
                byte[] data = new byte[length];
                file.readFully(data);
                // Local TRP icons are PNGs; reject other bytes before reaching the Android decoder.
                if (data.length < 8 || data[0] != (byte) 137 || data[1] != 'P' || data[2] != 'N'
                        || data[3] != 'G' || data[4] != 13 || data[5] != 10 || data[6] != 26 || data[7] != 10)
                    return null;
                return data;
            } catch (IOException | SecurityException unavailable) {
                return null;
            }
        }
    }
    record View(List<Trophy> trophies, boolean partial) {}
    private record Definition(boolean hidden, String grade) {}
    private record Text(String name, String detail) {}
    private record Bits(BitSet flags, boolean readable, long[] ticks) {}
    private record Entry(long offset, int length) {}

    private TrophyCatalog() {}

    static View read(Path catalog, Path progress) {
        TreeSet<String> sets = new TreeSet<>();
        boolean partial = !collect(catalog, false, sets);
        boolean progressAccessible = collect(progress, true, sets);
        partial |= !progressAccessible;
        List<Trophy> result = new ArrayList<>();
        for (String set : sets) {
            Bits bits = progressAccessible ? readBits(progress.resolve(set + ".dat")) : new Bits(new BitSet(IDS), false,new long[IDS]);
            if (!bits.readable()) partial = true;
            Map<Integer, Definition> definitions = new TreeMap<>();
            Map<Integer, Text> names = new TreeMap<>();
            Map<Integer, IconSource> icons = new TreeMap<>();
            try {
                Path directory = catalog.resolve(set);
                if (Files.isDirectory(catalog, NO_LINKS) && Files.isDirectory(directory, NO_LINKS))
                    readSet(directory.resolve("TROPHY.TRP"), definitions, names, icons, false);
            } catch (IOException | SecurityException failure) {
                partial = true;
            }
            if (definitions.isEmpty()) partial = true;
            TreeSet<Integer> all = new TreeSet<>(definitions.keySet());
            for (int id = bits.flags().nextSetBit(0); id >= 0; id = bits.flags().nextSetBit(id + 1)) all.add(id);
            for (int id : all) {
                Definition def = definitions.get(id);
                State state = !bits.readable() ? State.UNAVAILABLE
                        : bits.flags().get(id) ? State.UNLOCKED : State.LOCKED;
                boolean secret = def != null && def.hidden() && state != State.UNLOCKED;
                Text label = names.get(id);
                String name = label == null || label.name().isBlank()
                        ? "Trophy #" + id : label.name();
                String grade = def == null ? "" : def.grade();
                String detail = label == null ? "" : label.detail();
                Long date=state==State.UNLOCKED?unlockDate(bits.ticks()[id]):null;
                result.add(new Trophy(set,id,name,grade,detail,state,secret,icons.get(id),date));
            }
        }
        return new View(List.copyOf(result), partial);
    }

    static Map<Integer, Vita3kTrophyMerge.Definition> importDefinitions(Path catalog, String set) throws IOException {
        if (!set.matches(SET) || !Files.isDirectory(catalog, NO_LINKS) ||
                !Files.isDirectory(catalog.resolve(set), NO_LINKS)) throw new IOException("The installed trophy set is unavailable.");
        return importDefinitionsFile(catalog.resolve(set).resolve("TROPHY.TRP"));
    }

    static Map<Integer, Vita3kTrophyMerge.Definition> importDefinitionsFile(Path trp) throws IOException {
        Map<Integer, Definition> definitions = new TreeMap<>();
        readSet(trp, definitions, new TreeMap<>(), new TreeMap<>(), true);
        Map<Integer, Vita3kTrophyMerge.Definition> match = new TreeMap<>();
        for (var entry : definitions.entrySet()) {
            int grade = switch (entry.getValue().grade()) {
                case "Platinum" -> 1; case "Gold" -> 2; case "Silver" -> 3; case "Bronze" -> 4;
                default -> throw new IOException("The installed trophy set has an unrecognized grade.");
            };
            match.put(entry.getKey(), new Vita3kTrophyMerge.Definition(grade, entry.getValue().hidden()));
        }
        if (match.isEmpty()) throw new IOException("The installed trophy set is unavailable.");
        return Map.copyOf(match);
    }
    private static boolean collect(Path root, boolean progress, TreeSet<String> sets) {
        if (Files.notExists(root, NO_LINKS)) return true;
        if (!Files.isDirectory(root, NO_LINKS)) return false;
        try (var entries = Files.newDirectoryStream(root)) {
            int seen = 0;
            for (Path file : entries) {
                if (++seen > 512) return false;
                String name = file.getFileName().toString();
                String set = progress && name.endsWith(".dat") ? name.substring(0, name.length() - 4) : name;
                if (!set.matches(SET) || (progress ? !name.endsWith(".dat") : !Files.isDirectory(file, NO_LINKS))) continue;
                if (sets.size() == MAX_SETS && !sets.contains(set)) return false;
                sets.add(set);
            }
            return true;
        } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException unavailable) {
            return false;
        }
    }

    private static Bits readBits(Path data) {
        BitSet flags = new BitSet(IDS);
        if (Files.notExists(data, NO_LINKS)) return new Bits(flags, true,new long[IDS]);
        if (!Files.isRegularFile(data, NO_LINKS)) return new Bits(flags, false,new long[IDS]);
        try (var input = Files.newInputStream(data, NO_LINKS)) {
            // The native file includes 128 eight-byte timestamps after its 16 little-endian flag bytes.
            byte[] bytes = StreamReads.read(input, 20 + 8 * IDS + 1);
            if (bytes.length != 20 + 8 * IDS || bytes[0] != 'N' || bytes[1] != 'T'
                    || bytes[2] != 'R' || bytes[3] != '1') return new Bits(flags, false,new long[IDS]);
            for (int id = 0; id < IDS; id++) if ((bytes[4 + id / 8] & (1 << (id % 8))) != 0) flags.set(id);
            long[] ticks=new long[IDS];
            var values=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for(int id=0;id<IDS;id++)ticks[id]=values.getLong(20+8*id);
            return new Bits(flags,true,ticks);
        } catch (IOException | SecurityException unavailable) {
            return new Bits(flags, false,new long[IDS]);
        }
    }

    private static Long unlockDate(long ticks){
        long earliest=Vita3kTrophyMerge.RTC_EPOCH+Vita3kTrophyMerge.MIN_SECONDS*1_000_000L;
        long latest=Vita3kTrophyMerge.RTC_EPOCH+System.currentTimeMillis()*1000L+999;
        return ticks>=earliest&&ticks<=latest?(ticks-Vita3kTrophyMerge.RTC_EPOCH)/1000L:null;
    }

    private static void readSet(Path path, Map<Integer, Definition> definitions,
            Map<Integer, Text> names, Map<Integer, IconSource> icons, boolean strict) throws IOException {
        if (!Files.isRegularFile(path, NO_LINKS)) return;
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            if (file.length() < 64 || file.readInt() != 0xdca24d00) throw new IOException("Invalid trophy archive");
            file.seek(16);
            int count = file.readInt(), stride = file.readInt();
            long tableEnd = 64L + (long) count * stride;
            if (count < 1 || count > 4096 || stride < 52 || tableEnd > file.length())
                throw new IOException("Invalid trophy entry table");
            Map<String, Entry> wanted = new TreeMap<>();
            byte[] field = new byte[32];
            boolean configSeen = false;
            for (int slot = 0; slot < count; slot++) {
                file.seek(64L + (long) slot * stride);
                file.readFully(field);
                int end = 0;
                while (end < field.length && field[end] != 0) end++;
                String name = new String(field, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
                boolean icon = name.matches("TROP[0-9]{3}\\.PNG");
                if (!icon && !List.of("TROPCONF.SFM", "TROP_01.SFM", "TROP.SFM").contains(name)) continue;
                if (strict && "TROPCONF.SFM".equals(name)) {
                    if (configSeen) throw new IOException("Ambiguous trophy definitions");
                    configSeen = true;
                }
                long offset = file.readLong(), length = file.readLong();
                if (offset < tableEnd || length < 1 || length > (icon ? 256 * 1024 : XML_LIMIT) || offset > file.length() - length)
                    continue;
                if (icon) {
                    int id = Integer.parseInt(name.substring(4, 7));
                    if (id < IDS) icons.putIfAbsent(id, new IconSource(path, offset, (int) length));
                } else {
                    wanted.putIfAbsent(name, new Entry(offset, (int) length));
                }
            }
            Entry config = wanted.get("TROPCONF.SFM");
            if (config == null) return;
            Map<Integer, Definition> parsed = new TreeMap<>();
            parseXml(file, config, new Handler(parsed, null, strict));
            definitions.putAll(parsed);
            for (String locale : List.of("TROP_01.SFM", "TROP.SFM")) {
                Entry entry = wanted.get(locale);
                if (entry == null) continue;
                Map<Integer, Text> translated = new TreeMap<>();
                try {
                    parseXml(file, entry, new Handler(null, translated, false));
                    translated.forEach(names::putIfAbsent);
                } catch (IOException unusableTranslation) {
                    // Keep definitions and try the other text entry; IDs are always displayable.
                }
            }
        }
    }

    private static void parseXml(RandomAccessFile file, Entry entry, Handler handler) throws IOException {
        file.seek(entry.offset());
        byte[] bytes = new byte[entry.length()];
        file.readFully(bytes);
        String xml = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        if (xml.startsWith("\ufeff")) xml = xml.substring(1);
        // Read only inline metadata. No DTDs, external references or network resolution.
        if (xml.contains("<!DOCTYPE")) throw new IOException("Trophy DTD is unsupported");
        try {
            var parser = SAXParserFactory.newInstance().newSAXParser().getXMLReader();
            parser.setEntityResolver((publicId, systemId) -> { throw new SAXException("External trophy reference"); });
            parser.setContentHandler(handler);
            parser.parse(new InputSource(new StringReader(xml)));
        } catch (javax.xml.parsers.ParserConfigurationException | SAXException error) {
            throw new IOException("Trophy definitions unavailable", error);
        }
    }

    private static final class Handler extends DefaultHandler {
        private final Map<Integer, Definition> definitions;
        private final Map<Integer, Text> names;
        private final boolean strict;
        private int id = -1;
        private String field = "", name = "", detail = "";
        private final StringBuilder text = new StringBuilder();

        Handler(Map<Integer, Definition> definitions, Map<Integer, Text> names, boolean strict) {
            this.definitions = definitions;
            this.names = names;
            this.strict = strict;
        }

        @Override public void startElement(String uri, String local, String tag, Attributes attributes) throws SAXException {
            if (tag.equals("trophy")) {
                id = -1;
                field = name = detail = "";
                String raw = attributes.getValue("id");
                if (raw == null || !raw.matches("[0-9]{1,3}")) {
                    if (strict) throw new SAXException("Invalid trophy ID");
                    return;
                }
                int candidate = Integer.parseInt(raw);
                if (candidate >= IDS) {
                    if (strict) throw new SAXException("Invalid trophy ID");
                    return;
                }
                id = candidate;
                if (definitions != null) {
                    String grade = switch (String.valueOf(attributes.getValue("ttype"))) {
                        case "P" -> "Platinum"; case "G" -> "Gold"; case "S" -> "Silver"; case "B" -> "Bronze";
                        default -> "";
                    };
                    String hidden = attributes.getValue("hidden");
                    if (strict && (grade.isEmpty() || definitions.containsKey(id)
                            || hidden != null && !hidden.equals("yes") && !hidden.equals("no")))
                        throw new SAXException("Ambiguous or invalid trophy definition");
                    definitions.putIfAbsent(id, new Definition("yes".equals(hidden), grade));
                }
            } else if (id >= 0 && names != null && (tag.equals("name") || tag.equals("detail"))) {
                field = tag;
                text.setLength(0);
            }
        }

        @Override public void characters(char[] data, int start, int count) {
            if (!field.isEmpty()) text.append(data, start, Math.min(count, 512 - text.length()));
        }

        @Override public void endElement(String uri, String local, String tag) {
            if (tag.equals("trophy")) {
                if (id >= 0 && names != null) names.putIfAbsent(id, new Text(name, detail));
                id = -1;
                field = "";
            } else if (tag.equals(field)) {
                if (tag.equals("name")) name = text.toString().strip();
                else detail = text.toString().strip();
                field = "";
            }
        }
    }
}
