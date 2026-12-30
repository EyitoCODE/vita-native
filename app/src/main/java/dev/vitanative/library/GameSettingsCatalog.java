package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.Bundle;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Scoped sidebar catalog, built in the main process from the same approved
 * runtime schema and bounded launcher values, not arbitrary preference keys. */
final class GameSettingsCatalog {
    static final String OPTIONS="sidebar_options_v1";
    static final int MAX_OPTIONS=200;
    private final LinkedHashMap<String,QuickSettingValues.Option> options=new LinkedHashMap<>();
    private final Context context;
    private final HostedBuild build;
    private final SharedPreferences prefs;
    private final String prefix;
    private final boolean isolated;
    private final Set<String> features;
    private final String launch;

    GameSettingsCatalog(Context c,HostedBuild b,SharedPreferences p,boolean isolated) {
        context=c;build=b;prefs=p;prefix="game."+b.titleId+".";this.isolated=isolated;
        features=features(c);
        launch=launch(c,b);
        for(var o:QuickSettingValues.OPTIONS) if(!isolated||o.hudOnly()) {
            if (!isolated && NativeRenderSettings.supportsExact(c) && "render_scale".equals(o.key())) {
                add(new QuickSettingValues.Option(o.tab(),o.key(),"Legacy render multiplier",o.fallback(),o.restart(),o.choices()));
                add(QuickSettingValues.exactRenderOption());
            } else add(o);
        }
        if(isolated)return;
        launcherOptions();
        runtimeOptions();
        if(options.size()>MAX_OPTIONS)throw new IllegalStateException("Too many settings");
    }

