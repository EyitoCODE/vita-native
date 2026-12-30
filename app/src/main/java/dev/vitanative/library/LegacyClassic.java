package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;

/** Recognizes old v0.12 generated storage, never authorizes execution or conversion. */
final class LegacyClassic {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    record Recognition(boolean present, boolean dataAvailable, boolean compiledFiles) {
        String status() {
            return !dataAvailable ? "Earlier game files unavailable"
                    : compiledFiles ? "Earlier compiled build — review required" : "Earlier game data — compiled files incomplete";
        }
    }
    private static final Recognition NONE = new Recognition(false, false, false);
    private LegacyClassic() {}

    static Recognition inspect(Path root, String title) {
        return inspect(root, title, title,
                title == null ? "" : "libvitanative_" + title.toLowerCase(Locale.ROOT) + ".so", true);
    }

    static Recognition inspectStock(Path root, String title, String stamp, String module) {
        return inspect(root, title, stamp, module, false);
    }

    private static Recognition inspect(Path root, String title, String expectedStamp, String module, boolean generated) {
        if (expectedStamp == null || expectedStamp.isEmpty() || expectedStamp.length() > 80 || module == null
                || !module.matches("libvitanative_[a-z0-9_]+\\.so")) return NONE;
        if (root == null || !HostedBuild.validTitle(title) || root.getFileName() == null
                || !title.equals(root.getFileName().toString())) return NONE;
        try {
            if (!Files.isDirectory(root, LOCAL) || !Files.isDirectory(root.getParent(), LOCAL)
                    || PreparedPlay.ownsSlot(root) || !Files.isDirectory(root.resolve("fs"), LOCAL)) return NONE;
            Path stamp = root.resolve("fs/app0.id");
            if (!Files.isRegularFile(stamp, LOCAL) || Files.size(stamp) > 80) return NONE;
            try (var in = Files.newInputStream(stamp, LOCAL)) {
                if (!expectedStamp.equals(new String(StreamReads.read(in, 81), StandardCharsets.UTF_8).trim())) return NONE;
            }
            Path modules = root.resolve("modules");
            // Structural evidence only. Never load these modules or infer a compatibility token.
            boolean compiled = Files.isDirectory(modules, LOCAL)
                    && nonempty(modules.resolve(module))
                    && (generated ? nonempty(modules.resolve("game.img")) && nonempty(modules.resolve("launch.txt"))
                    : HostedBuild.IMAGES.stream().allMatch(name -> nonempty(modules.resolve(name))));
            Path app0 = dataPath(root, title);
            return new Recognition(true, app0 != null && nonempty(app0.resolve("eboot.bin")), compiled);
        } catch (IOException | RuntimeException unavailable) { return NONE; }
    }

    static Game metadata(Path root, String title) {
        return metadata(root, title, inspect(root, title));
    }

    static Game metadata(Path root, String title, Recognition recognized) {
        if (!recognized.dataAvailable()) return null;
        try {
            Path app0 = dataPath(root, title);
            if (app0 == null || !Files.isDirectory(app0.resolve("sce_sys"), LOCAL)) return null;
            Path sfo = app0.resolve("sce_sys/param.sfo");
            if (!Files.isRegularFile(sfo, LOCAL) || Files.size(sfo) > 128 * 1024) return null;
            try (var in = Files.newInputStream(sfo, LOCAL)) {
                Game game = BuildSourceInfo.identify(StreamReads.read(in, 128 * 1024 + 1));
                return title.equals(game.titleId()) ? game : null;
            }
        } catch (IOException | RuntimeException unavailable) { return null; }
    }

    private static Path dataPath(Path root, String title) {
        Path app0 = root.resolve("fs/app0");
        try {
            if (Files.isSymbolicLink(app0)) return BuildStorageReview.mountedGamePath(app0, title);
            return Files.isDirectory(app0, LOCAL) ? app0 : null;
        } catch (IOException | RuntimeException unavailable) { return null; }
    }

    private static boolean nonempty(Path file) {
        try { return Files.isRegularFile(file, LOCAL) && Files.size(file) > 0; }
        catch (IOException | RuntimeException absent) { return false; }
    }
}

