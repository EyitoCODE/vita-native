package dev.vitanative.library;

import java.util.List;

/** Host-only picker values; Android focus, preference writes and relaunch need QA. */
public final class SettingsValuesTest {
    public static void main(String[] args) throws Exception {
        sourceLabels();
        var app = SettingsValues.Source.APP_DEFAULT;
        var saved = SettingsValues.Source.PROFILE_SETTING;
        require(SettingsValues.compareProfileValues("100%", app, "100%", app) == SettingsValues.Difference.MATCH,
                "same value and source");
        require(SettingsValues.compareProfileValues("100%", app, "100%", saved) == SettingsValues.Difference.SOURCE,
                "explicitly matching the default is still a source difference");
        require(SettingsValues.compareProfileValues("100%", saved, "50%", saved) == SettingsValues.Difference.VALUE,
                "different profile values");
        require(SettingsValues.compareProfileValues(null, null, "50%", saved) == SettingsValues.Difference.UNAVAILABLE,
                "unreadable profile value is not silently interpreted as the app default");
        require(SettingsValues.profileChoice(0, 1, 5) == 1 && SettingsValues.profileChoice(4, 1, 5) == 4
                && SettingsValues.profileChoice(8, 1, 5) == -1, "legacy unset scale and unsupported stored scale");
        var volume = SettingsValues.numeric("volume", "0", "1", "0.05", "1", "0.35");
        require(volume.get(0).label().equals("Mute (0%)"), "mute");
        require(volume.get(volume.size() - 1).label().equals("100%"), "max volume");
        require(volume.stream().anyMatch(c -> c.saved() && c.value().equals("0.35")), "preserve an older value");
        require(volume.stream().anyMatch(c -> c.value().equals("0.5") && !c.saved()), "50% preset");
        var sync = SettingsValues.numeric("audio_sync_trim_ms", "-100", "100", "1", "0", "-13");
        require(sync.stream().anyMatch(c -> c.saved() && c.label().equals("-13 ms")), "signed legacy sync");
        require(sync.stream().anyMatch(c -> c.label().equals("+10 ms")), "signed preset");
        require(SettingsValues.numeric("audio_sync_trim_ms", "-100", "100", "1", "0", "3.5")
                .stream().noneMatch(SettingsValues.NumberChoice::saved), "reject fractional milliseconds");
        var defaults = SettingsValues.numeric("sharpen", "0", "1", "0.01", "0.35", "0.350");
        require(defaults.stream().anyMatch(c -> c.value().equals("0.35") && !c.saved()), "include default once");
        require(SettingsValues.sameNumber("0.35", "0.350"), "numeric selection equality");
        require(!SettingsValues.sameNumber("0", ""), "unset is not 0");
        require(SettingsValues.touchButtonSizeVisible(0) && SettingsValues.touchButtonSizeVisible(1)
                && SettingsValues.touchButtonSizeVisible(2), "unset/automatic/always keep button sizing");
        require(!SettingsValues.touchButtonSizeVisible(3), "Hide omits the button size row");
        var buttonSize = SettingsValues.numeric("osb_size", "0.75", "1.5", "0.05", "1", "1.07");
        require(buttonSize.get(0).label().equals("75%")
                && buttonSize.get(buttonSize.size() - 1).label().equals("150%"), "button size range in percent");
        require(buttonSize.stream().anyMatch(c -> c.saved() && c.label().equals("107%")
                && c.value().equals("1.07")), "preserve custom button size");
        require(SettingsValues.label("stick_l_sens", "1").equals("1.0×")
                && SettingsValues.label("stick_r_sens", "1.25").equals("1.25×"), "stick sensitivity multipliers");
        var deadZone = SettingsValues.numeric("stick_l_dead", "0", "0.3", "0.01", "0", "0.07");
        require(deadZone.get(0).label().equals("0%")
                && deadZone.get(deadZone.size() - 1).label().equals("30%"), "stick dead zone percentages");
        require(deadZone.stream().anyMatch(c -> c.saved() && c.value().equals("0.07")
                && c.label().equals("7%")), "preserve custom dead zone");
        require(SettingsValues.gyroTuningVisible("") && SettingsValues.gyroTuningVisible("1")
                && !SettingsValues.gyroTuningVisible("0"), "gyro tuning follows its effective value");
        require(SettingsValues.androidCameraSource("webcam").equals("light"), "legacy camera selection falls back to lamp");
        require(SettingsValues.androidCameraSource("dark").equals("dark")
                && SettingsValues.androidCameraSource("light").equals("light")
                && SettingsValues.androidCameraSource("").isEmpty(), "keep simulated camera sources and defaults");
        require(SettingsValues.mouseLookTuningVisible("") && SettingsValues.mouseLookTuningVisible("1")
                && !SettingsValues.mouseLookTuningVisible("0"), "mouse tuning follows effective mouse look");
        require(SettingsValues.label("mouse_sens", "1").equals("1.0×"), "mouse sensitivity multiplier");
        require(SettingsValues.numeric("mouse_sens", "0.1", "5", "0.05", "1", "1.15")
                .stream().anyMatch(c -> c.saved() && c.value().equals("1.15") && c.label().equals("1.15×")),
                "preserve custom mouse sensitivity");
        require(SettingsValues.externalDisplayStatus(List.of()).equals("No external display detected."),
                "disconnected display status");
        require(SettingsValues.externalDisplayStatus(List.of("Monitor")).equals("External display detected: Monitor"),
                "single display status");
        require(SettingsValues.externalDisplayStatus(List.of("Monitor", "Projector"))
                .equals("External displays detected: Monitor, Projector"), "multiple display status");
        require(!GraphicsImageOptions.showWidescreenHud(false, 21, 9, "21:9", 2.4), "unsupported title hides HUD layout");
        require(!GraphicsImageOptions.showWidescreenHud(true, 16, 10, "21:9", 2.4), "narrow custom overrides wide preset");
        require(GraphicsImageOptions.showWidescreenHud(true, 21, 9, "native", 1.6), "wide custom overrides native preset");
        require(GraphicsImageOptions.showWidescreenHud(true, 0, 0, "21:9", 1.6), "wide preset with no custom ratio");
        require(!GraphicsImageOptions.showWidescreenHud(true, 0, 0, "16:10", 2.4), "narrow preset hides HUD layout");
        require(!GraphicsImageOptions.showWidescreenHud(true, 0, 0, "window", 1.6)
                && GraphicsImageOptions.showWidescreenHud(true, 0, 0, "window", 2.4), "Window depends on display ratio");
        String report = DeviceReport.bugTemplate("0.14.0");
        require(report.startsWith("Vita Native version: 0.14.0\n")
                && report.contains("Device model:\nAndroid version:\nGame title ID")
                && report.contains("Steps to reproduce:") && report.contains("Short error excerpt"),
                "bug report template includes version and blank diagnostic fields");
        var vol = SettingsValues.AudioSlider.VOLUME;
        var trim = SettingsValues.AudioSlider.SYNC;
        require(vol.position("0.35") == 35 && vol.valueAt(35).equals("0.35"), "volume round trip");
        require(vol.position("1.001") == 100 && vol.valueAt(101).equals("1"), "volume upper bound");
        require(trim.position("-13") == 87 && trim.valueAt(87).equals("-13"), "negative sync round trip");
        require(trim.position("0") == 100 && SettingsValues.label(trim.key, trim.valueAt(100))
                .equals("No adjustment (0 ms)"), "sync neutral");
        require(trim.position("-120") == 0 && trim.valueAt(201).equals("100"), "sync bounds");
        require(!PerformanceOptions.dynamicScaleVisible(1) && PerformanceOptions.dynamicScaleVisible(2), "dynamic scale floor");
        require(PerformanceOptions.engineChoices(false, false).size() == 1, "off only without engines");
        require(PerformanceOptions.engineChoices(false, true).equals(List.of(
                PerformanceOptions.Engine.OFF, PerformanceOptions.Engine.ZERO_FG)), "ZeroFG does not require a DLL");
        require(PerformanceOptions.engine(2, false, true) == PerformanceOptions.Engine.OFF, "missing DLL keeps tuning off");
        require(PerformanceOptions.engine(2, true, false) == PerformanceOptions.Engine.LOSSLESS, "stored Lossless ID");
        require(PerformanceOptions.engine(3, false, true) == PerformanceOptions.Engine.ZERO_FG, "stored ZeroFG ID");
        var basic = GraphicsImageOptions.fromLaunch("env RECOMP_GAME_OPTIONS=ssao\n");
        require(!basic.aspect() && !basic.fsr(), "missing flags do not advertise graphics support");
        var supported = GraphicsImageOptions.fromLaunch("env RECOMP_ASPECT_HOOK=1\r\nenv RECOMP_FSR_SUPPORTED=1\n");
        require(supported.aspect() && supported.fsr(), "supported launch flags");
        var disabled = GraphicsImageOptions.fromLaunch("env RECOMP_ASPECT_HOOK=0\nenv RECOMP_FSR_SUPPORTED=0\n");
        require(!disabled.aspect() && !disabled.fsr(), "zero flags do not advertise support");
        require(!GraphicsImageOptions.showFsrTuning("1", 1) && !GraphicsImageOptions.showFsrTuning("0", 3),
                "tuning needs FSR and at least 2x render scale");
        require(GraphicsImageOptions.showFsrTuning("1", 2), "tuning appears at 2x when enabled");
        var adreno = DriverFamilies.Family.ADRENO;
        var mali = DriverFamilies.Family.MALI;
        var xclipse = DriverFamilies.Family.XCLIPSE;
        var unknown = DriverFamilies.Family.UNKNOWN;
        require(DriverFamilies.declared("libvulkan_freedreno_radv.so", "Turnip") == xclipse, "library metadata takes precedence");
        require(DriverFamilies.declared("libvulkan.so", "PanVK for Mali") == mali, "fallback to package name");
        require(DriverFamilies.declared("libnormal.so", "Normal Mesa") == unknown, "whole word family identification");
        require(DriverFamilies.device(true, "sm8550") == adreno, "known Qualcomm family");
        require(DriverFamilies.device(false, "Exynos") == unknown, "do not guess a family from ambiguous SoC");
        require(DriverFamilies.stored("unexpected") == unknown, "unfamiliar stored metadata");
        require(DriverFamilies.mismatch(mali, adreno) && !DriverFamilies.mismatch(adreno, adreno)
                && !DriverFamilies.mismatch(mali, unknown), "hide only known mismatches");
        require(!GraphicsImageOptions.showAmbientStrength(false, "1"), "unsupported ambient occlusion is hidden");
        require(!GraphicsImageOptions.showAmbientStrength(true, "0"), "off hides ambient strength");
        require(GraphicsImageOptions.showAmbientStrength(true, "") &&
                GraphicsImageOptions.showAmbientStrength(true, "1"), "default/enabled ambient strength");
        var profile = java.nio.file.Files.createTempFile("vn-profile-check-", ".test");
        try {
            require(!ShaderCache.isTrainingProfile(profile), "empty file is not training data");
            java.nio.file.Files.write(profile, new byte[524288]);
            require(ShaderCache.isTrainingProfile(profile), "expected training format length");
            java.nio.file.Files.write(profile, new byte[32]);
            require(!ShaderCache.isTrainingProfile(profile), "truncated training data is unavailable");
        } finally {
            java.nio.file.Files.deleteIfExists(profile);
        }
        require(!ShaderCache.isTrainingProfile(profile), "missing training data");
        var resolution = SettingsValues.dimensions(false, 1920, 1080);
        require(resolution.get(0).width() == 0 && resolution.get(0).height() == 0, "automatic");
        require(count(resolution, 1920, 1080) == 1, "1080p already present");
        require(count(SettingsValues.dimensions(false, 2000, 1000), 2000, 1000) == 1, "legacy resolution");
        require(count(SettingsValues.dimensions(false, 2001, 1000), 2001, 1000) == 0, "reject odd resolution");
        require(count(SettingsValues.dimensions(true, 3, 2), 3, 2) == 1, "legacy ratio");
        require(count(SettingsValues.dimensions(true, 1, 1), 1, 1) == 0, "reject invalid ratio");
    }