    List<QuickSettingValues.Option> options(){return List.copyOf(options.values());}
    QuickSettingValues.Option option(String key){return options.get(key);}
    private void add(QuickSettingValues.Option o){options.putIfAbsent(o.key(),o);}
    private void choice(String tab,String key,String label,int fallback,String... names){
        indexed(tab,key,label,fallback,1,names);
    }
    private void indexed(String tab,String key,String label,int fallback,int first,String... names){
        var pairs=new ArrayList<String>();
        for(int i=0;i<names.length;i++){pairs.add(Integer.toString(first+i));pairs.add(names[i]);}
        add(new QuickSettingValues.Option(tab,key,label,Integer.toString(fallback),true,pairs.toArray(new String[0])));
    }
    private void range(String tab,String key,String label,int fallback,int low,int high,int step,String suffix){
        var pairs=new ArrayList<String>();
        for(int n=low;n<=high;n+=step){pairs.add(Integer.toString(n));pairs.add(n+suffix);}
        if(!pairs.contains(Integer.toString(fallback))){pairs.add(Integer.toString(fallback));pairs.add(fallback+suffix);}
        add(new QuickSettingValues.Option(tab,key,label,Integer.toString(fallback),true,pairs.toArray(new String[0])));
    }
    private void labels(String tab,String key,String label,int fallback,String[] labels){
        indexed(tab,key,label,fallback,1,java.util.Arrays.copyOfRange(labels,1,labels.length));
    }
    private void offset(String key,String label){
        var pairs=new ArrayList<String>();
        for(int n=-100;n<=100;n+=10){pairs.add(Integer.toString(n+101));pairs.add(n==0?"Centered":n+"%");}
        add(new QuickSettingValues.Option("Display",key,label,"101",true,pairs.toArray(new String[0])));
    }
    private void launcherOptions(){
        add(new QuickSettingValues.Option("Display",OrientationPolicy.GAMEPLAY,"Game orientation","LANDSCAPE",true,
                "LANDSCAPE","Landscape","PORTRAIT","Portrait","AUTOMATIC","Automatic","REVERSE_LANDSCAPE","Reverse landscape"));
        indexed("Display","game_display","Game launch display",0,0,"Let Android choose","Prefer external display");
        if(ScreenFit.available(context)||GraphicsImageOptions.fromLaunch(launch).aspect())
            add(new QuickSettingValues.Option("Display","screen_ratio","Custom aspect ratio","0x0",true,
                "0x0","Use aspect preset","4x3","4:3","16x10","16:10","16x9","16:9","21x9","21:9","32x9","32:9"));
        if(ScreenFit.available(context)){
            range("Display","screen_zoom","Picture zoom",100,50,200,5,"%");
            offset("screen_pos_x","Horizontal picture position");
            offset("screen_pos_y","Vertical picture position");
        }
        var drivers=new GpuDrivers(context);
        var driverChoices=new ArrayList<String>();
        driverChoices.add("");driverChoices.add("System GPU driver");
        if(DriverLaunchRecovery.loaderAvailable(context)){
            for(var d:drivers.all())if(!drivers.mismatch(d)&&DriverLaunchRecovery.validRevision(d.revision())
                    &&d.uri().length()<=2048&&driverChoices.size()<130){
                driverChoices.add(d.uri());driverChoices.add(d.label()+" - "+drivers.compatibility(d));
            }
        }
        add(new QuickSettingValues.Option("Graphics","driver_uri","GPU driver","",true,driverChoices.toArray(new String[0])));
        choice("Graphics","post_aa","Anti-aliasing",AntiAliasing.ORIGINAL,"Off","FXAA","Original");
        if(ImageScaling.available(context))choice("Graphics","scale_filter","Image scaling",1,"Native","Nearest","Bilinear","Bicubic","FSR1");
        if(GraphicsAccuracy.fastAvailable(context))choice("Graphics","graphics_accuracy","Rendering accuracy",1,"Balanced","Accurate","Fast");
        else choice("Graphics","graphics_accuracy","Rendering accuracy",1,"Balanced","Accurate");
        choice("Graphics","exact_half","Force exact shader precision",1,"Off","On");
        if(allowed("fsr","fsr")){
            choice("Graphics","fsr_input","Temporal FSR input scale",1,"Game setting","Quality (one scale lower)","Performance (half scale)");
            choice("Graphics","fsr_sharp","Temporal FSR sharpening",1,"Game setting","Off","Light","Medium","Strong");
        }
        indexed("Performance","dynamic_scale","Dynamic resolution target",1,1,
                NativeRenderSettings.supportsExtended(context)?new String[]{"Off","30 FPS","60 FPS","40 FPS","45 FPS","90 FPS","120 FPS","Custom"}
                :new String[]{"Off","30 FPS","60 FPS"});
        if(NativeRenderSettings.supportsExtended(context)){
            range("Performance","dynamic_custom_fps","Custom dynamic target",60,15,240,5," FPS");
            choice("Performance","dynamic_speed","Dynamic response",2,"Slow","Balanced","Fast");
            range("Performance","dynamic_recovery_seconds","Recovery delay",5,0,60,5," s");
        }
        if(NativeRenderSettings.supportsBounds(context)){
            range("Performance","dynamic_min","Minimum render scale",1,1,6,1,"x");
            indexed("Performance","dynamic_max","Maximum render scale",0,0,"Selected scale","1x","2x","3x","4x","5x","6x");
        }
        choice("Performance","frame_pacing","Guest frame pacing",1,"Game default","Vblank","Immediate");
        choice("Performance","frame_precision","Frame pacing precision",1,"Game default","Low","200 us","500 us");
        if(FrameGeneration.available(context)||FrameGeneration.zeroAvailable(context)){
            choice("Performance","protect_text","Protect HUD and subtitles",1,"Off","On");
            choice("Performance","fg_quality","Interpolation quality",1,"Performance","Quality");
            choice("Performance","zero_scale","ZeroFG interpolation resolution",1,"100%","75%","50%");
            choice("Performance","fg_flow","Lossless Scaling motion resolution",1,"Follow quality","25%","50%","75%","100%");
            choice("Performance","adaptive_fg","Frame generation pacing",2,"Fixed","Adaptive");
            choice("Performance","fg_cuts","Scene-change detection",1,"Off","On");
        }
        labels("Advanced","texture_budget","GPU texture memory",1,GpuMemory.choices(context));
        if(CpuScheduling.available(context)||GraphicsPolicy.qualcomm()){
            labels("Advanced","cpu_hint","CPU scheduling",1,CpuScheduling.modes(context,CpuScheduling.available(context)));
            if(CpuScheduling.available(context)){
                choice("Advanced","cpu_priority","Guest worker priority",1,"Default","Higher","Lower");
                add(new QuickSettingValues.Option("Advanced","cpu_mask","Manual CPU cores","0",true));
            }
        }
        labels("Advanced","workers_total","Compute worker budget",1,WorkerPolicy.limits(context,16,false));
        labels("Advanced","render_workers","Render helpers",1,WorkerPolicy.limits(context,16,true));
        labels("Advanced","compile_workers","Compile helpers",1,WorkerPolicy.limits(context,8,false));
        labels("Advanced","task_async","Task mode",1,WorkerPolicy.modes(context));
        choice("Advanced","shader_warmup","Shader warm-up",2,"Light","Balanced","Aggressive","Off");
        choice("Advanced","pipelines","Pipeline precompilation",2,"On demand","Recorded","Recorded + predicted");
        choice("Advanced","pipeline_intensity","Pipeline preparation effort",2,"Light","Balanced","Aggressive");
        if(PipelineCache.prelaunchAvailable(context))choice("Advanced","pipeline_startup","Pipeline preparation timing",1,"Before game","Background");
        if(SettingsRebuildRequest.eligible(context,build)){
            choice("Advanced","guest_lto","Compiler optimization",1,"Standard","Whole module (ThinLTO)");
            choice("Advanced","guest_profile","Profile-guided optimization",1,"Off","Collect","Optimize");
            choice("Advanced","shader_build","Build-time shader preparation",2,"Fast","Balanced","Maximum");
        }
        choice("Controls","touch_controls","On-screen buttons",1,"Automatic","Always show","Hide");
        choice("Controls","rear_speed","Rear touch cursor speed",1,"1x","0.5x","1.5x","2x");
        choice("Controls","rear_axis","Rear touch cursor axes",1,"Standard","Invert X","Invert Y","Invert both");
        choice("Controls","gyro_calibrate","Calibrate gyro at launch",1,"Off","On");
        choice("Controls",QuickMenuAppearance.SIDE,"Quick menu placement",1,"Left","Right");
        choice("Controls",QuickMenuAppearance.WIDTH,"Quick menu width",2,"Narrow","Medium","Wide");
        choice("Controls",QuickMenuAppearance.OPACITY,"Quick menu opacity",2,"65%","85%","100%");
        choice("Controls",QuickMenuAppearance.BLUR,"Quick menu blur",1,"Off","On when supported");
        var methods=new ArrayList<String>();
        String[] methodNames={"Android Back","Controller chord","Left swipe","Floating button","Keyboard","Right swipe"};
        for(int m=1;m<=QuickMenuActivation.ALL;m++){
            var names=new ArrayList<String>();
            for(int i=0;i<methodNames.length;i++)if((m&(1<<i))!=0) names.add(methodNames[i]);
            methods.add(Integer.toString(m));methods.add(String.join(", ",names));
        }
        add(new QuickSettingValues.Option("Controls",QuickMenuActivation.MASK,"Quick menu activation methods",
                Integer.toString(QuickMenuActivation.DEFAULT),true,methods.toArray(new String[0])));
        var chords=new ArrayList<String>();
        for(int a:QuickMenuActivation.buttons())for(int b:QuickMenuActivation.buttons())if(a!=b){
            int packed=(a<<16)|b;chords.add(Integer.toString(packed));chords.add(QuickMenuActivation.chordLabel(packed));
        }
        add(new QuickSettingValues.Option("Controls",QuickMenuActivation.CHORD,"Quick menu controller chord",
                Integer.toString(QuickMenuActivation.DEFAULT_CHORD),true,chords.toArray(new String[0])));
        add(new QuickSettingValues.Option("Controls",QuickMenuActivation.KEY,"Quick menu keyboard shortcut",
                Integer.toString(android.view.KeyEvent.KEYCODE_F10),true,
                Integer.toString(android.view.KeyEvent.KEYCODE_F10),"F10",Integer.toString(android.view.KeyEvent.KEYCODE_F11),"F11"));
    }

