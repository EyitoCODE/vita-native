package dev.vitanative.library;

/** Presentation only: preserve the full exact filename, including a unique suffix. A name is not proof of verification. */
final class SaveBackupLabels {
    private SaveBackupLabels() {}
    static String label(String name) {
        if (name == null) return "";
        String[] parts = name.split("_", 5);
        if (parts.length == 3 && parts[1].equals("before-build") && parts[2].matches("[0-9a-f]{64}\\.zip"))
            return "Pre-build safety backup\n" + name;
        if (parts.length != 5 || !parts[0].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ||
                !parts[1].matches("[0-9]{2}-[0-9]{2}-[0-9]{2}")) return name;
        String kind = switch (parts[3]) {
            case "backup" -> "Manual backup";
            case "automatic" -> "Automatic backup";
            case "imported-copy" -> "Imported copy";
            case "profile-transfer" -> "Profile transfer copy";
            case "before-delete", "before-import", "before-recovery", "before-restore" -> "Safety backup";
            default -> parts[3].replace('-', ' ');
        };
        return kind + " / " + parts[0] + " " + parts[1].replace('-', ':') + " (saved filename time)\n" + name;
    }
}
