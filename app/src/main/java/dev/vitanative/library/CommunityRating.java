package dev.vitanative.library;

import java.util.regex.Pattern;

/** A cached community report is not developer validation or a device-specific guarantee. */
enum CommunityRating {
    PERFECT, PLAYABLE, IN_GAME, BOOTS, BROKEN, UNTESTED, MIXED;

    private static final Pattern TITLE = Pattern.compile("\\bPCS[A-I][0-9]{5}\\b");
    record Report(String title, CommunityRating rating) {}

    /** Retain indices used by older local preferences. Never mix a personal vote into the public badge. */
    static final java.util.List<CommunityRating> PERSONAL = java.util.List.of(
            UNTESTED, BROKEN, BOOTS, IN_GAME, PLAYABLE, PERFECT);

    static int personalIndex(Object value) {
        return value instanceof Integer i && i >= 0 && i < PERSONAL.size() ? i : 0;
    }

    static final String HIDE_BROKEN = "library_hide_broken";
    static boolean improved(CommunityRating before, CommunityRating after) {
        return (before == BROKEN || before == BOOTS || before == IN_GAME)
                && (after == PLAYABLE || after == PERFECT);
    }

    static Report parse(String label) {
        if (label == null || label.isBlank()) return null;
        String[] lines = label.split("\\n", -1);
        var id = TITLE.matcher(lines[0]);
        if (!id.find()) return null;
        String title = id.group();
        while (id.find()) if (!title.equals(id.group())) return null;
        CommunityRating value = null;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.startsWith("Result:")) continue;
            if (value != null) return null;
            value = switch (line) {
                case "Result: Perfect" -> PERFECT;
                case "Result: Playable" -> PLAYABLE;
                case "Result: Gameplay has issues", "Result: In-game", "Result: In game" -> IN_GAME;
                case "Result: Boots only", "Result: Boots" -> BOOTS;
                case "Result: Won't build or launch", "Result: Broken" -> BROKEN;
                case "Result: Untested" -> UNTESTED;
                default -> null;
            };
            if (value == null) return null;
        }
        return value == null ? null : new Report(title, value);
    }

    static CommunityRating merge(CommunityRating first, CommunityRating second) {
        if (first == UNTESTED) return second;
        if (second == UNTESTED) return first;
        return first == second ? first : MIXED;
    }
}
