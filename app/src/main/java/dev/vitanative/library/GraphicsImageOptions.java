package dev.vitanative.library;

/** Determines which picture controls a local hosted launch profile actually advertises. */
record GraphicsImageOptions(boolean aspect, boolean fsr, boolean ssao) {
    static GraphicsImageOptions fromLaunch(String launch) {
        boolean aspect = false, fsr = false, ssao = false;
        String aspectKey = "env RECOMP_ASPECT_HOOK=";
        String fsrKey = "env RECOMP_FSR_SUPPORTED=";
        String ssaoKey = "env RECOMP_SSAO=";
        for (String line : launch.split("\\R")) {
            if (line.startsWith(aspectKey)) {
                aspect = line.length() > aspectKey.length() && line.charAt(aspectKey.length()) == '1';
            } else if (line.startsWith(fsrKey)) {
                fsr = line.length() > fsrKey.length() && line.charAt(fsrKey.length()) != '0';
            } else if (line.startsWith(ssaoKey)) {
                ssao = line.length() > ssaoKey.length();
            }
        }
        return new GraphicsImageOptions(aspect, fsr, ssao);
    }

    static boolean customAspectActive(int width, int height) {
        if (width <= 0 || height <= 0 || width > 9999 || height > 9999) return false;
        float ratio = (float) width / height;
        return ratio >= 1.323f && ratio <= 4.412f;
    }

    static boolean showWidescreenHud(boolean compatible, int width, int height, String preset, double displayRatio) {
        if (!compatible) return false;
        double nativeRatio = 960.0 / 544.0;
        if (customAspectActive(width, height)) return (double) width / height >= nativeRatio * 1.01;
        return switch (preset) {
            case "21:9", "32:9" -> true;
            case "window" -> displayRatio >= nativeRatio * 1.02;
            default -> false;
        };
    }

    static boolean showAmbientStrength(boolean supported, String setting) {
        return supported && (setting.isEmpty() || "1".equals(setting));
    }

    static boolean showFsrTuning(String fsrSetting, int renderScale) {
        return "1".equals(fsrSetting) && renderScale >= 2;
    }
}
