package dev.vitanative.library;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Deterministic, offline copy/paste templates. No account, profile, private path or game data. */
final class FrontendTemplates {
    static final int MAX_TEXT_BYTES = 64 * 1024;
    private static final String PLAY = "dev.vitanative.library.PLAY";
    private FrontendTemplates() {}

    enum Target {
        ES_DE("ES-DE", "es-de", FrontendReturn.Origin.ES_DE),
        DAIJISHO("Daijisho", "daijisho", FrontendReturn.Origin.DAIJISHO),
        BEACON("Beacon", "beacon", null),
        LINK("Other / VIEW link", "link", null);
        final String label, slug;
        final FrontendReturn.Origin origin;
        Target(String label, String slug, FrontendReturn.Origin origin) {
            this.label = label; this.slug = slug; this.origin = origin;
        }
    }

    enum Verification { TEMPLATE_MATCH, MARKER_MATCH, MARKER_NAME_MISMATCH, TOO_LARGE, NOT_MATCHED }

    record Template(Target target, FrontendLaunch.Shortcut shortcut, String component) {
        Template {
            if (target == null || shortcut == null || component == null
                    || !component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))
                throw new IllegalArgumentException("Invalid frontend template");
        }

        String markerName() { return shortcut.fileName(target == Target.DAIJISHO); }
        String markerText() { return shortcut.contents(target == Target.DAIJISHO); }
        String templateName() { return "vitanative-" + target.slug + "-setup.txt"; }
        String command() {
            return switch (target) {
                case ES_DE -> "%ACTION%=" + PLAY + " %EXTRA_title_id%=%BASENAME%";
                case DAIJISHO -> "-n " + component + " -a " + PLAY + " --es title_id {tags.vita_game_id}";
                case BEACON -> "am start -n " + component + " -a android.intent.action.VIEW -d {file_uri} --es vita_path {file_path}";
                case LINK -> shortcut.link();
            };
        }
        String guidance() {
            return switch (target) {
                case ES_DE -> "Configure a custom Android emulator with the component below. Append the command suffix, "
                        + "allow .psvita, place the unchanged marker in the frontend game directory and rescan.";
                case DAIJISHO -> "Import/scan the .dpt marker and add the player arguments to a custom player. "
                        + "The vita_game_id tag supplies the exact title.";
                case BEACON -> "Use a custom platform with .psvita and paste the command. The frontend must support "
                        + "file_uri and file_path substitution. Manual configuration; device verification required.";
                case LINK -> "Use the VIEW link if the frontend accepts deep links, or use the exact marker and component manually.";
            };
        }
        String text() {
            return "Vita Native / " + target.label + " manual setup template\n"
                    + "Title ID: " + shortcut.id() + "\nComponent: " + component
                    + "\nMarker: " + markerName() + "\nVIEW link: " + shortcut.link()
                    + "\nCommand: " + command() + "\n\n" + guidance()
                    + "\nBuild missing titles in Vita Native only after review. "
                    + "This text is a copy/paste guide, not an automatically imported frontend configuration.\n";
        }
        Verification verify(String displayName, byte[] bytes) {
            if (bytes == null) return Verification.NOT_MATCHED;
            if (bytes.length > MAX_TEXT_BYTES) return Verification.TOO_LARGE;
            String selected = normalize(new String(bytes, StandardCharsets.UTF_8));
            if (selected.equals(normalize(text()))) return Verification.TEMPLATE_MATCH;
            if (selected.equals(normalize(markerText()))) return markerName().equals(displayName)
                    ? Verification.MARKER_MATCH : Verification.MARKER_NAME_MISMATCH;
            return Verification.NOT_MATCHED;
        }
        String metadata(String name, String region, String version, boolean artwork) {
            return "{\n  \"format_version\": 1,\n  \"title_id\": " + quote(shortcut.id(), 16)
                    + ",\n  \"name\": " + quote(name, 300) + ",\n  \"region\": " + quote(region, 64)
                    + ",\n  \"version\": " + quote(version, 64) + ",\n  \"launch_uri\": " + quote(shortcut.link(), 128)
                    + ",\n  \"component\": " + quote(component, 300)
                    + ",\n  \"artwork\": " + (artwork ? quote(shortcut.id() + ".png", 32) : "null") + "\n}\n";
        }
    }

    private static String normalize(String text) {
        if (text.startsWith("\ufeff")) text = text.substring(1);
        text = text.replace("\r\n", "\n");
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }

    private static String quote(String input, int limit) {
        String text = input == null ? "" : input;
        if (text.length() > limit) text = text.substring(0, limit);
        var result = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' || c == '"') result.append('\\').append(c);
            else if (c < 32 || c == 0x7f) result.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }
}
