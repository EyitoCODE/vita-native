package dev.vitanative.library;

import java.util.Map;

public final class QuickSettingValuesTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        var prior = Map.of("runtime.frame_rate", "0", "fps_overlay", "3", "runtime.input_mode", "auto");
        check(QuickSettingValues.changes(prior, prior).isEmpty(), "unchanged options must not be written");
        var live = QuickSettingValues.changes(prior, Map.of("fps_overlay", "4", "runtime.frame_rate", "0"));
        check(live.equals(Map.of("fps_overlay", "4")), "FPS only uses the new persisted value");
        check(!QuickSettingValues.needsRestart(live), "overlay mode applies live");
        var restart = QuickSettingValues.changes(prior, Map.of("runtime.frame_rate", "60",
                "runtime.input_mode", "pad", "hosted.save_path", "not a preference", "render_scale", "99"));
        check(restart.equals(Map.of("runtime.frame_rate", "60", "runtime.input_mode", "pad")),
                "only known values survive validation");
        check(QuickSettingValues.needsRestart(restart), "timing and input changes require restart");
        check(QuickSettingValues.option("runtime.aspect").accepts("fit"), "fit follows the launcher schema");
        check(QuickSettingValues.option("lsfg").accepts("3"), "ZeroFG retains its launcher value");
        var render = QuickSettingValues.option("render_scale");
        check(render.label().equals("Internal render scale") && render.fallback().equals("1")
                && render.restart() && render.choices().length == 12, "render selection contract unchanged");
        String[] expected = {"960 × 544", "1920 × 1088", "2880 × 1632", "3840 × 2176",
                "4800 × 2720", "5760 × 3264"};
        for (int n = 1; n <= 6; n++) {
            check(render.accepts(Integer.toString(n)), "supported integer render scale");
            check(render.choices()[2*(n-1)].equals(Integer.toString(n))
                    && render.choices()[2*(n-1)+1].equals(n+"× · "+expected[n-1]),
                    "exact nominal Vita target dimensions");
        }
        check(!render.accepts("1920x1080") && !render.accepts("0") && !render.accepts("7"),
                "output dimensions are not render scale values");
        var output = QuickSettingValues.option("output_resolution");
        check(output.accepts("1920x1080") && output.label().equals("Output resolution"),
                "unchanged separate output resolution");
        check(QuickSettingValues.changes(Map.of("render_scale","1"), Map.of("render_scale","2"))
                .equals(Map.of("render_scale","2")), "unchanged persisted scale IDs");
        check(RenderResolution.quickBufferNote(null).contains("nominal")
                && !RenderResolution.quickBufferNote(null).contains("Last render buffer:"),
                "missing telemetry must not invent measured buffer");
        var actual = RenderResolution.unpack((1280L << 32) | 720L);
        check(RenderResolution.quickBufferNote(actual).startsWith("Last render buffer: 1280 × 720.")
                && RenderResolution.quickBufferNote(actual).contains("Output resolution is separate."),
                "observed buffer can differ independently from selected nominal frame");
        check(RenderResolution.unpack(0) == null && RenderResolution.unpack((20000L << 32) | 720L) == null,
                "unavailable or invalid bridge dimensions are not presented");
        System.out.println("Quick menu render scale: six exact nominal targets and measured buffer distinction passed.");
        var exact=QuickSettingValues.exactRenderOption();
        check(exact.restart()&&exact.key().equals("render_target")&&exact.fallback().equals("0x0")
                        &&exact.label().equals(RenderResolution.TRIAL_NAME),
                "new exact target is independent restart-only setting");
        check(java.util.Arrays.asList(exact.choices()).stream().filter(v->v.matches("[0-9]+x[0-9]+")).toList()
                .equals(java.util.List.of("0x0","1200x680","1440x816","1680x952")),"only qualified trial presets exposed");
        for(int i=0;i<exact.choices().length;i+=2)
            check(exact.accepts(exact.choices()[i]),"all trial preset dimensions pass bounds");
        check(exact.accepts("960x544")&&exact.accepts("1920x1080")&&exact.accepts("5760x3264"),
                "bounded exact custom sizes at or above native");
        for(String invalid:new String[]{"0x1080","1920x0","479x272","480x272","720x408","959x544","960x543","5761x3264","5760x3265",
                "01920x1080","1920X1080","1920 x1080","1.5x1.5","-1x1","1x1","99999999999x123"," 1920x1080"})
            check(!exact.accepts(invalid),"invalid exact target rejected: "+invalid);
        for(int width=RenderResolution.MIN_TRIAL_W;width<=RenderResolution.MAX_TARGET_W;width++){
            int h=RenderResolution.lockedHeight(width);
            check(RenderResolution.validTrialTarget(width,h)&&Math.abs(h-width*544.0/960.0)<=0.50000001,"aspect rounded within half pixel");
        }
        check(RenderResolution.lockedHeight(959)==0&&RenderResolution.lockedHeight(5761)==0,"trial lock bound");
        check(RenderResolution.targetValue(RenderResolution.parseTarget("1920x1080")).equals("1920x1080"),"exact nonuniform target roundtrip");
        String title="PCSE99997",prefix="game."+title+".";
        var prefs=new java.util.HashMap<String,Object>();
        prefs.put("render_w",1440);prefs.put("render_h",816);
        check(RenderResolution.requested(prefs,title).equals(new RenderResolution.Size(1440,816))
                && RenderResolution.inherited(prefs,title),"profile pair inheritance");
        prefs.put(prefix+"render_w",1920);
        check(RenderResolution.requested(prefs,title).equals(RenderResolution.LEGACY),"partial local pair must not borrow profile height");
        prefs.put(prefix+"render_h",1080);
        check(RenderResolution.requested(prefs,title).equals(new RenderResolution.Size(1920,1080)),"exact local pair");
        prefs.put(prefix+"render_w",0);prefs.put(prefix+"render_h",0);
        check(RenderResolution.requested(prefs,title).equals(RenderResolution.LEGACY),"explicit integer override defeats inherited target");
        prefs.put(prefix+"render_w",480);prefs.put(prefix+"render_h",272);
        var dormant=RenderResolution.requested(prefs,title);
        check(RenderResolution.dormantTarget(dormant)&&RenderResolution.targetValue(dormant).equals("480x272")
                &&!RenderResolution.isTrialExact(dormant),"old sub-native pair preserved but never requested");
        check(QuickSettingValues.changes(java.util.List.of(exact),Map.of("render_target","480x272"),
                Map.of("render_target","480x272")).isEmpty(),"unmodified dormant pair not rewritten");
        check(QuickSettingValues.changes(java.util.List.of(exact),Map.of("render_target","480x272"),
                Map.of("render_target","0x0")).equals(Map.of("render_target","0x0")),"explicit legacy may replace dormant pair");
        prefs.put(prefix+"render_w","bad");
        check(RenderResolution.requested(prefs,title).equals(RenderResolution.LEGACY),"corrupt local pair fails closed");
        check(QuickSettingValues.changes(java.util.List.of(exact,render),Map.of("render_target","0x0","render_scale","2"),
                Map.of("render_target","1440x816","render_scale","2")).equals(Map.of("render_target","1440x816")),
                "exact request does not rewrite legacy multiplier");
        byte[] fractional="resolution-multiplier: 1.5".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        check(Vita3kSettingsMigration.parse(fractional).isEmpty(),"old runtime does not enable fractional import");
        check(Vita3kSettingsMigration.parse(fractional,true).equals(Map.of("render_w",1440,"render_h",816)),
                "verified exact migration converts exact rational dimensions");
        check(Vita3kSettingsMigration.parse("resolution-multiplier: 2".getBytes(java.nio.charset.StandardCharsets.UTF_8),true)
                .equals(Map.of("render_scale",2,"render_w",0,"render_h",0)),"integer migration clears exact override as one pair");
        check(Vita3kSettingsMigration.parse("resolution-multiplier: 0.5".getBytes(java.nio.charset.StandardCharsets.UTF_8),true).isEmpty(),
                "trial migration does not create an unsupported sub-native request");
        check(Vita3kSettingsMigration.parse("resolution-multiplier: 1.333".getBytes(java.nio.charset.StandardCharsets.UTF_8),true).isEmpty(),
                "nonintegral migrated dimensions not guessed");
        check(Vita3kSettingsMigration.parse("resolution-multiplier: 1.5\nresolution-multiplier: 2".getBytes(java.nio.charset.StandardCharsets.UTF_8),true).isEmpty(),
                "duplicate input drops complete render pair");
        check(SettingsResetPlan.related("render_w").equals(java.util.List.of("render_w","render_h")),"reset exact pair grouped");
        System.out.println("Fractional trial: three qualified presets, 4801 aspect widths, dormant stored pair and legacy fallback, migration and reset PASS.");
        // Representative 1920x1080 at density 3 = 640x360 dp; actual layout
        // excludes 24dp panel padding and any device-safe insets.
        int panel = GameSettingsPanePolicy.panelWidthDp(640, 346, 2);
        int interior = panel - 24;
        int rail = GameSettingsPanePolicy.railDp(interior, 1f);
        check(panel >= 540 && panel <= 589 && GameSettingsPanePolicy.twoPane(interior, 1f)
                && interior - rail - GameSettingsPanePolicy.GAP_DP >= 370,
                "landscape handheld: category rail leaves dominant options width");
        int wider = GameSettingsPanePolicy.panelWidthDp(960, 480, 2);
        check(wider >= 760 && wider <= 883, "wide landscape expands the settings surface");
        check(GameSettingsPanePolicy.panelWidthDp(360, 299, 2) == 299
                && !GameSettingsPanePolicy.twoPane(275, 1f), "narrow portrait keeps stacked navigation");
        check(!GameSettingsPanePolicy.twoPane(439, 1f) && GameSettingsPanePolicy.twoPane(440, 1f),
                "safe interior breakpoint");
        check(!GameSettingsPanePolicy.twoPane(interior, 1.5f), "accessibility text falls back safely");
        var cross = GameSettingsPanePolicy.Cross.class;
        check(GameSettingsPanePolicy.crossing(true, false, true, true, false, false)
                == GameSettingsPanePolicy.Cross.OPTIONS, "right enters options");
        check(GameSettingsPanePolicy.crossing(true, true, false, false, true, false)
                == GameSettingsPanePolicy.Cross.CATEGORIES, "left at options boundary returns to category");
        check(GameSettingsPanePolicy.crossing(true, true, false, false, true, true)
                == GameSettingsPanePolicy.Cross.NONE, "local left control is retained");
        check(GameSettingsPanePolicy.crossing(false, false, true, true, false, false)
                == GameSettingsPanePolicy.Cross.NONE, "stacked navigation unchanged");
        check(GameSettingsPanePolicy.crossing(true, false, false, true, false, false)
                == GameSettingsPanePolicy.Cross.NONE, "vertical rail navigation uses Android defaults");
    }
}
