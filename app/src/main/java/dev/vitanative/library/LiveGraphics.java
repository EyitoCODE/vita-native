package dev.vitanative.library;

import android.app.Activity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** One Quick Settings transaction. Accepted live requests are not persistent.
 * Discard/Revert restores the state observed at opening, not potentially
 * different saved preferences from a previous Restart Later. */
public final class LiveGraphics {
    private static native int renderScale();
    private static native boolean requestRenderScale(int scale);
    private static native int frameCap();
    private static native boolean requestFrameCap(int fps);
    private final Activity owner;
    private final GameHud hud;
    private GameHud.OverlayState baselineOverlay;
    private final Map<String,String> baseline=new LinkedHashMap<>(), current=new LinkedHashMap<>();
    LiveGraphics(Activity a,GameHud hud,boolean isolated) {
        owner=a;this.hud=hud;
        if(hud!=null){
            baselineOverlay=hud.overlayState();
            add("fps_overlay",hud.overlaySetting());
            add("hud_mask",hud.metricSetting());
        }
        if(isolated)return;
        if(marker(a)) {
            try { if(!RenderResolution.isExact(NativeRenderSettings.requestedExact(a))) {
                    int n=renderScale();if(n>=1&&n<=6)add("render_scale",n);
                } }
            catch(UnsatisfiedLinkError absent){}
            try { int n=frameCap();if(FrameLimitPolicy.validCap(n))add("frame_cap_fps",n); }
            catch(UnsatisfiedLinkError absent){}
        }
        int cap=FrameGeneration.quickOutputCap(a);
        if(FrameLimitPolicy.validCap(cap))add("fg_output_cap",cap);
    }
    /** Session-only hotkey, never writes preferences or applies an unverified
     * cap/scale change. A false result routes to the corresponding sidebar. */
    public static boolean cycleHotkey(Activity a,boolean cap){
        if(a.getIntent().hasExtra(PatchPlayActivity.TICKET))return false;
        var live=new LiveGraphics(a,null,false);String key=cap?"frame_cap_fps":"render_scale";
        String value=live.current.get(key);if(value==null)return false;
        int current=Integer.parseInt(value),next;
        if(cap){next=current==0?30:current<60?60:current<90?90:current<120?120:0;}
        else next=current>=6?1:current+1;
        if(!live.apply(key,Integer.toString(next)))return false;
        android.widget.Toast.makeText(a,cap?(next==0?"Guest FPS: original":"Guest FPS limit: "+next):"Render scale: "+next+"x",android.widget.Toast.LENGTH_SHORT).show();
        return true;
    }
    private static boolean marker(Activity a){
        try(var in=a.getAssets().open("nativ/quick-graphics-v1.txt")){
            byte[] b=StreamReads.read(in,65);
            return b.length<=64&&"VITANATIVE_QUICK_GRAPHICS_V1".equals(new String(b,StandardCharsets.US_ASCII).trim());
        }catch(IOException|RuntimeException absent){return false;}
    }
    private void add(String key,int n){String text=Integer.toString(n);baseline.put(key,text);current.put(key,text);}
    private boolean apply(String key,String value){
        if(!baseline.containsKey(key))return false;
        int n;
        try{n=Integer.parseInt(value);}catch(NumberFormatException bad){return false;}
        try{
            boolean accepted=switch(key){
                case "fps_overlay" -> {
                    if(hud==null||n<1||n>4)yield false;
                    hud.setOverlaySetting(n);yield true;
                }
                case "hud_mask" -> {
                    if(hud==null||!HudMetrics.validStored(n))yield false;
                    hud.setMetricSetting(n);yield true;
                }
                case "render_scale" -> n>=1&&n<=6&&requestRenderScale(n);
                case "frame_cap_fps" -> FrameLimitPolicy.validCap(n)&&requestFrameCap(n);
                case "fg_output_cap" -> FrameGeneration.requestQuickOutputCap(owner,n);
                default -> false;
            };
            if(accepted)current.put(key,value);
            return accepted;
        }catch(UnsatisfiedLinkError|RuntimeException unavailable){return false;}
    }
    void preview(String key,String value){
        if(apply(key,value))return;
        // If the final choice cannot preview, do not deliberately leave an
        // earlier, superseded intermediate preview active when Save is used.
        String original=baseline.get(key);
        if(original!=null&&!original.equals(current.get(key)))apply(key,original);
    }
    boolean hasChanges(){
        return !baseline.equals(current)||(hud!=null&&!baselineOverlay.equals(hud.overlayState()));
    }
    boolean matches(String key,String value){return value.equals(current.get(key));}
    boolean restore(){
        boolean ok=true;
        for(var e:baseline.entrySet())if(!e.getValue().equals(current.get(e.getKey())))ok&=apply(e.getKey(),e.getValue());
        // Off -> preview another detail -> Off appears unchanged in the
        // preference map, but must restore the remembered detail as well.
        if(hud!=null&&!baselineOverlay.equals(hud.overlayState())) {
            try { hud.restoreOverlayState(baselineOverlay); }
            catch(RuntimeException unavailable){ok=false;}
        }
        return ok;
    }
    void commit(){
        baseline.putAll(current);
        if(hud!=null)baselineOverlay=hud.overlayState();
    }
}
