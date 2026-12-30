package dev.vitanative.library;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.OutputStream;

/** Uses the same bounded ZIP and digest checks in the picker and the build service. */
final class FirmwareArchive {
    private static final int MAX_MODULE_BYTES = 2 * 1024 * 1024;
    private static final Map<String, String> SUPPORTED = Map.of(
            "libc.suprx.elf", "3689dad1a200c53abb5b946dd5007768dfdf20555a05660ce7050553168f1058",
            "libfios2.suprx.elf", "a469bbf1999a647de28dd155cfbfd29b5b0dbbee9992e971ee83f4d5b3f67f7c",
            "libgxm_es4.suprx.elf", "2af77400b18f6b2b29989ad52c9503ef1542cf1e19c977ed2c852faafeabd293",
            "libgpu_es4.suprx.elf", "30ca3f547edfa5e26eb9600c2645fbb922497b1fd48803106554bd74cac11843");
    private static final Map<String, String> OFFICIAL_374 = Map.of(
            "libc.suprx.elf", "55bf89362b8af0b806a43cdfe96b13c6a58fb435eae79e3c2b901700a3413347",
            "libfios2.suprx.elf", "1017ebcbb7b5121dec41f7ce0fbd05c1bd198a38bbbe2cce2ca81313a1a14452");
    private static final Map<String, String> OPTIONAL_374 = Map.of(
            "libpvf.suprx.elf", "438488de3b27e723fcc49e657eafb5afa86ac0bdf254d02568c1867bdc999561",
            "libSceFt2.suprx.elf", "418aac15d3fe71ec5f25e3f06f962898679145040156a3b920fccf726d350457",
            "libscemp4.suprx.elf", "280084b64d3f296af618b2d127a307a02d8bb6a2d94af899c30b686a32d1ded6");
    static final String PUP_MESSAGE = "Sony’s firmware download is a PUP. Zipping it leaves it encrypted. "
            + "Use Firmware preparation guide to create the ZIP from the four decrypted ELF modules.";

    static boolean isPup(BufferedInputStream input) throws IOException {
        input.mark(5);
        boolean pup = "SCEUF".equals(new String(StreamReads.read(input, 5), StandardCharsets.US_ASCII));
        input.reset();
        return pup;
    }

    // Manual imports and previously prepared archives have the same name and digest checks.
    static FirmwareArchive readZip(InputStream input) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (var zip = new ZipInputStream(input)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (name.toLowerCase(Locale.ROOT).endsWith(".pup")) throw new IOException(PUP_MESSAGE);
                if (entry.isDirectory() || !(SUPPORTED.containsKey(name) || OPTIONAL_374.containsKey(name))) {
                    throw new IOException("Choose a firmware ZIP prepared by Vita Native, or put the four required "
                            + "decrypted .suprx.elf files directly at the root of the ZIP.");
                }
                if (files.containsKey(name)) throw new IOException("The firmware ZIP has a duplicate module.");
                byte[] bytes = StreamReads.read(zip, MAX_MODULE_BYTES + 1);
                if (bytes.length > MAX_MODULE_BYTES) throw unsupported(name);
                files.put(name, bytes);
            }
        }
        validate(files);
        return new FirmwareArchive(files);
    }

    static FirmwareArchive fromExtracted(Path folder) throws IOException {
        var present = new java.util.HashSet<String>();
        for (String name : OPTIONAL_374.keySet()) {
            if (Files.isRegularFile(folder.resolve(name))) present.add(name);
        }
        return fromModules(name -> Files.newInputStream(folder.resolve(name)), present);
    }

    @FunctionalInterface
    interface ModuleSource { InputStream open(String name) throws IOException; }

    static FirmwareArchive fromModules(ModuleSource source, java.util.Set<String> available) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String name : SUPPORTED.keySet()) readModule(source, files, name);
        // An optional module absent from the source stays optional, but a known
        // prepared module that was supplied must survive linked folder import.
        for (String name : OPTIONAL_374.keySet()) {
            if (available.contains(name)) readModule(source, files, name);
        }
        validate(files);
        return new FirmwareArchive(files);
    }

    private static void readModule(ModuleSource source, Map<String, byte[]> files, String name) throws IOException {
        try (InputStream input = source.open(name)) {
            if (input == null) throw new IOException("Android could not open firmware module " + name + ".");
            files.put(name, StreamReads.read(input, MAX_MODULE_BYTES + 1));
        }
    }

    private static void validate(Map<String, byte[]> files) throws IOException {
        int officialModules = 0;
        for (var module : SUPPORTED.entrySet()) {
            String name = module.getKey();
            byte[] bytes = files.get(name);
            if (bytes == null) throw new IOException("Missing " + name + " at the root of the firmware ZIP.");
            if (bytes.length > MAX_MODULE_BYTES) throw unsupported(name);
            String hash = sha256(bytes);
            if (hash.equals(OFFICIAL_374.get(name))) officialModules++;
            else if (!module.getValue().equals(hash)) throw unsupported(name);
        }
        if (officialModules == 1) throw new IOException("Use libc and libfios2 from the same firmware source.");
        for (var optional : OPTIONAL_374.entrySet()) {
            byte[] bytes = files.get(optional.getKey());
            if (bytes != null && (bytes.length > MAX_MODULE_BYTES || !optional.getValue().equals(sha256(bytes)))) {
                throw unsupported(optional.getKey());
            }
        }
    }

    private static IOException unsupported(String name) {
        return new IOException("Unsupported firmware module " + name + ". Use the decrypted modules from firmware 3.74.");
    }

    private static String sha256(byte[] bytes) {
        try {
            return String.format(Locale.ROOT, "%064x", new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private final Map<String, byte[]> modules;

    private FirmwareArchive(Map<String, byte[]> modules) { this.modules = modules; }

    record OptionalInventory(java.util.List<String> present, java.util.List<String> absent) {}

    /** Names only, after the existing archive reader has validated every supplied module. */
    OptionalInventory optionalInventory() {
        return classifyOptionalInventory(modules.keySet());
    }

    static OptionalInventory classifyOptionalInventory(java.util.Set<String> names) {
        var present = new java.util.ArrayList<String>();
        var absent = new java.util.ArrayList<String>();
        for (String name : new java.util.TreeSet<>(OPTIONAL_374.keySet())) {
            (names.contains(name) ? present : absent).add(name);
        }
        return new OptionalInventory(java.util.List.copyOf(present), java.util.List.copyOf(absent));
    }

    String patchBuildIdentity() {
        var identity = new StringBuilder();
        for (String name : new java.util.TreeSet<>(modules.keySet())) {
            identity.append(name).append(' ').append(sha256(modules.get(name))).append('\n');
        }
        return sha256(identity.toString().getBytes(StandardCharsets.US_ASCII));
    }

    void extractTo(Path folder) throws IOException {
        for (var file : modules.entrySet()) {
            Files.write(folder.resolve(file.getKey()), file.getValue(), StandardOpenOption.CREATE_NEW);
        }
    }

    void writeZip(OutputStream output) throws IOException {
        try (var zip = new ZipOutputStream(output)) {
            for (var module : modules.entrySet()) {
                zip.putNextEntry(new ZipEntry(module.getKey()));
                zip.write(module.getValue());
                zip.closeEntry();
            }
        }
    }
}
