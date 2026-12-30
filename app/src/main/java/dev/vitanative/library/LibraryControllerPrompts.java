package dev.vitanative.library;

import java.util.List;
import java.util.Map;

/** Per-profile launcher prompt appearance. No gameplay mappings or device identifiers are persisted. */
record LibraryControllerPrompts(Mode mode, Family family, int sizePercent, int opacity) {
    static final String MODE = "launcher_prompts_mode", FAMILY = "launcher_prompts_family";
    static final String SIZE = "launcher_prompts_size", OPACITY = "launcher_prompts_opacity";
    static final LibraryControllerPrompts DEFAULT = new LibraryControllerPrompts(Mode.AUTO, Family.AUTO, 100, 100);

    enum Mode { AUTO, ALWAYS, HIDDEN }
    enum Family {
        PLAYSTATION("\u00d7", "\u25cb", "\u25b3", "L1/R1"),
        XBOX("A", "B", "Y", "LB/RB"),
        NINTENDO("B", "A", "X", "L/R"),
        AUTO("A","B","Y","L1/R1"),
        GENERIC("South","East","North","L1/R1"),
        TEXT("South button","East button","North button","Left / right shoulder");
        final String confirm, back, actions, shoulders;
        Family(String confirm, String back, String actions, String shoulders) {
            this.confirm = confirm;
            this.back = back;
            this.actions = actions;
            this.shoulders = shoulders;
        }

        String label(LibraryNavigation.Button button) {
            if(this==GENERIC||this==TEXT||this==AUTO)return switch(button){
                case A->confirm;case B->back;case X->this==TEXT?"West button":"West";case Y->actions;
                case L1->"L1";case R1->"R1";case L2->"L2";case R2->"R2";case L3->"L3";case R3->"R3";
                case SELECT->"Select";case START->"Start";case NONE->"";
                case DPAD_UP -> "↑"; case DPAD_DOWN -> "↓"; case DPAD_LEFT -> "←"; case DPAD_RIGHT -> "→";
            };
            return switch (button) {
                case A -> confirm;
                case B -> back;
                case X -> this == PLAYSTATION ? "\u25a1" : this == NINTENDO ? "Y" : "X";
                case Y -> actions;
                case L1 -> this == XBOX ? "LB" : this == NINTENDO ? "L" : "L1";
                case R1 -> this == XBOX ? "RB" : this == NINTENDO ? "R" : "R1";
                case L2 -> this == XBOX ? "LT" : this == NINTENDO ? "ZL" : "L2";
                case R2 -> this == XBOX ? "RT" : this == NINTENDO ? "ZR" : "R2";
                case L3 -> "L3";
                case R3 -> "R3";
                case SELECT -> this == NINTENDO ? "-" : "Select";
                case START -> this == NINTENDO ? "+" : "Start";
                case DPAD_UP -> "↑"; case DPAD_DOWN -> "↓"; case DPAD_LEFT -> "←"; case DPAD_RIGHT -> "→";
                case NONE -> "";
            };
        }
    }

    LibraryControllerPrompts {
        if (sizePercent != 125 && sizePercent != 150) sizePercent = 100;
        if (opacity != 60 && opacity != 80) opacity = 100;
    }

    static List<String> keys() { return List.of(MODE, FAMILY, SIZE, OPACITY); }

    static LibraryControllerPrompts restore(Map<String, ?> settings) {
        int mode = number(settings, MODE, 0), family = number(settings, FAMILY, Family.AUTO.ordinal());
        return new LibraryControllerPrompts(mode >= 0 && mode < Mode.values().length ? Mode.values()[mode] : Mode.AUTO,
                family >= 0 && family < Family.values().length ? Family.values()[family] : Family.AUTO,
                number(settings, SIZE, 100), number(settings, OPACITY, 100));
    }

    Family familyFor(Family detected){
        return family!=Family.AUTO?family:detected==null||detected==Family.AUTO?Family.GENERIC:detected;
    }
    private static int number(Map<String, ?> settings, String key, int fallback) {
        return settings.get(key) instanceof Integer value ? value : fallback;
    }

    boolean visible(boolean connected, boolean controllerLastInput) {
        return mode == Mode.ALWAYS || mode == Mode.AUTO && connected && controllerLastInput;
    }

    int effectiveOpacity(boolean highContrast) { return highContrast ? 100 : opacity; }
}