    private void runtimeOptions(){
        for(JSONObject d:new RuntimeSettings(context).definitions()){
            String name=d.optString("key"),key="runtime."+name,required=d.optString("requires");
            if(options.containsKey(key)||!allowed(name,required)||AudioSettings.profileOnly(name))continue;
            String section=d.optString("section"),group=d.optString("group");
            String tab=switch(section){
                case "SCREENS" -> "Display";
                case "GRAPHICS" -> "perf_log".equals(name)?"Advanced":"Graphics";
                case "CONSOLE" -> "Audio".equals(group)?"Audio":"Game";
                case "CONTROLS" -> "Controls";
                case "HELP" -> "Help";
                default -> null;
            };
            if(tab==null)continue;
            var pairs=new ArrayList<String>();
            String fallback=d.optString("default");
            if(Set.of("pad_bind_l","pad_bind_r","pad_bind_l2","pad_bind_r2").contains(name)
                    && "triggers".equals(prefs.getString(prefix+"runtime.shoulder_buttons",prefs.getString("runtime.shoulder_buttons","bumpers")))){
                fallback=switch(name){case "pad_bind_l"->"left_trigger";case "pad_bind_r"->"right_trigger";case "pad_bind_l2"->"left_shoulder";default->"right_shoulder";};
            }
            var vals=d.optJSONArray("values");var names=d.optJSONArray("labels");
            if(vals!=null&&names!=null&&vals.length()==names.length()){
                for(int i=0;i<vals.length();i++){
                    String v=vals.optString(i);
                    if("present_mode".equals(name)&&"adaptive".equals(v)&&!PresentationSettings.adaptiveAvailable(context))continue;
                    pairs.add(v);pairs.add(names.optString(i));
                }
            }else if(d.has("min")&&d.has("max")&&d.has("step")){
                String selected=prefs.getString(prefix+key,prefs.getString(key,fallback));
                for(var n:SettingsValues.numeric(name,d.optString("min"),d.optString("max"),d.optString("step"),fallback,selected)){
                    pairs.add(n.value());pairs.add(n.label());
                }
                // Numeric UI preserves saved spelling, but give the schema
                // default a selectable canonical spelling as well.
                if(!pairs.contains(fallback)){pairs.add(fallback);pairs.add(SettingsValues.label(name,fallback));}
            }
            if(!pairs.isEmpty())add(new QuickSettingValues.Option(tab,key,d.optString("label"),fallback,true,pairs.toArray(new String[0])));
        }
    }
    private boolean allowed(String name,String required){
        if("online".equals(name))return features.contains("online")&&OnlineLaunch.available(launch,build.usesGeneratedLaunch());
        if("aspect_ratio".equals(name))return ScreenFit.available(context)||GraphicsImageOptions.fromLaunch(launch).aspect();
        if(required.isEmpty())return true;
        if(!features.contains(required))return false;
        if(!build.usesGeneratedLaunch())return true;
        if("ssao".equals(required))return GraphicsImageOptions.fromLaunch(launch).ssao();
        if("fsr".equals(required))return GraphicsImageOptions.fromLaunch(launch).fsr();
        if("aspect".equals(required))return ScreenFit.available(context)||GraphicsImageOptions.fromLaunch(launch).aspect();
        for(String line:launch.split("\\R"))
            if(line.startsWith("env RECOMP_GAME_OPTIONS="))
                return java.util.Arrays.asList(line.substring("env RECOMP_GAME_OPTIONS=".length()).split(",")).contains(required);
        return false;
    }
    private static Set<String> features(Context c){
        try{
            Bundle meta=c.getPackageManager().getActivityInfo(new ComponentName(c,"org.projectnativ.app.SetupActivity"),PackageManager.GET_META_DATA).metaData;
            return meta==null?Set.of():new java.util.HashSet<>(java.util.Arrays.asList(meta.getString("dev.vitanative.features","").split(",")));
        }catch(PackageManager.NameNotFoundException missing){return Set.of();}
    }
    private static String launch(Context c,HostedBuild b){
        try(var in=b.usesGeneratedLaunch()?Files.newInputStream(b.modules.resolve("launch.txt")):c.getAssets().open("nativ/launch.txt")){
            byte[] bytes=StreamReads.read(in,32769);return bytes.length<=32768?new String(bytes,StandardCharsets.UTF_8):"";
        }catch(java.io.IOException|RuntimeException missing){return "";}
    }
    ArrayList<Bundle> encode(){
        var out=new ArrayList<Bundle>();
        for(var o:options()){
            var item=new Bundle();
            item.putString("tab",o.tab());item.putString("key",o.key());item.putString("label",o.label());
            item.putString("fallback",o.fallback());item.putBoolean("restart",o.restart());item.putStringArray("choices",o.choices());
            out.add(item);
        }
        return out;
    }
    static List<QuickSettingValues.Option> decode(Bundle result){
        ArrayList<Bundle> entries=result.getParcelableArrayList(OPTIONS);
        if(entries==null||entries.size()>MAX_OPTIONS)throw new IllegalArgumentException("Missing sidebar catalog");
        var out=new ArrayList<QuickSettingValues.Option>();
        for(Bundle e:entries)out.add(new QuickSettingValues.Option(e.getString("tab"),e.getString("key"),
                e.getString("label"),e.getString("fallback"),e.getBoolean("restart"),e.getStringArray("choices")));
        return List.copyOf(out);
    }
}
