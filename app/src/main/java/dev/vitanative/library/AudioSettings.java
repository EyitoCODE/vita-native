package dev.vitanative.library;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.system.Os;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Source-backed hosted audio controls. Legacy/isolated runtimes keep their own audio. */
public final class AudioSettings {
    private static final Set<String> NEW=Set.of("audio_master_volume","audio_mute","audio_device_frames",
            "audio_stretch","audio_output_device");
    private AudioSettings(){}
    public static boolean available(Context c){
        try(var in=c.getAssets().open("nativ/audio-controls-v1.txt")){
            return "VITANATIVE_AUDIO_CONTROLS_V1".equals(new String(StreamReads.read(in,128),StandardCharsets.US_ASCII).trim());
        }catch(IOException|RuntimeException absent){return false;}
    }
    static boolean extended(String key){return NEW.contains(key);}
    static boolean profileOnly(String key){return "audio_master_volume".equals(key);}
    private static JSONObject choice(String key,String label,String fallback,String... pairs) throws org.json.JSONException{
        JSONArray values=new JSONArray(),names=new JSONArray();
        for(int i=0;i<pairs.length;i+=2){values.put(pairs[i]);names.put(pairs[i+1]);}
        return option(key,label,fallback).put("values",values).put("labels",names);
    }
    private static JSONObject option(String key,String title,String fallback) throws org.json.JSONException{
        return new JSONObject().put("key",key).put("label",title).put("section","CONSOLE")
                .put("group","Audio").put("requires","").put("default",fallback);
    }
    /** Android IDs are ephemeral and need not match SDL IDs. Only advertise unique,
     * current sink names. The native side independently resolves the exact name,
     * falls back to the default device if unsupported/ambiguous, and never opens input. */
    private static Map<String,String> outputs(Context c){
        var result=new LinkedHashMap<String,String>();
        result.put("auto","System default (automatic)");
        try{
            AudioManager manager=c.getSystemService(AudioManager.class);
            if(manager==null)return result;
            Map<String,Integer> names=new LinkedHashMap<>();
            for(AudioDeviceInfo info:manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
                if(!info.isSink()||info.getType()==AudioDeviceInfo.TYPE_TELEPHONY)continue;
                String name=info.getProductName().toString();
                if(name.isBlank()||name.length()>120||name.codePoints().anyMatch(Character::isISOControl))continue;
                names.merge(name,1,Integer::sum);
            }
            for(var e:names.entrySet())if(e.getValue()==1&&result.size()<13)
                result.put("d:"+e.getKey(),e.getKey()+" (if supported by runtime)");
        }catch(RuntimeException unavailable){/* default remains available */}
        return result;
    }
    static void extend(Context c,List<JSONObject> defs) throws org.json.JSONException{
        if(!available(c))return;
        for(int i=0;i<defs.size();i++)if("audio_buffers".equals(defs.get(i).optString("key"))){
            defs.set(i,choice("audio_buffers","Audio latency / queue depth","0",
                    "0","Automatic (original pacing)","1","Low (1 buffer)","2","Balanced (2 buffers)",
                    "3","High (3 buffers)","4","Manual maximum (4 buffers)"));break;
        }
        int at=0;
        for(int i=0;i<defs.size();i++)if("volume".equals(defs.get(i).optString("key"))){at=i;break;}
        defs.add(at++,option("audio_master_volume","Profile master volume","1")
                .put("min",0).put("max",1).put("step",0.05));
        defs.add(at+1,choice("audio_mute","Mute game audio","0","0","Off","1","On"));
        int end=at+1;
        while(end<defs.size()&&"Audio".equals(defs.get(end).optString("group")))end++;
        defs.add(end++,choice("audio_device_frames","Device buffer size (request)","0",
                "0","Automatic (original)","128","128 frames","256","256 frames","512","512 frames",
                "1024","1024 frames","2048","2048 frames"));
        defs.add(end++,choice("audio_stretch","Time stretching (experimental)","0","0","Off (original sound)",
                "1","On (small pitch-preserving sync corrections)"));
        defs.add(end,outputDefinition(c));
    }
    static JSONObject outputDefinition(Context c) throws org.json.JSONException{
        var pairs=new ArrayList<String>();
        outputs(c).forEach((key,label)->{pairs.add(key);pairs.add(label);});
        return choice("audio_output_device","Audio output device","auto",pairs.toArray(new String[0]));
    }
    private static String oneOf(JSONObject values,String key,String fallback,Set<String> allowed){
        String s=values.optString(key,fallback);return allowed.contains(s)?s:fallback;
    }
    private static String gain(JSONObject values){
        try{
            double v=Double.parseDouble(values.optString("audio_master_volume","1"));
            if(Double.isFinite(v)&&v>=0&&v<=1)return Double.toString(v);
        }catch(RuntimeException invalid){}
        return "1";
    }
    /** Executed after title env + schema handling, before SDL. No global mixer or
     * unsupported new setting is passed to the imported native APK. */
    public static void configure(Context c,JSONObject values) throws android.system.ErrnoException{
        for(String v:new String[]{"VITANATIVE_AUDIO_MASTER","VITANATIVE_AUDIO_MUTE","VITANATIVE_AUDIO_QUEUE",
                "VITANATIVE_AUDIO_FRAMES","VITANATIVE_AUDIO_STRETCH","VITANATIVE_AUDIO_OUTPUT"})Os.unsetenv(v);
        if(!available(c))return;
        Os.setenv("VITANATIVE_AUDIO_MASTER",gain(values),true);
        Os.setenv("VITANATIVE_AUDIO_MUTE",oneOf(values,"audio_mute","0",Set.of("0","1")),true);
        Os.setenv("VITANATIVE_AUDIO_QUEUE",oneOf(values,"audio_buffers","0",Set.of("0","1","2","3","4")),true);
        Os.setenv("VITANATIVE_AUDIO_FRAMES",oneOf(values,"audio_device_frames","0",Set.of("0","128","256","512","1024","2048")),true);
        Os.setenv("VITANATIVE_AUDIO_STRETCH",oneOf(values,"audio_stretch","0",Set.of("0","1")),true);
        String device=values.optString("audio_output_device","auto");
        if(device.startsWith("d:")&&outputs(c).containsKey(device))
            Os.setenv("VITANATIVE_AUDIO_OUTPUT",device.substring(2),true);
    }
}
