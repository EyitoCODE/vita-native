package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Narrow opt-in migration of compatible flat emulator settings only.
 * No YAML execution, nested config, credentials, paths, online or driver data. */
final class Vita3kSettingsMigration {
    private static final int LIMIT=256*1024;
    record Change(String key,String label,boolean saved,Object before,Object after){}
    record Preview(String profile,String digest,List<Change> changes){}
    private Vita3kSettingsMigration(){}
    static Map<String,Object> parse(byte[] bytes)throws IOException{
        return parse(bytes,false);
    }
    static Map<String,Object> parse(byte[] bytes,boolean exactAvailable)throws IOException{
        if(bytes.length>LIMIT)throw new IOException("Settings file is too large.");
        var fields=new LinkedHashMap<String,Object>();
        Set<String> seen=new HashSet<>(),duplicate=new HashSet<>();
        for(String line:new String(bytes,StandardCharsets.UTF_8).split("\\R",2049)){
            // Only unindented, explicit plain scalars, optional inline comment.
            var m=java.util.regex.Pattern.compile("^(resolution-multiplier|anisotropic-filtering|v-sync):[ \\t]*([^#]*?)[ \\t]*(?:#.*)?$").matcher(line);
            if(!m.matches())continue;
            String name=m.group(1),value=m.group(2).trim();
            if(!seen.add(name)){duplicate.add(name);continue;}
            switch(name){
                case "resolution-multiplier"->{
                    if(value.matches("[1-6](\\.0+)?")){
                        fields.put("render_scale",Integer.parseInt(value.substring(0,1)));
                        if(exactAvailable){fields.put(RenderResolution.TARGET_W,0);fields.put(RenderResolution.TARGET_H,0);}
                    }else if(exactAvailable&&value.matches("[0-6](\\.[0-9]{1,4})?")){
                        // Translate only exact integral nominal dimensions, not rounded guesses.
                        try{
                            var scale=new java.math.BigDecimal(value);
                            int w=scale.multiply(java.math.BigDecimal.valueOf(RenderResolution.WIDTH)).intValueExact();
                            int h=scale.multiply(java.math.BigDecimal.valueOf(RenderResolution.HEIGHT)).intValueExact();
                            if(w>0&&RenderResolution.validTrialTarget(w,h)){
                                fields.put(RenderResolution.TARGET_W,w);fields.put(RenderResolution.TARGET_H,h);
                            }
                        }catch(ArithmeticException|NumberFormatException unavailable){}
                    }
                }
                case "anisotropic-filtering"->{
                    if(Set.of("1","2","4","8","16").contains(value))fields.put("runtime.anisotropy",value);
                }
                case "v-sync"->{
                    if(value.equals("true")||value.equals("false"))fields.put("runtime.present_mode",value.equals("true")?"vsync":"immediate");
                }
            }
        }
        if(duplicate.contains("resolution-multiplier")){
            fields.remove("render_scale");fields.remove(RenderResolution.TARGET_W);fields.remove(RenderResolution.TARGET_H);
        }
        if(duplicate.contains("anisotropic-filtering"))fields.remove("runtime.anisotropy");
        if(duplicate.contains("v-sync"))fields.remove("runtime.present_mode");
        return Map.copyOf(fields);
    }
    static Preview preview(Context c,Uri source,String profile)throws IOException{
        if(!new UserProfiles(c).active().id().equals(profile))throw new IOException("Active profile changed.");
        byte[] bytes;
        try(var input=c.getContentResolver().openInputStream(source)){
            if(input==null)throw new IOException("Settings file unavailable.");
            bytes=StreamReads.read(input,LIMIT+1);
        }
        var fields=parse(bytes,NativeRenderSettings.supportsExact(c));
        var saved=new UserProfiles(c).settings().getAll();
        var changes=new ArrayList<Change>();
        for(var e:new TreeMap<>(fields).entrySet()){
            String label=switch(e.getKey()){
                case "render_scale"->"Internal resolution (legacy multiplier)";
                case "render_w"->"Exact render width (0 = legacy)";
                case "render_h"->"Exact render height (0 = legacy)";
                case "runtime.anisotropy"->"Anisotropic filtering";
                default->"Presentation mode (device fallback may apply)";
            };
            changes.add(new Change(e.getKey(),label,saved.containsKey(e.getKey()),saved.get(e.getKey()),e.getValue()));
        }
        try{
            String digest=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new Preview(profile,digest,List.copyOf(changes));
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    static int apply(Context c,Uri source,Preview approved,boolean replace)throws IOException{
        Preview fresh=preview(c,source,approved.profile());
        if(!fresh.equals(approved))throw new IOException("Settings or source changed. Review again.");
        var edit=new UserProfiles(c).settings().edit();int count=0;
        boolean grouped=fresh.changes().stream().anyMatch(cg->cg.key().equals(RenderResolution.TARGET_W)
                ||cg.key().equals(RenderResolution.TARGET_H));
        Set<String> resolution=Set.of("render_scale",RenderResolution.TARGET_W,RenderResolution.TARGET_H);
        boolean skipResolution=grouped&&!replace&&fresh.changes().stream().anyMatch(cg->resolution.contains(cg.key())&&cg.saved());
        for(var change:fresh.changes()){
            if(skipResolution&&resolution.contains(change.key())||change.saved()&&!replace||Objects.equals(change.before(),change.after()))continue;
            if(change.after() instanceof Integer n)edit.putInt(change.key(),n);
            else if(change.after() instanceof String s)edit.putString(change.key(),s);
            count++;
        }
        if(!new UserProfiles(c).active().id().equals(approved.profile()))throw new IOException("Profile changed.");
        if(count>0&&!edit.commit())throw new IOException("Could not save the compatible settings.");
        return count;
    }
}
