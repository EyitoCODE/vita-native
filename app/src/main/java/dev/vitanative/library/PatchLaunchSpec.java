package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parse only the launch grammar emitted by the pinned experimental builder, without mutating the process. */
record PatchLaunchSpec(List<String> arguments, Map<String, String> environment) {
    private static final Set<String> OPTIONS = Set.of("RECOMP_SRGB", "RECOMP_MOVIE_30", "RECOMP_NGS_REVERB",
            "RECOMP_PRESENT_MODE", "RECOMP_VBLANK_MULTI_SWAP", "RECOMP_ASPECT_HOOK", "RECOMP_HUD_DRAWS",
            "RECOMP_GPU_SPRITE_NEAREST", "RECOMP_FETCH_BBOX_MAX");
    private static final Set<String> OMIT = Set.of("VITA_NATIVE_ONLINE_VERSION_CHECKED", "VITA_NATIVE_TRIAL_60",
            "RECOMP_FRAME_RATES", "RECOMP_GAME_OPTIONS");

    static PatchLaunchSpec read(Path artifact, Path privateData, String title) throws IOException {
        return read(artifact, privateData, title, false);
    }

    // Only the already prepared main engine of this title is currently known.
    // This parses a trusted staged pack; it does not authorize or install one.
    static PatchLaunchSpec readFinalFantasyEngine(Path artifact, Path privateData) throws IOException {
        return read(artifact, privateData, "PCSE00293", true);
    }

    private static PatchLaunchSpec read(Path artifact, Path privateData, String title,
                                        boolean secondary) throws IOException {
        var args = new ArrayList<String>();
        var values = new LinkedHashMap<String, String>();
        var seen = new java.util.HashSet<String>();
        int limit = secondary ? 1 << 20 : 16384;
        if (secondary && !Files.isDirectory(artifact, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        var imagePaths = new java.util.HashSet<String>();
        byte[] descriptor;
        try (var input = Files.newInputStream(artifact.resolve("launch.txt"), LinkOption.NOFOLLOW_LINKS)) {
            descriptor = StreamReads.read(input, limit + 1);
        }
        if (descriptor.length > limit) throw invalid();
        for (byte b : descriptor) if (b < 32 && b != '\n' || b > 126) throw invalid();
        for (String line : new String(descriptor, java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
            if (line.startsWith("arg ")) {
                args.add(line.substring(4));
                continue;
            }
            int eq = line.indexOf('=');
            if (!line.startsWith("env ") || eq <= 4) throw invalid();
            String name = line.substring(4, eq), value = line.substring(eq + 1);
            if (!seen.add(name)) throw invalid();
            if (OMIT.contains(name)) continue; // No implicit runtime feature toggles in patched mode.
            switch (name) {
                case "RECOMP_TITLE" -> { if (!title.equals(value)) throw invalid(); }
                case "RECOMP_GAME_VERSION" -> { if (!value.matches("[0-9]{1,4}\\.[0-9]{1,2}")) throw invalid(); }
                case "RECOMP_LOG" -> { if (!value.equals("0")) throw invalid(); }
                case "RECOMP_MODULES" -> {
                    var images = new ArrayList<String>();
                    var required = secondary ? new java.util.HashSet<>(Set.of("$FILES/libc.img",
                            "$FILES/libfios2.img", "$FILES/libgxm_es4.img", "$FILES/libgpu_es4.img")) : null;
                    if (!value.isEmpty()) for (String item : value.split(",", -1)) {
                        if (secondary && !required.remove(item)) throw invalid();
                        images.add(image(artifact, item, secondary, imagePaths));
                    }
                    if (secondary && !required.isEmpty()) throw invalid();
                    value = String.join(",", images);
                }
                case "RECOMP_LOAD_MODULES" -> {
                    var modules = new ArrayList<String>();
                    var keys = new java.util.HashSet<String>();
                    for (String item : value.split(";", -1)) {
                        int at = item.indexOf('=');
                        if (at < 1) throw invalid();
                        String guest = item.substring(0, at);
                        if (!guest.matches("[a-zA-Z0-9_. /-]{1,240}")) throw invalid();
                        for (String segment : guest.split("/", -1))
                            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) throw invalid();
                        if (secondary && !keys.add(guest)) throw invalid();
                        modules.add(guest + "=" + image(artifact, item.substring(at + 1), secondary, imagePaths));
                    }
                    value = String.join(";", modules);
                }
                case "VITA_NATIVE_DENSE_LAYOUT_V1" -> {
                    if (!secondary || !value.matches("[a-f0-9]{8}")) throw invalid();
                }
                default -> {
                    if (!OPTIONS.contains(name) || !value.matches("[a-zA-Z0-9_.,:+-]{1,120}")) throw invalid();
                }
            }
            values.put(name, value);
        }
        if (args.size() != 3 || !args.get(0).equals("$FILES/game.img") ||
                !args.get(1).matches("[0-9a-f]{1,8}") || !args.get(2).equals("100000000000") ||
                !values.keySet().containsAll(List.of("RECOMP_TITLE", "RECOMP_GAME_VERSION", "RECOMP_LOG", "RECOMP_MODULES")))
            throw invalid();
        args.set(0, image(artifact, args.get(0), secondary, imagePaths));
        Path module = artifact.resolve("libvitanative_" + title.toLowerCase(java.util.Locale.ROOT) + (secondary ? "_engine.so" : ".so"));
        if (!Files.isRegularFile(module, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        if (secondary) {
            byte[] elf;
            try (var stream = Files.newInputStream(module, LinkOption.NOFOLLOW_LINKS)) {
                elf = StreamReads.read(stream, 20);
            }
            if (elf.length != 20 || elf[0] != 127 || elf[1] != 'E' || elf[2] != 'L' ||
                    elf[3] != 'F' || elf[4] != 2 || elf[5] != 1 || elf[16] != 3 ||
                    elf[17] != 0 || (elf[18] & 255) != 183 || elf[19] != 0) throw invalid();
        }
        values.put("VITANATIVE_GAME_MODULE", module.toString());
        values.put("NATIV_DATA", privateData.toString());
        values.put("RECOMP_FS", privateData.resolve("fs").toString());
        return new PatchLaunchSpec(List.copyOf(args), Map.copyOf(values));
    }

    private static String image(Path artifact, String value, boolean secondary,
                                Set<String> used) throws IOException {
        if (!value.startsWith("$FILES/")) throw invalid();
        String name = value.substring(7);
        if (!name.matches(secondary ? "[a-zA-Z0-9_-]{1,250}\\.img" : "[a-zA-Z0-9_-]{1,100}\\.img")
                || secondary && !used.add(name)) throw invalid();
        Path path = artifact.resolve(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || secondary && Files.size(path) < 20) throw invalid();
        return path.toString();
    }

    private static IOException invalid() { return new IOException("The private patch launch descriptor is invalid."); }
}
