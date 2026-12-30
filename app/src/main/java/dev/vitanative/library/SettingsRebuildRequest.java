package dev.vitanative.library;

import android.content.Context;
import android.os.Bundle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;

/** A per-title/profile review of compiler-affecting settings, not a request
 * to import, remove, or change game data. Only the normal builder can act. */
public final class SettingsRebuildRequest {
    public static final String EXTRA="dev.vitanative.settings_rebuild.v1";
    static final String PENDING="settings_rebuild_pending";
    static final String LTO="guest_lto",LAYOUT="guest_profile",SHADERS="shader_build";
    private SettingsRebuildRequest(){}
    private static int effective(android.content.SharedPreferences prefs,String title,String key,int fallback,int high){
        int n=prefs.getInt("game."+title+"."+key,prefs.getInt(key,fallback));
        return n>=1&&n<=high?n:fallback;
    }
    private static String marker(HostedBuild b){
        try(var in=Files.newInputStream(b.modules.resolve(BuildArchiveIdentity.MARKER),LinkOption.NOFOLLOW_LINKS)){
            String s=new String(StreamReads.read(in,120),StandardCharsets.US_ASCII).trim();
            return s.matches("v2/"+b.titleId+"/[A-Za-z0-9+/]{43}=")?s:null;
        }catch(java.io.IOException|RuntimeException missing){return null;}
    }
    static boolean eligible(Context c,HostedBuild b){
        return b.canBuild()&&b.hasData()&&b.ready()&&!PreparedPlay.ownsSlot(b.root)
                &&!PreparedBuildRequest.preparedOnly(c)&&!Files.exists(b.root.resolve(".update"),LinkOption.NOFOLLOW_LINKS)
                &&marker(b)!=null;
    }
    static Bundle capture(Context c,HostedBuild b,String profile){
        if(!UserProfiles.activeId(c).equals(profile)||!eligible(c,b))return null;
        var prefs=new UserProfiles(c).settings();
        String prefix="game."+b.titleId+".";
        if(!prefs.getBoolean(prefix+PENDING,false))return null;
        String marker=marker(b);if(marker==null)return null;
        var out=new Bundle();out.putString("title",b.titleId);out.putString("profile",profile);out.putString("marker",marker);
        out.putInt(LTO,effective(prefs,b.titleId,LTO,1,2));
        out.putInt(LAYOUT,effective(prefs,b.titleId,LAYOUT,1,3));
        out.putInt(SHADERS,effective(prefs,b.titleId,SHADERS,2,3));
        return out;
    }
    public static boolean matchesRoute(Bundle request,String title,String profile){
        if(request==null||!HostedBuild.validTitle(title)||profile==null||!profile.matches("default|[a-f0-9-]{36}")
                ||!title.equals(request.getString("title"))||!profile.equals(request.getString("profile")))return false;
        String marker=request.getString("marker");
        return marker!=null&&marker.matches("v2/"+title+"/[A-Za-z0-9+/]{43}=")
                &&request.getInt(LTO)>=1&&request.getInt(LTO)<=2
                &&request.getInt(LAYOUT)>=1&&request.getInt(LAYOUT)<=3
                &&request.getInt(SHADERS)>=1&&request.getInt(SHADERS)<=3;
    }
    static boolean matches(Context c,HostedBuild b,Bundle request){
        if(request==null)return false;
        String profile=request.getString("profile");
        if(!matchesRoute(request,b.titleId,profile)||!UserProfiles.activeId(c).equals(profile))return false;
        Bundle actual=capture(c,b,profile);
        return actual!=null&&request.getString("marker").equals(actual.getString("marker"))
                &&request.getInt(LTO)==actual.getInt(LTO)&&request.getInt(LAYOUT)==actual.getInt(LAYOUT)
                &&request.getInt(SHADERS)==actual.getInt(SHADERS);
    }
    static void complete(Context c,HostedBuild b,Bundle request){
        // A profile/option change while building leaves its request pending;
        // never clear another profile's deferred work.
        if(request==null||!matchesRoute(request,b.titleId,request.getString("profile"))
                ||!UserProfiles.activeId(c).equals(request.getString("profile")))return;
        var prefs=new UserProfiles(c).settings();
        if(request.getInt(LTO)==effective(prefs,b.titleId,LTO,1,2)
                &&request.getInt(LAYOUT)==effective(prefs,b.titleId,LAYOUT,1,3)
                &&request.getInt(SHADERS)==effective(prefs,b.titleId,SHADERS,2,3))
            prefs.edit().remove("game."+b.titleId+"."+PENDING).apply();
    }
}
