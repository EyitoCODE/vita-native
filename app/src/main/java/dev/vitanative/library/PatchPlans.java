package dev.vitanative.library;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates data-only bundles and checks a build plan without modifying the game or creating a patched ELF. */
final class PatchPlans {
    static final int MAX_PACK = 4 * 1024 * 1024, MAX_PACKS = 8, MAX_SELECTED = 32;
    private static final int MAX_PAYLOAD = 128 * 1024, MAX_ELF = 128 * 1024 * 1024;
    private static final Pattern HEX = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9.-]{0,59}");
    static final Pattern TITLE = Pattern.compile("[A-Z]{4}[0-9]{5}");
    private static final Pattern VERSION = Pattern.compile("[0-9]{2}\\.[0-9]{2}");

    record Target(String title, String version, String appVersion, String source) {}
    record Edit(int offset, byte[] before, byte[] after) { int end() { return offset + before.length; } }
    record Entry(String id, String name, Target target, String payload, String output, List<Edit> edits) {}
    record Pack(String id, String name, List<Entry> entries) {}
    record Choice(Pack pack, Entry entry) { String key() { return pack.id() + ":" + entry.id(); } }
    record Plan(Target target, List<Choice> entries, String output) {}

    static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(Character.forDigit((b >>> 4) & 15, 16))
                .append(Character.forDigit(b & 15, 16));
        return result.toString();
    }

    static String digest(byte[] bytes) { return hex(sha().digest(bytes)); }

    private static IOException invalid(String message) { return new IOException(message); }

    private static Map<?, ?> fields(Object candidate, String keys) throws IOException {
        if (!(candidate instanceof Map<?, ?> map) || !map.keySet().equals(Set.of(keys.split(" ")))) {
            throw invalid("Unexpected fields in Vita Native patch document.");
        }
        return map;
    }

    private static List<?> array(Object candidate, int min, int max) throws IOException {
        if (!(candidate instanceof List<?> list) || list.size() < min || list.size() > max) {
            throw invalid("Invalid number of entries in Vita Native patch document.");
        }
        return list;
    }

    private static String matched(Object candidate, Pattern pattern) throws IOException {
        if (!(candidate instanceof String value) || !pattern.matcher(value).matches()) {
            throw invalid("Invalid patch identifier, revision, or checksum.");
        }
        return value;
    }

    private static String label(Object candidate) throws IOException {
        if (!(candidate instanceof String value) || value.isBlank() || value.length() > 240
                || value.codePoints().anyMatch(c -> Character.isISOControl(c)
                    || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE
                    || "|<>`[]!&".indexOf(c) >= 0)) {
            throw invalid("Invalid patch display name.");
        }
        return value;
    }

    private static byte[] bytes(Object candidate) throws IOException {
        if (!(candidate instanceof String value) || !value.matches("(?:[a-f0-9]{2}){1,64}")) {
            throw invalid("Invalid patch edit bytes.");
        }
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) result[i] = (byte)Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return result;
    }

    private static Entry bundle(String name, Object envelope) throws IOException {
        Map<?, ?> map = fields(envelope, "bundle target payload_sha256 payload_base64");
        if (!Integer.valueOf(1).equals(map.get("bundle"))) throw invalid("Unsupported patch bundle version.");
        String digest = matched(map.get("payload_sha256"), HEX);
        if (!(map.get("payload_base64") instanceof String encoded)
                || encoded.length() > (MAX_PAYLOAD + 2) / 3 * 4) throw invalid("Patch payload is too large.");
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(raw).equals(encoded)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException malformed) { throw invalid("Invalid patch bundle encoding."); }
        if (raw.length > MAX_PAYLOAD || !digest(raw).equals(digest)) throw invalid("Patch checksum does not match.");
        Map<?, ?> build = fields(map.get("target"), "title_id version app_version region");
        label(build.get("region"));
        Map<?, ?> data = fields(PatchJson.parse(raw), "format id source_sha256 output_sha256 edits");
        if (!Integer.valueOf(1).equals(data.get("format"))) throw invalid("Unsupported patch format.");
        String id = matched(data.get("id"), ID);
        Target target = new Target(matched(build.get("title_id"), TITLE), matched(build.get("version"), VERSION),
                matched(build.get("app_version"), VERSION), matched(data.get("source_sha256"), HEX));
        var edits = new ArrayList<Edit>();
        int end = 0;
        for (Object rawEdit : array(data.get("edits"), 1, 65536)) {
            List<?> fields = array(rawEdit, 3, 3);
            byte[] before = bytes(fields.get(1)), after = bytes(fields.get(2));
            if (!(fields.get(0) instanceof Integer offset) || offset < end || offset > MAX_ELF - before.length
                    || before.length != after.length || Arrays.equals(before, after)) {
                throw invalid("Patch contains overlapping or invalid edit ranges.");
            }
            Edit edit = new Edit(offset, before, after);
            edits.add(edit);
            end = edit.end();
        }
        return new Entry(id, name == null ? id : name, target, digest, matched(data.get("output_sha256"), HEX),
                List.copyOf(edits));
    }

    static Pack decode(byte[] encoded) throws IOException {
        if (encoded.length == 0 || encoded.length > MAX_PACK) throw invalid("Patch file is too large or empty.");
        Object document = PatchJson.parse(encoded);
        if (document instanceof Map<?, ?> map && map.containsKey("bundle")) {
            if (encoded.length > 192 * 1024) throw invalid("Single patch bundle is too large.");
            return new Pack(digest(encoded), "Single patch", List.of(bundle(null, document)));
        }
        Map<?, ?> map = fields(document, "pack name entries");
        if (!Integer.valueOf(1).equals(map.get("pack"))) throw invalid("Unsupported patch pack version.");
        var entries = new ArrayList<Entry>();
        var ids = new HashSet<String>();
        for (Object item : array(map.get("entries"), 1, 16)) {
            Map<?, ?> entry = fields(item, "name patch");
            Entry decoded = bundle(label(entry.get("name")), entry.get("patch"));
            if (!ids.add(decoded.id()) || !entries.isEmpty() && !entries.get(0).target().equals(decoded.target())) {
                throw invalid("Entries in a pack must have unique IDs and one exact target.");
            }
            entries.add(decoded);
        }
        return new Pack(digest(encoded), label(map.get("name")), List.copyOf(entries));
    }

    static List<Choice> choices(List<Pack> packs) {
        var result = new ArrayList<Choice>();
        for (Pack pack : packs) for (Entry entry : pack.entries()) result.add(new Choice(pack, entry));
        return List.copyOf(result);
    }

    static List<Choice> selected(List<Pack> packs, Set<String> keys) throws IOException {
        if (keys.size() > MAX_SELECTED) throw invalid("Select no more than 32 entries.");
        var result = new ArrayList<Choice>();
        for (Choice choice : choices(packs)) if (keys.contains(choice.key())) result.add(choice);
        if (result.size() != keys.size()) throw invalid("A selected patch file is missing or changed.");
        checkedEdits(result);
        return List.copyOf(result);
    }

    private static List<Edit> checkedEdits(List<Choice> choices) throws IOException {
        var edits = new ArrayList<Edit>();
        if (choices.isEmpty()) return edits;
        Target target = choices.get(0).entry().target();
        var seen = new HashSet<String>();
        for (Choice choice : choices) {
            Entry entry = choice.entry();
            if (!entry.target().equals(target)) throw invalid("All selections must target the same title and exact executable.");
            if (!seen.add(entry.id())) throw invalid("The same patch ID is selected in more than one file.");
            edits.addAll(entry.edits());
        }
        edits.sort(Comparator.comparingInt(Edit::offset));
        int end = 0;
        for (Edit edit : edits) {
            if (edit.offset() < end) throw invalid("Selected patches overlap. No combination was accepted.");
            end = edit.end();
        }
        return edits;
    }

    static Plan verify(List<Choice> choices, String title, String version, String appVersion, Path elf) throws IOException {
        try { return verify(choices, title, version, appVersion, elf, () -> {}); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Patch plan verification was interrupted.", interrupted);
        }
    }

    static Plan verify(List<Choice> choices, String title, String version, String appVersion, Path elf,
                       PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        if (choices.isEmpty() || choices.size() > MAX_SELECTED) throw invalid("Select at least one patch to verify.");
        Target target = choices.get(0).entry().target();
        List<Edit> combined = checkedEdits(choices);
        if (!target.title().equals(title) || !target.version().equals(version) || !target.appVersion().equals(appVersion)) {
            throw invalid("The selected patches do not match this title and revision.");
        }
        if (!Files.isRegularFile(elf) || Files.isSymbolicLink(elf)) throw invalid("A verified stock executable is required.");
        try (var file = new RandomAccessFile(elf.toFile(), "r")) {
            long length = file.length();
            if (length < 52 || length > MAX_ELF) throw invalid("Stock executable size is outside patch limits.");
            // Individual expected outputs, composition and boundary checks each read the stock file.
            if (length * (choices.size() + 3L) > 512L * 1024 * 1024) {
                throw invalid("This verification is too large for Android. Select fewer entries.");
            }
            if (!virtualDigest(file, length, List.of(), checkpoint).equals(target.source())) throw invalid("Stock executable checksum does not match.");
            for (Choice choice : choices) {
                Entry entry = choice.entry();
                if (!virtualDigest(file, length, entry.edits(), checkpoint).equals(entry.output())) {
                    throw invalid("A selected patch's expected output checksum does not match.");
                }
            }
            String output = virtualDigest(file, length, combined, checkpoint);
            if (!virtualDigest(file, length, List.of(), checkpoint).equals(target.source())) throw invalid("Stock executable changed during verification.");
            return new Plan(target, List.copyOf(choices), output);
        }
    }

    static String selectionKey(List<Choice> choices) throws IOException {
        checkedEdits(choices);
        var digest = sha();
        var keys = new java.util.TreeSet<String>();
        for (Choice choice : choices) {
            if (!keys.add(choice.key())) throw invalid("A patch entry was selected twice.");
        }
        for (String key : keys) {
            digest.update(key.getBytes(StandardCharsets.US_ASCII));
            digest.update((byte) 0);
        }
        return hex(digest.digest());
    }

    /** Read original once to create scratch output; both streamed digests must match the verified plan. */
    static void materialize(Plan plan, Path original, Path edited, PatchArtifacts.Checkpoint checkpoint)
            throws IOException, InterruptedException {
        List<Edit> edits = checkedEdits(plan.entries());
        MessageDigest source = sha(), output = sha();
        boolean own = false;
        try (var input = Files.newInputStream(original, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            try (var target = Files.newOutputStream(edited, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                own = true;
                byte[] buffer = new byte[64 * 1024];
                int cursor = 0;
                for (Edit edit : edits) {
                    while (cursor < edit.offset()) {
                        checkpoint.check();
                        int count = input.read(buffer, 0, Math.min(edit.offset() - cursor, buffer.length));
                        if (count < 0) throw invalid("Stock executable changed while staging the selected plan.");
                        source.update(buffer, 0, count);
                        output.update(buffer, 0, count);
                        target.write(buffer, 0, count);
                        cursor += count;
                    }
                    byte[] before = new byte[edit.before().length];
                    int read = 0;
                    while (read < before.length) {
                        int count = input.read(before, read, before.length - read);
                        if (count < 0) throw invalid("Stock patch bytes changed while staging.");
                        read += count;
                    }
                    if (!Arrays.equals(before, edit.before())) throw invalid("Stock patch bytes changed while staging.");
                    source.update(before);
                    output.update(edit.after());
                    target.write(edit.after());
                    cursor += before.length;
                }
                for (int count; (count = input.read(buffer)) >= 0;) {
                    checkpoint.check();
                    if (count > MAX_ELF - cursor) throw invalid("Stock executable grew while staging.");
                    cursor += count;
                    source.update(buffer, 0, count);
                    output.update(buffer, 0, count);
                    target.write(buffer, 0, count);
                }
                if (!hex(source.digest()).equals(plan.target().source()) || !hex(output.digest()).equals(plan.output())) {
                    throw invalid("Patch plan materialization did not match the expected checksums.");
                }
            }
        } catch (IOException | InterruptedException | RuntimeException error) {
            if (own) try { Files.deleteIfExists(edited); }
            catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    private static String virtualDigest(RandomAccessFile file, long length, List<Edit> edits,
                                        PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        file.seek(0);
        byte[] header = new byte[52];
        file.readFully(header);
        for (Edit edit : edits) {
            for (int i = edit.offset(); i < Math.min(edit.end(), header.length); i++) header[i] = edit.after()[i - edit.offset()];
        }
        if (!(header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                && header[4] == 1 && header[5] == 1 && header[6] == 1 && header[18] == 40 && header[19] == 0)) {
            throw invalid("Patch requires a valid decrypted ARM ELF.");
        }
        file.seek(0);
        byte[] buffer = new byte[65536];
        MessageDigest digest = sha();
        for (Edit edit : edits) {
            if (edit.end() > length) throw invalid("Patch edit is outside the stock executable.");
            hashSpan(file, digest, buffer, edit.offset(), checkpoint);
            byte[] original = new byte[edit.before().length];
            file.readFully(original);
            if (!Arrays.equals(original, edit.before())) throw invalid("Patch edit does not match the stock executable.");
            digest.update(edit.after());
        }
        hashSpan(file, digest, buffer, length, checkpoint);
        return hex(digest.digest());
    }

    private static void hashSpan(RandomAccessFile file, MessageDigest digest, byte[] buffer, long end,
                                 PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        long left = end - file.getFilePointer();
        while (left > 0) {
            checkpoint.check();
            int length = (int)Math.min(left, buffer.length);
            file.readFully(buffer, 0, length);
            digest.update(buffer, 0, length);
            left -= length;
        }
    }
}
