package dev.vitanative.library;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Safe profile-scoped launcher shortcut assignments, layout paging and analogue repeat policy. */
record LibraryNavigation(Map<Action, Button> bindings, Speed speed) {
    static final String KEY = "launcher_navigation_bindings", SPEED = "launcher_navigation_speed";
    static final String LEGACY_SHOULDERS = "shoulder_navigation";
    enum Button { NONE, A, B, X, Y, L1, R1, L2, R2, L3, R3, SELECT, START, DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT }
    enum Action {
        CONFIRM, BACK, SEARCH, SETTINGS, QUICK_ACTIONS, PAGE_PREVIOUS, PAGE_NEXT, FILTER_PREVIOUS, FILTER_NEXT,
        UP, DOWN, LEFT, RIGHT;
        boolean direction() { return this == UP || this == DOWN || this == LEFT || this == RIGHT; }
        boolean required() { return this == CONFIRM || this == BACK || direction(); }
        boolean page() { return this == PAGE_PREVIOUS || this == PAGE_NEXT; }
    }
    enum Speed {
        SLOW(370, 240), NORMAL(270, 150), FAST(190, 90);
        final int initialMs, repeatMs;
        Speed(int initialMs, int repeatMs) { this.initialMs = initialMs; this.repeatMs = repeatMs; }
    }

    LibraryNavigation {
        bindings = Map.copyOf(bindings);
    }
    static List<String> keys() { return List.of(KEY, SPEED); }

    static LibraryNavigation defaults() {
        var buttons = new EnumMap<Action, Button>(Action.class);
        buttons.putAll(Map.of(Action.CONFIRM, Button.A, Action.BACK, Button.B,
                Action.SEARCH, Button.X, Action.SETTINGS, Button.START, Action.QUICK_ACTIONS, Button.Y,
                Action.PAGE_PREVIOUS, Button.L1, Action.PAGE_NEXT, Button.R1,
                Action.FILTER_PREVIOUS, Button.L2, Action.FILTER_NEXT, Button.R2));
        for (Action action : Action.values()) if (action.direction())
            buttons.put(action, Button.valueOf("DPAD_" + action.name()));
        return new LibraryNavigation(buttons, Speed.NORMAL);
    }

    static LibraryNavigation restore(Map<String, ?> settings) {
        int speedValue = settings.get(SPEED) instanceof Integer i ? i : 1;
        Speed speed = speedValue >= 0 && speedValue < Speed.values().length ? Speed.values()[speedValue] : Speed.NORMAL;
        var fallback = new EnumMap<Action, Button>(Action.class);
        fallback.putAll(defaults().bindings());
        // Preserve explicit legacy filter/disabled preferences; fresh profiles use shoulders to page.
        if (settings.get(LEGACY_SHOULDERS) instanceof Integer legacy) {
            if (legacy == 0) {
                fallback.put(Action.FILTER_PREVIOUS, Button.L1);
                fallback.put(Action.FILTER_NEXT, Button.R1);
                fallback.put(Action.PAGE_PREVIOUS, Button.L2);
                fallback.put(Action.PAGE_NEXT, Button.R2);
            } else if (legacy == 1) {
                fallback.put(Action.PAGE_PREVIOUS, Button.NONE);
                fallback.put(Action.PAGE_NEXT, Button.NONE);
                fallback.put(Action.FILTER_PREVIOUS, Button.NONE);
                fallback.put(Action.FILTER_NEXT, Button.NONE);
            }
        }
        if (settings.get(KEY) instanceof String encoded) try {
            var parsed = new EnumMap<Action, Button>(Action.class);
            var used = new HashSet<Button>();
            for (String entry : encoded.split(",", -1)) {
                String[] pair = entry.split("=", -1);
                if (pair.length != 2) throw new IllegalArgumentException();
                var action = Action.valueOf(pair[0]);
                var button = Button.valueOf(pair[1]);
                if (parsed.put(action, button) != null || (button != Button.NONE && !used.add(button))
                        || action.required() && button == Button.NONE) throw new IllegalArgumentException();
            }
            // Accept pre-direction profiles only if all four new buttons are still free.
            if (parsed.keySet().stream().noneMatch(Action::direction)) {
                for (Action action : Action.values()) if (action.direction()) {
                    Button pad = fallback.get(action);
                    if (!used.add(pad)) throw new IllegalArgumentException();
                    parsed.put(action, pad);
                }
            }
            if (parsed.size() == Action.values().length) return new LibraryNavigation(parsed, speed);
        } catch (IllegalArgumentException invalid) { /* Restore usable bindings as a whole. */ }
        return new LibraryNavigation(fallback, speed);
    }

    boolean defaultDirections() {
        for (Action action : Action.values())
            if (action.direction() && !button(action).name().equals("DPAD_" + action.name())) return false;
        return true;
    }

    Button button(Action action) { return bindings.getOrDefault(action, Button.NONE); }
    Action action(Button button) {
        if (button == Button.NONE) return null;
        for (var entry : bindings.entrySet()) if (entry.getValue() == button) return entry.getKey();
        return null;
    }

    /** Swap occupied assignments, never erase a required route, and never share one button. */
    LibraryNavigation rebind(Action action, Button button) {
        if (action.required() && button == Button.NONE) return null;
        Button old = button(action);
        Action occupied = action(button);
        if (occupied == action) return this;
        if (occupied != null && occupied.required() && old == Button.NONE) return null;
        var result = new EnumMap<Action, Button>(Action.class);
        result.putAll(bindings);
        result.put(action, button);
        if (occupied != null) result.put(occupied, old);
        return new LibraryNavigation(result, speed);
    }

    String encoded() {
        var values = new java.util.ArrayList<String>();
        for (Action action : Action.values()) values.add(action.name() + "=" + button(action).name());
        return String.join(",", values);
    }

    static LibraryGrid.Direction stick(float x, float y, LibraryGrid.Direction previous) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return null;
        float magnitude = Math.max(Math.abs(x), Math.abs(y));
        if (magnitude < (previous == null ? 0.60f : 0.35f)) return null;
        var direction = Math.abs(x) >= Math.abs(y) ? (x > 0 ? LibraryGrid.Direction.RIGHT : LibraryGrid.Direction.LEFT)
                : (y > 0 ? LibraryGrid.Direction.DOWN : LibraryGrid.Direction.UP);
        // Hysteresis retains only movement in the same direction.
        return magnitude >= 0.60f || direction == previous ? direction : null;
    }

    static int pageTarget(int current, int count, int columns, int span, int item, boolean forward) {
        if (count <= 0) return -1;
        long steps = span > 0 && item > 0 ? Math.max(1, span / item) : 1;
        if (columns > 0) steps *= columns;
        long start = Math.max(0, Math.min(count - 1, current));
        return (int) Math.max(0, Math.min(count - 1L, start + (forward ? steps : -steps)));
    }
}
