package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/** Actual updater control flow; all HTTPS requests are intercepted before connection. */
public final class ForegroundUpdateCheck {
    static final AtomicInteger checks=new AtomicInteger(), assets=new AtomicInteger();
    static volatile String response;
    static final String DIGEST="sha256:"+"a".repeat(64);
    static final String DISMISSED="dismissed_release_version", ATTEMPT="last_check", SUCCESS="last_successful_check";
    static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static JSONObject release(String version,String notes) {
        String file="vita-native-"+version+".apk";
        return new JSONObject().put("tag_name","v"+version).put("body",notes).put("assets",new JSONArray().put(new JSONObject()
                .put("name",file).put("state","uploaded").put("browser_download_url","https://github.com/EyitoCODE/vita-native/releases/download/v"+version+"/"+file)
                .put("digest",DIGEST).put("size",1234)));
    }
    static void feed(String version,String notes){response=new JSONArray().put(release(version,notes)).toString();}
    static class FakeHttps extends HttpsURLConnection {
        FakeHttps(URL u){super(u);}
        @Override public int getResponseCode(){return 200;}
        @Override public InputStream getInputStream(){return new ByteArrayInputStream(response.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        @Override public void connect(){} @Override public void disconnect(){} @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "fixture";} @Override public Certificate[] getLocalCertificates(){return null;} @Override public Certificate[] getServerCertificates(){return null;}
    }
    static void installFakeNet(){URL.setURLStreamHandlerFactory(protocol->{if(!"https".equals(protocol))return null;return new URLStreamHandler(){@Override protected URLConnection openConnection(URL target)throws IOException {
        if(!"api.github.com".equals(target.getHost())){assets.incrementAndGet();throw new IOException("Blocked non-feed network");}
        require(target.getPath().equals("/repos/EyitoCODE/vita-native/releases"),"unexpected feed path"); checks.incrementAndGet();return new FakeHttps(target);
    }};});}
    static void completeCheck()throws Exception {Runnable result=Activity.ui.poll(5,TimeUnit.SECONDS);require(result!=null,"check worker result");result.run();Handler.runPending();}
    static AppUpdates open(LibraryActivity a){AppUpdates u=new AppUpdates(a,()->{},()->{});u.onResume();Handler.runPending();return u;}
    static void expire(){long old=System.currentTimeMillis()-UpdateCheckSchedule.SUCCESS_INTERVAL-1000;Activity.prefs.edit().putLong(ATTEMPT,old).putLong(SUCCESS,old).apply();}
    static void installed(String v,long code){PackageInfo p=new PackageInfo();p.versionName=v;p.code=code;PackageManager.installed=p;}
    static void processRestart()throws Exception {for(String n:new String[]{"foregroundOwner","availableRelease","attemptedThisSession"}){var f=AppUpdates.class.getDeclaredField(n);f.setAccessible(true);f.set(null,null);}var f=AppUpdates.class.getDeclaredField("checkMessage");f.setAccessible(true);f.setInt(null,0);}
    static void prompt(String version,String notes){var d=AlertDialog.current;require(d!=null&&d.isShowing(),"expected prompt");require(d.title==R.string.update_available&&d.negative==R.string.update_later&&d.positive==R.string.update_now,"button contract");require(d.view.toString().contains(version)&&d.view.toString().contains(notes),"version and changelog content");}
    static void noPrompt(){require(AlertDialog.current==null,"unexpected prompt");}
    public static void main(String[] args)throws Exception {
        installFakeNet();installed("0.15.9",101);feed("0.16.0","Fixture changelog one");LibraryActivity a=new LibraryActivity();AppUpdates u=open(a);
        // Rotate/background the first owner while its worker result is still queued.
        u.onPause();a=new LibraryActivity();u=open(a);completeCheck();prompt("0.16.0","Fixture changelog one");require(checks.get()==1,"rotated owner shares in-flight check");
        int first=AlertDialog.shows;u.scheduleOpportunity();Handler.runPending();require(AlertDialog.shows==first,"no duplicate in same foreground");
        AlertDialog.current.later();require("0.16.0".equals(Activity.prefs.getString(DISMISSED,null)),"Later persists version");noPrompt();u.onPause();processRestart();a=new LibraryActivity();u=open(a);noPrompt();require(checks.get()==1,"daily cooldown survives reopen");
        // Manual review ignores automatic dismissal, and manually checking ignores cadence.
        a.reviewing=true;u.reviewAvailableRelease();prompt("0.16.0","Fixture changelog one");AlertDialog.current.later();u.checkNow();completeCheck();prompt("0.16.0","Fixture changelog one");AlertDialog.current.later();require(checks.get()==2,"manual check bypasses throttle");a.reviewing=false;
        expire();u.scheduleOpportunity();Handler.runPending();completeCheck();noPrompt();require(checks.get()==3,"same release never reprompted automatically");
        // Android package upgrade kills process; new install must check even if prior success was just now.
        u.onPause();processRestart();installed("0.16.0",102);feed("0.16.1","Fixture changelog two");a=new LibraryActivity();u=open(a);completeCheck();prompt("0.16.1","Fixture changelog two");AlertDialog.current.later();require(checks.get()==4,"installed version reset checks immediately");
        // Offline retry gets a timestamp and stays quiet during repeated foreground opportunities.
        expire();Context.offline=true;u.scheduleOpportunity();Handler.runPending();long attempt=Activity.prefs.getLong(ATTEMPT,0);require(attempt>System.currentTimeMillis()-10000,"offline attempt recorded");for(int i=0;i<5;i++){u.scheduleOpportunity();Handler.runPending();}
        require(Activity.prefs.getLong(ATTEMPT,0)==attempt&&checks.get()==4,"offline retry cooldown");Context.offline=false;u.scheduleOpportunity();Handler.runPending();require(checks.get()==4,"respect 30-minute retry interval");
        // A new release after a dismissed version can notify after normal retry.
        Activity.prefs.edit().putLong(ATTEMPT,System.currentTimeMillis()-UpdateCheckSchedule.RETRY_INTERVAL-1000).apply();feed("0.16.2","Fixture changelog three");u.scheduleOpportunity();Handler.runPending();completeCheck();prompt("0.16.2","Fixture changelog three");AlertDialog.current.later();
        // Actual signature/version verification entry point, synthetic PackageManager results only.
        var verify=AppUpdates.class.getDeclaredMethod("verifiedPackage",File.class,String.class);verify.setAccessible(true);PackageManager.candidate=new PackageInfo();PackageManager.candidate.versionName="0.16.2";PackageManager.candidate.code=104;
        require(verify.invoke(u,new File("not-a-real.apk"),"0.16.2")==PackageManager.candidate,"same signer upgrade accepted");PackageManager.candidate.signingInfo.signers=new Object[]{"other"};try{verify.invoke(u,new File("not-a-real.apk"),"0.16.2");throw new AssertionError("wrong signer accepted");}catch(java.lang.reflect.InvocationTargetException expected){require(expected.getCause() instanceof IOException,"wrong signer rejected");}
        PackageManager.candidate.signingInfo.signers=new Object[]{"signed"};PackageManager.candidate.code=102;try{verify.invoke(u,new File("not-a-real.apk"),"0.16.2");throw new AssertionError("same build accepted");}catch(java.lang.reflect.InvocationTargetException expected){require(expected.getCause() instanceof IOException,"same build rejected");}
        require(assets.get()==0&&Activity.launches==0,"automatic and Later paths never download or launch installer");u.onPause();System.out.println("Actual AppUpdates synthetic lifecycle PASS: 5 feed checks, Later persistence, manual, upgrade, offline throttle, future release, same signer and same-build refusal; zero asset requests/installer launches.");
    }
}
