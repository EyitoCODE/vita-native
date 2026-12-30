package dev.vitanative.library;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** Private main-process bridge: :game and the library must not write the same prefs independently. */
public final class QuickSettingsProvider extends ContentProvider {
    static Uri uri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".quick-settings");
    }

    /** Safe display-only options for the isolated patched-launch path. */
    static Bundle patchedOverlay(Context context, String title, String profile) {
        try {
            var request = new Bundle();
            request.putString("profile", profile);
            request.putBoolean("isolated",true);
            Bundle result = context.getContentResolver().call(uri(context), "read", title, request);
            if (result != null) return result;
        } catch (RuntimeException unavailable) {
            // A settings failure must not obstruct a verified, otherwise playable patched build.
        }
        return new Bundle();
    }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String title, Bundle args) {
        if (Binder.getCallingUid() != Process.myUid()) throw new SecurityException("Only Vita Native may edit settings");
        Context context = getContext();
        if (context == null || args == null || title == null || !title.matches("PCS[A-I][0-9]{5}")
                || (!"addPlaytime".equals(method) && !args.containsKey("isolated")))
            throw new IllegalArgumentException("Missing game information");
        var profiles = new UserProfiles(context);
        var profile = profiles.active();
        if (!profile.id().equals(args.getString("profile"))) throw new IllegalStateException("The active profile changed");
        SharedPreferences prefs = profiles.settings(profile);
        if ("addPlaytime".equals(method)) {
            LibraryPlaytime.add(prefs, title, args.getLong("elapsed"));
            return Bundle.EMPTY;
        }
        String prefix = "game." + title + ".";
        var build=new HostedBuild(context,title);
        boolean isolated=args.getBoolean("isolated",false);
        var catalog=new GameSettingsCatalog(context,build,prefs,isolated);
        return switch (method) {
            case "read" -> read(context,build,profile.id(),prefs,prefix,catalog,isolated);
            case "save" -> {
                var values = args.getBundle("values");
                if (values == null || values.isEmpty() || values.size() > catalog.options().size())
                    throw new IllegalArgumentException("Missing settings");
                var edit = prefs.edit();
                boolean rebuild=false;
                for (String key : values.keySet()) {
                    var option = catalog.option(key);
                    String value = values.getString(key);
                    if (option == null || (isolated && !option.hudOnly()) || !option.accepts(value))
                        throw new IllegalArgumentException("Unsupported setting");
                    if ("frame_cap_fps".equals(key) && !"0".equals(value)
                            && !GameFrameRates.supportsCap(context,new HostedBuild(context,title)))
                        throw new IllegalArgumentException("Frame cap not verified for this title/device");
                    if ("fg_output_cap".equals(key) && !"0".equals(value) && !FrameGeneration.outputLimitAvailable(context))
                        throw new IllegalArgumentException("Frame generation output limit unavailable");
                    if ("lsfg".equals(key)&&(("2".equals(value)&&!(FrameGeneration.available(context)&&FrameGeneration.ready(context)))
                            ||("3".equals(value)&&!FrameGeneration.zeroAvailable(context))))
                        throw new IllegalArgumentException("Selected frame generator unavailable");
                    if ("runtime.frame_rate".equals(key)){
                        var manager=context.getSystemService(android.hardware.display.DisplayManager.class);
                        var display=manager==null?null:manager.getDisplay(args.getInt("display_id",android.view.Display.DEFAULT_DISPLAY));
                        if(!GameFrameRates.supported(context,build,display).contains(value))
                            throw new IllegalArgumentException("Selected game timing unavailable");
                    }
                    if ("cpu_mask".equals(key)&&Integer.parseInt(value)!=0
                            && (Integer.parseInt(value)&~CpuScheduling.allowedMask())!=0)
                        throw new IllegalArgumentException("CPU selection unavailable");
                    if (RenderResolution.TARGET_OPTION.equals(key)) {
                        var target=RenderResolution.parseTrialTarget(value);
                        if (!NativeRenderSettings.supportsExact(context) || target==null)
                            throw new IllegalArgumentException("Exact render target unavailable");
                        edit.putInt(prefix+RenderResolution.TARGET_W,target.width())
                                .putInt(prefix+RenderResolution.TARGET_H,target.height());
                    } else if ("output_resolution".equals(key)||"screen_ratio".equals(key)) {
                        String dimension="output_resolution".equals(key)?"output":"ratio";
                        String[] dims=value.split("x");
                        edit.putInt(prefix+dimension+"_w",Integer.parseInt(dims[0]));
                        edit.putInt(prefix+dimension+"_h",Integer.parseInt(dims[1]));
                    } else if (option.stringPreference()) edit.putString(prefix + key, value);
                    else edit.putInt(prefix + key, Integer.parseInt(value));
                    rebuild |= option.rebuild();
                }
                if(!isolated&&catalog.option("dynamic_min")!=null&&(values.containsKey("render_scale")||values.containsKey("dynamic_min")||values.containsKey("dynamic_max"))){
                    int scale=RenderResolution.scale(pendingInt(values,prefs,prefix,"render_scale",1));
                    int min=pendingInt(values,prefs,prefix,"dynamic_min",1);
                    if(min==0)min=1;
                    int max=pendingInt(values,prefs,prefix,"dynamic_max",0);
                    if(!RenderResolution.validBounds(scale,min,max))
                        throw new IllegalArgumentException("Invalid dynamic resolution bounds");
                }
                if(rebuild)edit.putBoolean(prefix+SettingsRebuildRequest.PENDING,true);
                // A delayed request must not be redirected to a newly active profile.
                if (!profile.id().equals(profiles.active().id()))
                    throw new IllegalStateException("The active profile changed");
                if (!edit.commit()) throw new IllegalStateException("Could not save settings");
                var refreshed=new GameSettingsCatalog(context,build,prefs,isolated);
                yield read(context,build,profile.id(),prefs,prefix,refreshed,isolated);
            }
            default -> throw new UnsupportedOperationException("Unknown Quick Settings request");
        };
    }

    private static int pendingInt(Bundle values,SharedPreferences prefs,String prefix,String key,int fallback){
        String raw=values.getString(key);
        return raw==null?prefs.getInt(prefix+key,prefs.getInt(key,fallback)):Integer.parseInt(raw);
    }

    private static Bundle read(Context context,HostedBuild build,String profile,SharedPreferences prefs,String prefix,
                               GameSettingsCatalog catalog,boolean isolated) {
        Bundle result = new Bundle();
        result.putParcelableArrayList(GameSettingsCatalog.OPTIONS,catalog.encode());
        for (var option : catalog.options()) {
            String key = option.key(), value;
            boolean titleOnly = key.equals("runtime.frame_rate")||key.equals("frame_cap_fps");
            if (RenderResolution.TARGET_OPTION.equals(key)) {
                value=RenderResolution.targetValue(RenderResolution.requested(prefs.getAll(),build.titleId));
            } else if ("output_resolution".equals(key)||"screen_ratio".equals(key)) {
                String dimension="output_resolution".equals(key)?"output":"ratio";
                int w=prefs.getInt(prefix+dimension+"_w",prefs.getInt(dimension+"_w",0));
                int h=prefs.getInt(prefix+dimension+"_h",prefs.getInt(dimension+"_h",0));
                value=w+"x"+h;
            } else if ("hud_mask".equals(key)) {
                // Expose a canonical selection without mutating legacy stored
                // values; only an explicit per-game Save writes the new mask.
                int mask=prefs.getInt(prefix+key,prefs.getInt(key,HudMetrics.MAX_STORED));
                value=Integer.toString(HudMetrics.encode(HudMetrics.decode(mask)));
            } else if (option.stringPreference()) {
                value = prefs.getString(prefix + key,
                        titleOnly ? option.fallback() : prefs.getString(key, option.fallback()));
            } else {
                int fallback=Integer.parseInt(option.fallback());
                value = Integer.toString(prefs.getInt(prefix+key,titleOnly?fallback:prefs.getInt(key,fallback)));
            }
            // A previously stored valid sub-native pair is read-only dormant
            // in this trial. Keep it visible and replace it only by explicit Save.
            boolean dormant=RenderResolution.TARGET_OPTION.equals(key)
                    && RenderResolution.dormantTarget(RenderResolution.parseTarget(value));
            result.putString(key, option.accepts(value)||dormant ? value : option.fallback());
        }
        if (!isolated&&prefs.getBoolean(prefix+SettingsRebuildRequest.PENDING,false)) {
            var request=SettingsRebuildRequest.capture(context,build,profile);
            if(request!=null)result.putBundle(SettingsRebuildRequest.EXTRA,request);
        }
        // Same explicit per-title/profile opt-in for isolated patched play.
        String perf=prefs.getString(prefix+"runtime.perf_log",prefs.getString("runtime.perf_log","0"));
        result.putString("perf_log","1".equals(perf)?"1":"0");
        result.putString(QuickMenuActivation.MASK,Integer.toString(QuickMenuActivation.mask(prefs.getInt(prefix+QuickMenuActivation.MASK,prefs.getInt(QuickMenuActivation.MASK,0)))));
        result.putString(QuickMenuActivation.CHORD,Integer.toString(QuickMenuActivation.chord(prefs.getInt(prefix+QuickMenuActivation.CHORD,prefs.getInt(QuickMenuActivation.CHORD,0)))));
        result.putString(QuickMenuActivation.KEY,Integer.toString(QuickMenuActivation.keyboard(prefs.getInt(prefix+QuickMenuActivation.KEY,prefs.getInt(QuickMenuActivation.KEY,0)))));
        // Appearance is read-only for isolated patched launches.
        for(String key:QuickMenuAppearance.keys())
            result.putString(key,Integer.toString(QuickMenuAppearance.normalize(key,prefs.getInt(prefix+key,prefs.getInt(key,0)))));
        return result;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
