package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** No firmware assets are required for the rejection checks or stored in the test tree. */
public final class FirmwareArchiveTest {
    public static void main(String[] args) throws IOException {
        require(args.length == 0 || args.length == 2, "Pass both local firmware fixtures, or neither");
        if (args.length == 2) {
            roundTrip(java.nio.file.Paths.get(args[0]), 4);
            roundTrip(java.nio.file.Paths.get(args[1]), 7);
            System.out.println("Local four- and seven-module firmware round trips passed.");
        }

        rejected(zip(Map.of("firmware.pup", new byte[0])), "PUP");
        rejected(zip(Map.of("notes.txt", new byte[0])), null);
        rejected(zip(Map.of("libc.suprx.elf", new byte[2 * 1024 * 1024 + 1])),
                "Unsupported firmware module libc.suprx.elf");
        firmwareToolArchive();
        System.out.println("Firmware archive rejection checks passed.");
    }

    private static String digest(byte[] bytes) {
        try { return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1,
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static Map<String,byte[]> tools() {
        var entries = new LinkedHashMap<String,byte[]>();
        for(String name:FirmwareToolArchive.REQUIRED) entries.put(name, new byte[]{7});
        entries.put("extractor-end.txt",new byte[]{'1'});
        entries.put("python/lib/sample.py",new byte[]{8,9});
        return entries;
    }

    private static void rejectedTools(Path box, byte[] bytes, String expected) throws IOException {
        Path work = Files.createTempDirectory(box,"rejected-");
        try { FirmwareToolArchive.extract(new ByteArrayInputStream(bytes),expected,work); }
        catch(IOException rejected) {
            try(var paths = Files.list(work)) { require(paths.findAny().isEmpty(),"Rejected toolkit left extracted tools"); }
            return;
        }
        throw new AssertionError("Invalid firmware toolkit accepted");
    }

    private static void firmwareToolArchive() throws IOException {
        require(FirmwareToolArchive.versionMarker(new ByteArrayInputStream("3.74\n".getBytes())),"exact marker");
        require(!FirmwareToolArchive.versionMarker(new ByteArrayInputStream("3.74".getBytes())),"missing newline");
        require(!FirmwareToolArchive.versionMarker(new ByteArrayInputStream("3.74\nx".getBytes())),"extra marker data");
        String hex = "a".repeat(64);
        require(FirmwareToolArchive.digestMarker(new ByteArrayInputStream((hex+"\n").getBytes())).equals(hex),"exact digest marker");
        try { FirmwareToolArchive.digestMarker(new ByteArrayInputStream((hex.toUpperCase(java.util.Locale.ROOT)+"\n").getBytes()));
            throw new AssertionError("noncanonical digest accepted"); } catch(IOException expected) {}
        Path box = Files.createTempDirectory("firmware-tool-fixture-");
        try {
            var known = tools(); byte[] good = zip(known);
            Path work = Files.createDirectory(box.resolve("accepted"));
            FirmwareToolArchive.extract(new ByteArrayInputStream(good),digest(good),work);
            require(Arrays.equals(Files.readAllBytes(work.resolve("extract_firmware.sh")),new byte[]{7}),"script exact bytes");
            require(Arrays.equals(Files.readAllBytes(work.resolve("python/lib/sample.py")),new byte[]{8,9}),"runtime exact bytes");
            require(!Files.exists(work.resolve("extractor-end.txt")) && !Files.exists(work.resolve("pycryptodome-license.txt"))
                    && !Files.exists(work.resolve(".firmware-extractor-verified.zip")),"no boundary/notice/copy in executable scratch");
            rejectedTools(box,good,"b".repeat(64));
            for(String forbidden:java.util.List.of("../escape.py","python/lib/../../escape.py","/escape.py","python/lib\\wrong.py",
                    "nativ/decrypt/vitadecrypt/pkg.py","nativ/decrypt/vitadecrypt/pfs.py","nativ/decrypt/vitadecrypt/rif.py",
                    "prepare_game.py","python/lib/pfs.py","python/lib/firmware.pup","python/lib/work.bin",
                    "python/lib/secret.key","python/lib/unexpected.zip","bindings/Crypto/../payload.py","python/lib/savedata/game.py",
                    "other/tool.py","python/lib/explicit-directory/","python/lib/SAMPLE.py","python/lib/conflict/child.py")) {
                var invalid = tools(); invalid.put(forbidden,new byte[]{2});
                if (forbidden.contains("conflict/")) invalid.put("python/lib/conflict",new byte[]{3});
                byte[] bad=zip(invalid);rejectedTools(box,bad,digest(bad));
            }
            var empty=tools();empty.put("extract_firmware.sh",new byte[0]);byte[] bad=zip(empty);rejectedTools(box,bad,digest(bad));
            var missing=tools();missing.remove("extract_firmware.sh");bad=zip(missing);rejectedTools(box,bad,digest(bad));
            var badMarker=tools();badMarker.put("extractor-end.txt",new byte[]{'1','\n'});bad=zip(badMarker);rejectedTools(box,bad,digest(bad));
            // Create actual duplicate local+central names with equal-length text substitutions.
            var duplicates=tools();duplicates.put("python/lib/unique-a.py",new byte[]{1});duplicates.put("python/lib/unique-b.py",new byte[]{2});
            bad=zip(duplicates);byte[] target="python/lib/unique-b.py".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            int changed=0;for(int i=0;i<=bad.length-target.length;i++){
                boolean match=true;for(int j=0;j<target.length;j++)if(bad[i+j]!=target[j]){match=false;break;}
                if(match){bad[i+target.length-4]='a';changed++;i+=target.length-1;}
            }
            require(changed==2,"duplicate ZIP fixture changed both names");rejectedTools(box,bad,digest(bad));
            // Corrupt an entry's central CRC without altering its file data; even a
            // digest-consistent malformed ZIP must reject before writing tools.
            bad=good.clone();boolean crcChanged=false;
            for(int i=0;i+46<=bad.length;i++)if(bad[i]==0x50&&bad[i+1]==0x4b&&bad[i+2]==1&&bad[i+3]==2){bad[i+16]^=1;crcChanged=true;break;}
            require(crcChanged,"CRC fixture");rejectedTools(box,bad,digest(bad));
            Path occupied=Files.createDirectory(box.resolve("occupied"));Path existing=Files.createDirectory(occupied.resolve("python"));
            Files.writeString(existing.resolve("sentinel"),"keep");
            try { FirmwareToolArchive.extract(new ByteArrayInputStream(good),digest(good),occupied);throw new AssertionError("occupied staging accepted"); }
            catch(IOException expected){require(Files.readString(existing.resolve("sentinel")).equals("keep"),"occupied directory kept");}
        } finally { try(var paths=Files.walk(box)){for(Path path:paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(path);} }
        System.out.println("Firmware-only companion exact digest/schema, duplicate, traversal, prohibited payload, CRC and occupied staging checks passed (synthetic tool bytes only).");
    }

    private static void roundTrip(Path path, int count) throws IOException {
        var source = Files.readAllBytes(path);
        var expected = files(source);
        require(expected.size() == count, "Wrong local fixture shape");
        var archive = FirmwareArchive.readZip(new ByteArrayInputStream(source));
        var written = new ByteArrayOutputStream();
        archive.writeZip(written);
        byte[] exported = written.toByteArray();
        var reread = FirmwareArchive.readZip(new ByteArrayInputStream(exported));
        var restored = new ByteArrayOutputStream();
        reread.writeZip(restored);
        var actual = files(restored.toByteArray());
        require(actual.keySet().equals(expected.keySet()), "Round trip changed the file list");
        expected.forEach((name, bytes) -> require(Arrays.equals(bytes, actual.get(name)),
                "Round trip changed " + name));

        if (count == 7) {
            var bad = new LinkedHashMap<>(expected);
            var modified = bad.get("libpvf.suprx.elf").clone();
            modified[0] ^= 1;
            bad.put("libpvf.suprx.elf", modified);
            rejected(zip(bad), "Unsupported firmware module libpvf.suprx.elf");
            bad = new LinkedHashMap<>(expected);
            bad.put("notes.txt", new byte[0]);
            rejected(zip(bad), null);
        }
    }

    private static Map<String, byte[]> files(byte[] bytes) throws IOException {
        var result = new LinkedHashMap<String, byte[]>();
        try (var stream = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                require(result.put(entry.getName(), StreamReads.read(stream, 2 * 1024 * 1024 + 1)) == null,
                        "Duplicate fixture name");
            }
        }
        return result;
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                stream.putNextEntry(new ZipEntry(file.getKey()));
                stream.write(file.getValue());
                stream.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void rejected(byte[] bytes, String expected) throws IOException {
        try {
            FirmwareArchive.readZip(new ByteArrayInputStream(bytes));
        } catch (IOException error) {
            require(expected == null || error.getMessage().contains(expected),
                    "Unexpected rejection: " + error.getMessage());
            return;
        }
        throw new AssertionError("Invalid archive was accepted");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
