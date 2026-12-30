package dev.vitanative.library;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Local settings search descriptors. Tags are mapped to the actual existing controls,
 * not to an independent settings editor that could bypass scope/capability checks. */
final class SettingsSearchIndex {
    record Entry(String section, int page, String tag, String title, String aliases, String description,
                 boolean global, boolean game) {}
    record Hit(Entry entry, boolean game) {}
    private SettingsSearchIndex() {}

    private static Entry preference(String section,int page,String key,String title,String aliases,String detail,boolean global,boolean game) {
        return new Entry(section,page,"preference:"+key,title,aliases,detail,global,game);
    }
    private static Entry action(String section,int page,String title,String aliases,String detail,boolean global,boolean game) {
        return new Entry(section,page,"action."+title,title,aliases,detail,global,game);
    }
    private static Entry library(int page,String title,String aliases,String description) {
        return new Entry("LIBRARY",page,"library.setting."+title,title,aliases,description,true,false);
    }

    private static final List<Entry> MANUAL = List.of(
        preference("CONSOLE",0,"launch","When you press Play","launch startup game action","Choose how a game opens when you press Play.",true,true),
        preference("GRAPHICS",0,"render_scale","Internal render resolution","resolution scale upscaling native 1x 2x pixels","Change the internal rendering resolution; higher values increase GPU load.",true,true),
        preference("GRAPHICS",0,RenderResolution.TARGET_W,RenderResolution.TRIAL_NAME,"fractional custom resolution 720p 1080p 1.5x width height pixels","Request at-or-above-native nominal dimensions on the internal trial renderer; eligible passes vary and restart is required.",true,true),
        preference("GRAPHICS",0,"graphics_accuracy","Graphics accuracy","accuracy precision compatibility fast rendering","Trade rendering precision against performance where supported.",true,true),
        preference("GRAPHICS",0,"scale_filter","Image scaling filter","bilinear nearest bicubic spatial upscaling","Choose how the final image is scaled to the display.",true,true),
        preference("GRAPHICS",0,"post_aa","Anti-aliasing","aa fxaa msaa jagged edges smoothing","Choose extra edge smoothing when supported by the runtime.",true,true),
        preference("GRAPHICS",2,"exact_half","Exact half precision","accuracy shader precision force exact","Use exact half-precision rendering where supported.",true,true),
        preference("GRAPHICS",1,"fps_overlay","FPS overlay","hud counter performance frametime statistics","Show frame-rate and performance information during gameplay.",true,true),
        preference("GRAPHICS",1,"hud_position","Overlay position","hud overlay corner","Choose where the performance overlay appears.",true,true),
        preference("GRAPHICS",1,"hud_size","Overlay size","hud overlay text scale","Adjust the overlay's on-screen size.",true,true),
        preference("GRAPHICS",1,"hud_opacity","Overlay opacity","hud transparency alpha","Adjust overlay visibility.",true,true),
        preference("GRAPHICS",1,"hud_color","Overlay color","hud colour","Change the overlay color presentation.",true,true),
        preference("GRAPHICS",1,"frame_cap_fps","Maximum game FPS","fps limit cap timing 30 60 target","Set a verified maximum guest frame rate for this title.",false,true),
        preference("GRAPHICS",1,"frame_pacing","Frame pacing","vsync wait vblank immediate frame timer","Choose the supported guest frame pacing policy.",true,true),
        preference("GRAPHICS",1,"frame_precision","Frame timing precision","timer precision vblank low latency","Adjust guest frame-wait precision where supported.",true,true),
        preference("GRAPHICS",1,"dynamic_min","Dynamic resolution bounds","minimum maximum dynamic render resolution","Review the minimum and maximum scale together.",true,true),
        preference("GRAPHICS",1,"dynamic_recovery_seconds","Dynamic resolution recovery","recovery delay seconds adaptation","Set the delay before raising render resolution after recovery.",true,true),
        preference("GRAPHICS",1,"protect_text","Protect HUD and subtitles","interpolation text artifacts","Skip interpolation when text changes near screen edges.",true,true),
        preference("GRAPHICS",1,"zero_scale","ZeroFG interpolation resolution","zerofg quality scale","Lower the resolution used to generate intermediate frames to reduce GPU work.",true,true),
        preference("GRAPHICS",1,"fg_flow","Lossless Scaling motion resolution","motion estimation flow","Choose how much detail to use when estimating motion between frames.",true,true),
        preference("GRAPHICS",1,"fg_cuts","Scene change detection","cuts interpolation transitions","Skip generated frames during abrupt changes of scene.",true,true),
        preference("GRAPHICS",0,"fsr_input","FSR input scale","fidelityfx super resolution upscaling","Choose the rendering scale used before FSR upscaling.",false,true),
        preference("GRAPHICS",0,"fsr_sharp","FSR sharpening","fidelityfx clarity upscaling","Adjust how strongly FSR sharpens upscaled edges.",false,true),
        new Entry("GRAPHICS",1,"hud.metrics","Overlay metrics","hud full counters frame time fps","Choose which counters appear in the Full overlay.",true,true),
        preference("GRAPHICS",1,"fg_output_cap","Frame generation output cap","generated fps limit output","Limit generated display-frame output where supported.",true,true),
        preference("GRAPHICS",1,"dynamic_scale","Dynamic resolution target","adaptive resolution target fps drs","Let supported runtime rendering adjust scale toward a frame-rate target.",true,true),
        preference("GRAPHICS",1,"dynamic_speed","Dynamic resolution response","drs recovery adaptation speed","Choose how quickly dynamic resolution responds to load.",true,true),
        new Entry("GRAPHICS",2,"gpu-driver-picker","Select GPU driver","vulkan system custom turnip adreno mali driver","Choose the GPU driver for the next compatible launch.",true,true),
        preference("GRAPHICS",3,"texture_budget","GPU texture memory budget","vram memory texture cache gpu budget","Limit the requested texture-cache budget to balance memory use and performance.",true,true),
        preference("GRAPHICS",3,"cpu_hint","CPU scheduling","cpu performance core affinity scheduler","Choose the supported CPU scheduling policy.",true,true),
        preference("GRAPHICS",3,"cpu_priority","CPU priority","thread scheduler priority","Adjust runtime scheduling priority where supported.",true,true),
        preference("GRAPHICS",3,"workers_total","Total worker limit","threads multicore parallel workers cpu","Limit total runtime worker concurrency.",true,true),
        preference("GRAPHICS",3,"render_workers","Render workers","render threads cpu","Choose how many render workers may run.",true,true),
        preference("GRAPHICS",3,"compile_workers","Compile workers","shader compile threading","Choose how many compile workers may run.",true,true),
        preference("GRAPHICS",3,"task_async","Asynchronous tasks","async workers parallel","Choose the supported asynchronous task policy.",true,true),
        preference("GRAPHICS",3,"shader_warmup","Shader warm-up","shader cache startup stutter","Choose shader warm-up behavior for compatible builds.",true,true),
        preference("GRAPHICS",3,"pipelines","Vulkan pipeline precompilation","pipeline shader cache precompile stutter","Choose when compatible Vulkan pipelines are prepared.",true,true),
        preference("GRAPHICS",3,"pipeline_intensity","Pipeline precompilation intensity","pipeline workers precompile","Adjust pipeline preparation intensity.",true,true),
        preference("GRAPHICS",3,"pipeline_startup","Pipeline startup policy","pipeline startup compile cache","Choose startup pipeline preparation behavior.",true,true),
        preference("GRAPHICS",3,"guest_lto","Compiler optimization","lto recompile optimizer","Set the compiler optimization policy for supported builds.",true,true),
        preference("GRAPHICS",3,"guest_profile","Profile-guided optimization","pgo compiler profiling","Choose profile-guided compiler optimization where available.",true,true),
        preference("GRAPHICS",3,"shader_build","Build-time shaders","shader precompile build","Choose whether supported shaders are prepared at build time.",true,true),
        preference("GRAPHICS",1,"fg_multiplier","Output multiplier","frame generation zero fg lossless interpolation multiplier","Set the requested generated-frame output multiplier.",true,true),
        preference("GRAPHICS",1,"fg_quality","Interpolation quality","frame generation quality","Balance interpolation fidelity and device load.",true,true),
        preference("GRAPHICS",1,"adaptive_fg","Frame generation pacing","adaptive interpolation pacing","Choose how generated frames are paced.",true,true),
        new Entry("GRAPHICS",1,"frame-generation-engine","Frame generation engine","zero fg lossless scaling interpolation fps","Choose an available frame-generation engine.",true,true),
        action("CONTROLS",1,"Optional gameplay hotkeys","shortcut pause resume screenshot clip recenter","Configure optional host actions for gameplay.",true,true),
        preference("CONTROLS",1,QuickMenuActivation.MASK,"Quick menu activation methods","back swipe touch controller keyboard menu","Choose which host inputs open the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuActivation.CHORD,"Controller combination","menu chord guide r3 button shortcut","Choose the controller combination used for the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuActivation.KEY,"Keyboard shortcut key","F10 F11 quick menu keyboard","Choose the keyboard key used to open the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuAppearance.SIDE,"Quick Settings side","menu drawer position","Choose the side of the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuAppearance.WIDTH,"Quick Settings width","menu drawer width","Choose the width of the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuAppearance.OPACITY,"Quick Settings opacity","menu drawer transparency","Choose the transparency of the quick menu.",true,true),
        preference("CONTROLS",1,QuickMenuAppearance.BLUR,"Quick Settings blur","menu blur background","Choose whether the quick menu blurs its background.",true,true),
        action("CONTROLS",5,"Preset 1","controller layout slot gamepad mapping","Save or review controller bindings in profile slot 1.",true,true),
        action("CONTROLS",5,"Preset 2","controller layout slot gamepad mapping","Save or review controller bindings in profile slot 2.",true,true),
        action("CONTROLS",5,"Preset 3","controller layout slot gamepad mapping","Save or review controller bindings in profile slot 3.",true,true),
        action("CONTROLS",5,"Advanced controller layouts","gamepad controller remap trigger sensitivity stick swap chord","Review model-specific bindings, tuning and controller layouts.",true,true),
        action("CONTROLS",5,"Map by pressing a button","button mapping capture gamepad","Capture a controller input and review conflicts before applying.",true,true),
        action("CONTROLS",5,"Review controller mappings","input test shared buttons","Review Android-reported input and controller mapping.",true,true),
        action("CONTROLS",2,"Touch, virtual layout and motion","touchpad front rear touchscreen virtual buttons layout gyro vibration keyboard mouse","Configure touch zones, virtual controls and motion settings.",true,true),
        preference("CONTROLS",2,"touch_controls","Show on-screen buttons","touch osb overlay virtual controller","Show or hide touch controls in supported runtimes.",true,true),
        preference("CONTROLS",2,"rear_speed","Rear speed multiplier","rear touch speed","Adjust rear-touch cursor speed.",true,true),
        preference("CONTROLS",2,"rear_axis","Rear cursor axes","rear touch invert axis","Choose rear-touch cursor axis behavior.",true,true),
        preference("CONTROLS",4,"gyro_calibrate","Calibrate gyro at launch","motion gyro calibration recenter","Calibrate controller motion when a supported launch starts.",true,true),
        preference("SCREENS",0,"game_display","Game launch display","external display monitor hdmi screen","Choose the display used for compatible game launches.",true,true),
        new Entry("SCREENS",0,"orientation:"+OrientationPolicy.LIBRARY,"Library orientation","portrait landscape rotation","Choose the launcher orientation.",true,false),
        new Entry("SCREENS",0,"orientation:"+OrientationPolicy.GAMEPLAY,"Gameplay orientation","portrait landscape rotate screen","Choose the orientation used by hosted gameplay.",true,true),
        new Entry("SCREENS",1,"dimensions.ratio","Custom aspect ratio","widescreen aspect ratio 16:9 4:3","Choose a custom picture ratio where the runtime supports it.",true,true),
        new Entry("GRAPHICS",0,"dimensions.output","Output resolution","screen resolution display size","Choose compatible output dimensions.",true,true),
        preference("SCREENS",1,"screen_pos_x","Picture horizontal position","screen offset x picture pan","Adjust the horizontal position of the image.",true,true),
        preference("SCREENS",1,"screen_pos_y","Picture vertical position","screen offset y picture pan","Adjust the vertical position of the image.",true,true),
        preference("SCREENS",1,"screen_zoom","Picture zoom","screen scaling zoom","Adjust the size of the presented image.",true,true),
        library(0,"Vita Native storage","internal external sd card backup storage","Review the selected storage location."),
        library(0,"Manage linked folders","link source folder game apk dlc","Review, replace or disconnect manually linked folders."),
        library(0,"Refresh library","refresh catalog rescan","Scan linked sources without rebuilding games."),
        library(2,"Review temporary files and caches","cleanup cache free disk space","Review temporary data and rebuildable caches before removing anything."),
        library(2,"Find duplicate files","duplicates storage apk pkg","Review duplicate files before removal."),
        new Entry("TROPHIES",0,"library.setting.Notification settings","Trophy notifications","popups unlock location duration vibration volume","Configure trophy notices for this profile.",true,false),
        new Entry("TROPHIES",0,"library.setting.Trophy sounds","Trophy sounds","achievement chime platinum gold silver bronze","Choose or preview trophy sound cues.",true,false),
        action("SAVES",0,"Auto-match save ZIP","import save data backup zip","Review a compatible title-bound save archive.",true,false),
        action("SAVES",0,"Auto-match save folder","import save folder backup","Review a compatible save folder.",true,false),
        library(1,"Continue builds during gameplay","play pause background","Allow new builds to continue at lower priority during hosted gameplay."),
        library(1,"Build schedule","overnight time window queue","Choose when new builds may start."),
        library(1,"Start time","build schedule start","Choose the beginning of the build window."),
        library(1,"End time","build schedule end","Choose the end of the build window."),
        library(1,"Build result alerts","notification finished failed build","Choose whether Android posts a build-result notification."),
        library(1,"Build complete","success alert play notification","Notify when a background build succeeds."),
        library(1,"Build failed","compiler failure retry alert notification","Notify when a background build fails."),
        library(1,"Progress sounds and vibration","notification channel pause ongoing","Change ongoing build alert behavior in Android."),
        library(1,"Result sounds and vibration","notification channel completed failed","Change result alerts in Android."),
        library(0,"Link game files","add folder external package source","Link one game package or extracted game folder."),
        library(1,"Review interrupted builds","build failure recovery queue","Review interrupted jobs without modifying playable files."),
        library(3,"Achievement sound","trophies audio chime notification","Review unlock-cue settings for the active profile."),
        action("LIBRARY",4,"Reset shared build and language settings","reset default app language build notification schedule","Reset reviewed shared app options separately.",true,false),
        action("LIBRARY",4,"Reset a single setting","reset restore defaults individual","Review one saved profile setting before removing its override.",true,false),
        action("LIBRARY",4,"Reset all app settings for this profile","factory defaults reset everything","Reset recognized profile and game setting overrides without removing progress.",true,false),
        new Entry("APP",0,"app-interface-language","App interface language","language locale english german deutsch system","Choose the Android launcher interface language.",true,false),
        new Entry("CONTROLS",0,"accessibility."+LibraryNavigation.SPEED,"Controller navigation speed","dpad hold repeat","Set how fast focus moves when you hold a direction.",true,false),
        new Entry("CONTROLS",0,"accessibility."+LibraryControllerPrompts.MODE,"Controller prompts","button hints visibility","Choose when navigation hints appear in the library.",true,false),
        new Entry("CONTROLS",0,"accessibility."+LibraryControllerPrompts.FAMILY,"Controller symbol style","xbox playstation nintendo icons","Choose which controller symbols the library shows.",true,false),
        new Entry("CONTROLS",0,"accessibility."+LibraryControllerPrompts.SIZE,"Controller prompt size","hints scale","Change the size of controller hints.",true,false),
        new Entry("CONTROLS",0,"accessibility."+LibraryControllerPrompts.OPACITY,"Controller prompt opacity","hints transparency","Change how visible controller hints are.",true,false),
        new Entry("APP",1,"library.scaling","Library scaling","grid columns spacing margin toolbar","Adjust grid columns, spacing and the size of library controls.",true,false),
        new Entry("APP",1,"library.theme","Library theme","amoled accent tint opacity colors colours","Choose library colors, contrast and panel appearance.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.COLOURBLIND,"Colourblind indicators","color blind status badges","Add non-colour cues to library status badges.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.TRANSPARENCY,"Reduce transparency","contrast blur background","Use more opaque library panels to improve readability.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.FOCUS_WIDTH,"Focus border width","highlight thickness selection","Adjust the border around the focused item.",true,false),
        new Entry("APP",1,"accessibility."+LibraryOneHanded.KEY,"One-handed controls","reach left right hand","Choose which side is easier to reach with one hand.",true,false),
        new Entry("APP",1,"accessibility."+LibraryNoticeDuration.KEY,"Notice duration","toast message timeout","Set how long library messages stay visible.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAnimations.MASTER,"Library animations","motion effects","Allow library transitions when reduced motion is off.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAnimations.SCROLL,"Scroll animations","motion scrolling","Animate library scrolling when motion is enabled.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAnimations.MENU,"Menu animations","motion panels","Animate library menus when motion is enabled.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAnimations.LAUNCH,"Launch animations","motion startup","Animate the transition into a game.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAnimations.SPEED,"Animation speed","motion duration","Set the speed of enabled library transitions.",true,false),
        library(2,"Move a PKG or APK","storage transfer copy","Verify the copy before removing the original file."),
        action("APP",1,"Library sounds and vibration","haptics feedback audio","Choose feedback for library actions and game launches.",true,false),
        action("CONTROLS",3,"Set both dead zones","sticks drift analog analogue","Set the same dead zone on both sticks.",true,true),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.TEXT_SIZE,"App text size","font accessibility text scale","Adjust launcher text size.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.CONTRAST,"High contrast","accessibility contrast visibility","Adjust launcher contrast.",true,false),
        new Entry("APP",1,"accessibility."+LibraryAccessibility.MOTION,"Reduced motion","animation accessibility motion","Reduce nonessential launcher animation.",true,false),
        action("APP",0,"Open Android app info","permissions android system storage app","Open the Android app information screen.",true,false),
        action("HELP",0,"Step-by-step setup","offline help tutorial faq guide","Open the guided setup walkthrough.",true,false),
        action("HELP",1,"Copy bug report template","support issue crash help","Copy an empty report template without sending anything.",true,false),
        action("DEVELOPER",0,"Device hardware and graphics","device hardware vulkan gpu cpu ram report","Inspect the local hardware report.",true,false),
        action("DEVELOPER",0,"Game compatibility check","readiness build launch compatibility","Review local game readiness without launching.",true,true),
        action("DEVELOPER",0,"Storage diagnostics","folder grant free space storage migration","Review local storage readiness.",true,false),
        action("DEVELOPER",0,"Hosted storage breakdown","cache saves dlc size storage","Measure hosted storage and active-profile progress.",true,true),
        action("DEVELOPER",0,"Verify firmware","pup zip firmware validate modules","Validate installed firmware modules without changing them.",true,false),
        action("DEVELOPER",0,"Complete diagnostics report","export device report crash diagnostic","Preview and export local hardware and runtime information.",true,true),
        action("DEVELOPER",0,"Recent crash report","crash logs errors report","Review redacted local exit history.",true,true),
        action("DEVELOPER",1,"Packaged runtime and compiler","zig python sdl native toolkit","Review packaged runtime and compiler capabilities.",true,false),
        action("ABOUT",0,"Updates","update apk check release version","Check GitHub releases manually.",true,false),
        action("ABOUT",0,"Changelog","what changed release notes version","Read release information.",true,false),
        action("ABOUT",0,"Credits and licenses","license source developers open source gpl","Review source licenses and developer credits.",true,false),
        action("ABOUT",0,"Privacy","analytics telemetry data export","Review privacy and local diagnostic behavior.",true,false),
        action("ABOUT",4,"Read bundled changelog","release history offline notes","Read development changelog without connecting.",true,false)
    );

    record Field(String tag, int label, String aliases, String description) {
        Entry entry(String title) { return new Entry("APP", 1, tag, title, aliases, description, true, false); }
    }

    static final List<Field> APPEARANCE = List.of(
            new Field("library.theme.mode", R.string.library_theme_mode, "light dark amoled system theme",
                    "Choose a fixed palette or follow the system appearance."),
            new Field("library.theme.accent", R.string.library_theme_accent, "accent color highlight rgb hex",
                    "Enter a six-digit hex colour for highlights and selected controls."),
            new Field("library.theme.tint", R.string.library_theme_tint, "background color tint rgb hex",
                    "Enter a six-digit hex colour to tint library surfaces."),
            new Field("library.theme.opacity", R.string.library_theme_opacity, "opacity transparency opaque panel",
                    "Lower the percentage to show more of the background through panels."),
            new Field("library.scaling.interface", R.string.library_scaling_interface, "interface scale zoom ui",
                    "Adjust the size of library controls. Auto follows the available screen space."),
            new Field("library.scaling.text", R.string.library_accessibility_text, "font text size readability",
                    "Enlarge library text independently of the interface scale."),
            new Field("library.scaling.toolbar", R.string.library_scaling_toolbar, "toolbar buttons height size",
                    "Choose how much space each toolbar button occupies."),
            new Field("library.scaling.spacing", R.string.library_scaling_spacing, "cover gap spacing padding",
                    "Set the space between neighbouring covers."),
            new Field("library.scaling.columns", R.string.library_scaling_columns, "grid columns covers per row",
                    "Choose how many covers fit across one row. Auto adapts to the screen."),
            new Field("library.scaling.margin", R.string.library_scaling_margin, "screen margins edge inset",
                    "Leave space around the outside of the library grid."));

    static List<Entry> manual() { return MANUAL; }

    static String descriptionForTag(String tag) {
        for (Entry entry : MANUAL) if (entry.tag().equals(tag)) return entry.description();
        return "";
    }

    static String descriptionForTitle(String title) {
        for (Entry entry : MANUAL) if (entry.title().equalsIgnoreCase(title)) return entry.description();
        return "";
    }

    static Entry runtime(String section,int page,String key,String label,String group) {
        return new Entry(section,page,"runtime."+key,label,key.replace('_',' ')+" "+group+" "+alternative(key),
                description("runtime."+key,label),true,true);
    }

    static String alternative(String key) {
        return switch (key) {
            case "present_mode" -> "vsync vertical sync adaptive immediate fifo";
            case "frames_in_flight" -> "frame queue latency triple double buffering";
            case "anisotropy" -> "anisotropic af texture filtering";
            case "texture_lod_bias" -> "mipmap lod texture sharpness";
            case "frame_rate" -> "fps frame limit timing 30 60";
            case "audio_buffers" -> "sound latency crackle buffer";
            case "volume", "audio_master_volume" -> "sound loudness gain mute";
            case "input_mode" -> "controller touchscreen keyboard gamepad";
            case "gyro" -> "gyroscope motion sensor tilt";
            case "aspect_ratio" -> "widescreen picture ratio";
            case "perf_log" -> "diagnostic performance log csv fps";
            default -> key.replace('_',' ');
        };
    }

    /** Short persistent subtitle for runtime and choice rows, not an expandable help pane. */
    static String description(String key,String label) {
        for (Entry e : manual()) if (e.tag().equals("preference:"+key)) return e.description();
        String name = key.startsWith("runtime.") ? key.substring(8) : key;
        if (name.startsWith("pad_bind_")) return "Choose which controller input performs this Vita action.";
        if (name.startsWith("bind_")) return "Choose the keyboard key for this Vita action.";
        if (name.startsWith("stick_") && name.endsWith("_dead")) return "Ignore small stick movement near the center to reduce drift.";
        if (name.startsWith("stick_") && name.endsWith("_sens")) return "Adjust how strongly the selected stick responds.";
        return switch (name) {
            case "present_mode" -> "Choose how frames are presented; trade latency against tearing and pacing.";
            case "frames_in_flight" -> "Adjust queued frames between the guest and display.";
            case "anisotropy" -> "Improve texture detail at oblique angles at a potential GPU cost.";
            case "texture_lod_bias" -> "Adjust mipmap detail; excessive sharpness can shimmer.";
            case "shadow_filter" -> "Choose filtering for supported game shadows.";
            case "full_res_world" -> "Use full-resolution world effects where supported; may reduce performance.";
            case "ssao", "ssao_strength" -> "Adjust supported scene ambient occlusion effects.";
            case "fsr" -> "Choose supported image upscaling behavior.";
            case "perf_log" -> "Record optional local frame and performance measurements.";
            case "frame_rate" -> "Choose a verified guest timing option for this title.";
            case "game_lang" -> "Select a supported in-game language independently of the app.";
            case "volume", "audio_master_volume" -> "Adjust sound gain without changing Android system volume.";
            case "audio_buffers", "audio_device_frames" -> "Balance audio buffering against latency and dropouts.";
            case "audio_sync_trim_ms" -> "Adjust requested audio/video timing offset.";
            case "audio_stretch" -> "Allow small optional timing corrections; may affect sound.";
            case "audio_output_device" -> "Choose a supported output or follow Android's default route.";
            case "controller_layout" -> "Choose the Vita layout offered by the supported game.";
            case "fov" -> "Adjust supported camera field of view.";
            case "view_distance", "scenery_detail", "character_detail" -> "Adjust supported scene detail and rendering workload.";
            case "skip_mission_intros" -> "Skip supported mission introduction sequences.";
            case "online" -> "Enable supported guest online features for the next launch.";
            case "save_dialog" -> "Choose supported save-dialog behavior.";
            case "input_mode" -> "Choose how supported games receive input.";
            case "shoulder_buttons" -> "Choose the default controller buttons for Vita L and R.";
            case "touch_cursor_speed" -> "Adjust the virtual touch cursor movement speed.";
            case "osb_size" -> "Adjust the on-screen control size.";
            case "gyro" -> "Choose simulation or available controller motion input.";
            case "gyro_pose", "gyro_sens" -> "Tune supported controller motion behavior.";
            case "camera" -> "Choose a simulated Vita camera source.";
            case "mouse_look", "raw_look" -> "Choose mouse-look behavior for compatible games.";
            case "mouse_sens" -> "Adjust mouse-look sensitivity.";
            case "mouse_invert" -> "Reverse vertical mouse-look movement.";
            case "aspect" -> "Choose how the game picture fits the display.";
            case "aspect_ratio" -> "Choose the compatible picture aspect ratio.";
            case "hud_layout" -> "Choose the HUD layout for supported picture modes.";
            case "menu_lang" -> "Choose the language used by compatible in-game Quick Settings.";
            case "sharpen" -> "Adjust supported spatial sharpening.";
            case "audio_mute", "audio_master_mute" -> "Mute the selected audio scope without changing saved gain.";
            default -> "Adjust " + label.toLowerCase(Locale.ROOT) + " for compatible launches.";
        };
    }

    static List<Hit> search(List<Hit> source,String query,int filter) {
        String normalized = HelpCatalog.normalize(query == null ? "" : query.substring(0, Math.min(query.length(),128)));
        if (normalized.isEmpty()) return List.of();
        String[] terms=normalized.split(" +");
        record Match(Hit hit,int score) {}
        var matches=new ArrayList<Match>();
        for (Hit hit:source) {
            if (filter==1 && hit.game() || filter==2 && !hit.game()) continue;
            Entry entry=hit.entry();
            String title=HelpCatalog.normalize(entry.title());
            String aliases=HelpCatalog.normalize(entry.aliases()+" "+entry.section());
            String details=HelpCatalog.normalize(entry.description());
            int points=0;boolean found=true;
            for(String term:terms) {
                if(title.contains(term)) points+=8;
                else if(aliases.contains(term)) points+=4;
                else if(details.contains(term)) points++;
                else { found=false; break; }
            }
            if(found) matches.add(new Match(hit,points+(title.contains(normalized)?12:0)));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed());
        return matches.stream().map(Match::hit).collect(StreamLists.immutable());
    }
}
