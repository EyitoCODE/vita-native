package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The runtime sees enabled add-ons only. Disabled content is a whole directory
 * in a separate app-managed root. Caller holds the title lock for mutation.
 */
final class AddonState {
    private static final Pattern NAME = Pattern.compile("[A-Z0-9_]{1,16}");
    private static final LinkOption NO_FOLLOW = LinkOption.NOFOLLOW_LINKS;

    enum State { ENABLED, DISABLED, CONFLICT, UNAVAILABLE }

    record Slot(String id, State state, Path directory) {
        boolean usable() { return state == State.ENABLED || state == State.DISABLED; }
    }

    private AddonState() {}
    static boolean validId(String id) { return id != null && NAME.matcher(id).matches(); }

    private static Map<String, Path> entries(Path root) throws IOException {
        var found = new TreeMap<String, Path>();
        if (Files.notExists(root, NO_FOLLOW)) return found;
        if (!Files.isDirectory(root, NO_FOLLOW)) throw new IOException("Add-on storage is unavailable.");
        try (var files = Files.newDirectoryStream(root)) {
            for (Path path : files) {
                String id = path.getFileName().toString();
                if (!validId(id)) continue; // Private staging and unrelated files are not add-on IDs.
                if (found.size() >= 4096) throw new IOException("Too many installed add-on entries.");
                found.put(id, path);
            }
        }
        return found;
    }

    static List<Slot> inventory(Path enabled, Path disabled) throws IOException {
        if (enabled.equals(disabled)) throw new IOException("Add-on directories overlap.");
        Map<String, Path> current = entries(enabled), retained = entries(disabled);
        var ids = new TreeSet<>(current.keySet());
        ids.addAll(retained.keySet());
        var result = new ArrayList<Slot>();
        for (String id : ids) {
            Path on = current.get(id), off = retained.get(id);
            if (on != null && off != null) result.add(new Slot(id, State.CONFLICT, null));
            else {
                Path path = on != null ? on : off;
                result.add(new Slot(id, Files.isDirectory(path, NO_FOLLOW)
                        ? (on != null ? State.ENABLED : State.DISABLED) : State.UNAVAILABLE, path));
            }
        }
        return List.copyOf(result);
    }

    static Slot find(Path enabled, Path disabled, String id) throws IOException {
        if (!validId(id)) throw new IOException("Invalid add-on ID.");
        if (enabled.equals(disabled)) throw new IOException("Add-on directories overlap.");
        for (Path root : List.of(enabled, disabled)) {
            if (!Files.notExists(root, NO_FOLLOW) && !Files.isDirectory(root, NO_FOLLOW))
                throw new IOException("Add-on storage is unavailable.");
        }
        Path on = enabled.resolve(id), off = disabled.resolve(id);
        boolean active = !Files.notExists(on, NO_FOLLOW), retained = !Files.notExists(off, NO_FOLLOW);
        if (active && retained) return new Slot(id, State.CONFLICT, null);
        if (!active && !retained) throw new IOException("The add-on is no longer installed.");
        Path existing = active ? on : off;
        return new Slot(id, Files.isDirectory(existing, NO_FOLLOW)
                ? (active ? State.ENABLED : State.DISABLED) : State.UNAVAILABLE, existing);
    }

    static boolean setEnabled(Path enabled, Path disabled, Slot reviewed, boolean enable) throws IOException {
        if (reviewed == null) throw new IOException("Review the add-on first.");
        Slot current = find(enabled, disabled, reviewed.id());
        if (!current.usable() || current.state() != reviewed.state()
                || !current.directory().equals(reviewed.directory()))
            throw new IOException("The add-on changed or has conflicting copies. Review it again.");
        if ((current.state() == State.ENABLED) == enable) return false;
        Path root = enable ? enabled : disabled;
        if (!Files.isDirectory(root, NO_FOLLOW)) throw new IOException("Add-on destination unavailable.");
        Path destination = root.resolve(current.id());
        if (Files.exists(destination, NO_FOLLOW))
            throw new IOException("Two add-on copies exist. Both were preserved.");
        // Same-volume atomic rename only; never fall back to copy/delete,
        // never replace an existing copy, and never merge add-on files.
        Files.move(current.directory(), destination, StandardCopyOption.ATOMIC_MOVE);
        return true;
    }
}