    private static long count(List<SettingsValues.Dimension> values, int w, int h) {
        return values.stream().filter(c -> c.width() == w && c.height() == h).count();
    }

    private static void sourceLabels() {
        require(SettingsValues.source(false, false, 1, 0, 0) == SettingsValues.Source.APP_DEFAULT,
                "unset profile setting falls back to app default");
        require(SettingsValues.source(false, false, 1, 0, 1) == SettingsValues.Source.PROFILE_SETTING,
                "explicit profile setting comes from that profile even if saved value equals the default");
        require(SettingsValues.source(true, false, 1, 0, 0) == SettingsValues.Source.INHERITED_APP_DEFAULT,
                "game with no override and no profile entry inherits the app default");
        require(SettingsValues.source(true, false, 1, 0, 1) == SettingsValues.Source.INHERITED_PROFILE,
                "game without its own key follows the profile");
        require(SettingsValues.source(true, false, 1, 1, 1) == SettingsValues.Source.GAME_OVERRIDE,
                "an explicit game setting wins even if it is equal to the profile value");
        require(SettingsValues.source(true, true, 1, 0, 1) == SettingsValues.Source.GAME_DEFAULT,
                "title-only frame rate does not inherit profile settings");
        require(SettingsValues.source(true, true, 1, 1, 0) == SettingsValues.Source.GAME_OVERRIDE,
                "a supported explicit title-only setting is a game override");
        require(SettingsValues.source(true, false, 2, 1, 2) == SettingsValues.Source.MIXED_GAME,
                "legacy dimensions can take one component from the game and one from the profile");
        require(SettingsValues.source(true, false, 2, 0, 1) == SettingsValues.Source.MIXED_PROFILE,
                "an inherited dimension can combine a profile and app default");
        require(SettingsValues.source(true, false, 2, 2, 0) == SettingsValues.Source.GAME_OVERRIDE,
                "both dimensions are explicitly set for that game");
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
