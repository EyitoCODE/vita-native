"""Host-only AppUpdates entry-point fixture. Android UI/JSON are minimal test doubles;
actual updater, release ordering/validation and scheduling classes are compiled unchanged.
No APK, Android device or internet connection is involved. HTTPS is intercepted process-wide.
"""
from pathlib import Path
import subprocess
import tempfile
import os

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/vitanative/library'
JDK=Path(os.environ.get('VN_JDK',str(ROOT.parent/'.muramasa-build-tools/jdk/jdk-17.0.21.1+2/bin')))
STUBS={
'android/content/SharedPreferences.java': '''package android.content;
import java.util.*; public class SharedPreferences {
 private final Map<String,Object> m=new HashMap<>();
 public String getString(String k,String d){return (String)m.getOrDefault(k,d);} public long getLong(String k,long d){return (Long)m.getOrDefault(k,d);} public boolean contains(String k){return m.containsKey(k);}
 public Editor edit(){return new Editor();} public class Editor { final Map<String,Object> p=new HashMap<>(); public Editor putString(String k,String v){p.put(k,v);return this;} public Editor putLong(String k,long v){p.put(k,v);return this;} public Editor remove(String k){p.put(k,null);return this;} public boolean commit(){p.forEach((k,v)->{if(v==null)m.remove(k);else m.put(k,v);});return true;} public void apply(){commit();} }
}''',
'android/content/Context.java': '''package android.content; public class Context { public static boolean offline; public String getString(int i,Object...v){return i+":"+java.util.Arrays.toString(v);} public <T>T getSystemService(Class<T> t){return t.cast(new android.net.ConnectivityManager());} }''',
'android/net/ConnectivityManager.java': '''package android.net; public class ConnectivityManager { public Object getActiveNetwork(){return android.content.Context.offline?null:new Object();} }''',
'android/content/DialogInterface.java': '''package android.content; public interface DialogInterface { interface OnClickListener {void onClick(DialogInterface d,int n);} interface OnCancelListener {void onCancel(DialogInterface d);} interface OnDismissListener {void onDismiss(DialogInterface d);} }''',
'android/content/Intent.java': '''package android.content; public class Intent { public static final String ACTION_VIEW="view"; public static final int FLAG_GRANT_READ_URI_PERMISSION=1; public Intent(String a){} public Intent(String a,android.net.Uri u){} public Intent setDataAndType(android.net.Uri u,String t){return this;} public Intent addFlags(int f){return this;} public void setClipData(ClipData c){} }''',
'android/content/ClipData.java': '''package android.content; public class ClipData {public static ClipData newRawUri(String s,android.net.Uri u){return new ClipData();}}''',
'android/content/ActivityNotFoundException.java': '''package android.content; public class ActivityNotFoundException extends RuntimeException {}''',
'android/content/pm/PackageInfo.java': '''package android.content.pm; public class PackageInfo {public String packageName="dev.vitanative.library",versionName="0.15.9"; public long code=101; public SigningInfo signingInfo=new SigningInfo(); public long getLongVersionCode(){return code;}}''',
'android/content/pm/SigningInfo.java': '''package android.content.pm; public class SigningInfo {public Object[] signers={"signed"}; public Object[] getApkContentsSigners(){return signers;}}''',
'android/content/pm/PackageManager.java': '''package android.content.pm; public class PackageManager {public static int GET_SIGNING_CERTIFICATES=1; public static PackageInfo installed=new PackageInfo(),candidate; public PackageInfo getPackageInfo(String s,int f)throws NameNotFoundException{return installed;} public PackageInfo getPackageArchiveInfo(String s,int f){return candidate;} public boolean canRequestPackageInstalls(){return false;} public static class NameNotFoundException extends Exception{}}''',
'android/net/Uri.java': '''package android.net; public class Uri {public static Uri parse(String s){return new Uri();}}''',
'android/os/Looper.java': '''package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}''',
'android/os/SystemClock.java': '''package android.os; public class SystemClock {public static long elapsedRealtime(){return System.nanoTime()/1000000;}}''',
'android/os/Handler.java': '''package android.os; import java.util.*; public class Handler {private static final Set<Runnable> queue=new LinkedHashSet<>(); public Handler(Looper l){} public void postDelayed(Runnable r,long delay){queue.add(r);} public void removeCallbacks(Runnable r){queue.remove(r);} public static void runPending(){var copy=List.copyOf(queue);queue.clear();for(var r:copy)r.run();}}''',
'android/provider/Settings.java': '''package android.provider; public class Settings { public static final String ACTION_MANAGE_UNKNOWN_APP_SOURCES="sources";}''',
'android/view/WindowManager.java': '''package android.view; public class WindowManager {public static class BadTokenException extends RuntimeException {}}''',
'android/widget/Toast.java': '''package android.widget; public class Toast {public static final int LENGTH_LONG=1; public static Toast makeText(android.app.Activity a,int s,int l){return new Toast();} public void show(){}}''',
'android/app/Activity.java': '''package android.app; import android.content.*; import android.content.pm.*; import java.util.concurrent.*; public class Activity extends Context {
 public static final int MODE_PRIVATE=0; public static SharedPreferences prefs=new SharedPreferences(); public static BlockingQueue<Runnable> ui=new LinkedBlockingQueue<>(); public static int launches; public boolean focus=true;
 public SharedPreferences getSharedPreferences(String n,int m){return prefs;} public PackageManager getPackageManager(){return new PackageManager();} public String getPackageName(){return "dev.vitanative.library";} public boolean isDestroyed(){return false;} public boolean isFinishing(){return false;} public boolean hasWindowFocus(){return focus;} public void runOnUiThread(Runnable r){ui.add(r);} public void startActivity(Intent i){launches++;} public String getString(int i,Object...v){return i+":"+java.util.Arrays.toString(v);} }''',
'android/app/AlertDialog.java': '''package android.app; import android.content.*; public class AlertDialog implements DialogInterface { public static AlertDialog current; public static int shows; public Object view; public int title,negative,positive; public OnClickListener onNegative,onPositive; public OnCancelListener cancel; public OnDismissListener dismiss; public boolean showing;
 public void setOnDismissListener(OnDismissListener d){dismiss=d;} public void show(){if(current!=null&&current.showing)throw new AssertionError("duplicate dialog");current=this;showing=true;shows++;} public boolean isShowing(){return showing;} public void setCanceledOnTouchOutside(boolean b){} public void dismiss(){showing=false;if(current==this)current=null;if(dismiss!=null)dismiss.onDismiss(this);} public void later(){onNegative.onClick(this,-2);dismiss();} }''',
'dev/vitanative/library/LibraryActivity.java': '''package dev.vitanative.library; class LibraryActivity extends android.app.Activity {boolean ready=true,reviewing; boolean automaticUpdateReady(){return ready;} boolean reviewingUpdates(){return reviewing;} }''',
'dev/vitanative/library/ReviewSheet.java': '''package dev.vitanative.library; import android.app.*; import android.content.*; class ReviewSheet { static class Builder {final AlertDialog d=new AlertDialog(); Builder(Activity a){} Builder setTitle(int i){d.title=i;return this;} Builder setTitle(String s){return this;} Builder setView(Object o){d.view=o;return this;} Builder setNegativeButton(int i,DialogInterface.OnClickListener l){d.negative=i;d.onNegative=l;return this;} Builder setPositiveButton(int i,DialogInterface.OnClickListener l){d.positive=i;d.onPositive=l;return this;} Builder setPositiveButton(String s,DialogInterface.OnClickListener l){d.onPositive=l;return this;} Builder setNeutralButton(String s,DialogInterface.OnClickListener l){return this;} Builder setOnCancelListener(DialogInterface.OnCancelListener l){d.cancel=l;return this;} AlertDialog create(){return d;} AlertDialog show(){d.show();return d;} } }''',
'dev/vitanative/library/AboutPresentationUi.java': '''package dev.vitanative.library; import android.app.Activity; class AboutPresentationUi {static Object release(Activity a,String v,String h,String n){return v+"|"+h+"|"+n;} static Object notice(Activity a,String t,String m){return m;} static class DownloadProgress {Object view; DownloadProgress(Activity a,String s){} void update(int i,String s){} } }''',
'dev/vitanative/library/UpdateApkProvider.java': '''package dev.vitanative.library; import java.io.*; import android.app.Activity; import android.net.Uri; class UpdateApkProvider {static final String MIME="apk"; static File directory(Activity a){return new File(System.getProperty("java.io.tmpdir"),"forbidden-update-test");} static File file(Activity a,String n){return n!=null&&n.matches("[a-f0-9]{64}\\\\.apk")?new File(directory(a),n):null;} static Uri uri(Activity a,File f){return new Uri();} }''',
'org/json/JSONException.java': '''package org.json; public class JSONException extends Exception {public JSONException(String s){super(s);}}''',
'org/json/JSONObject.java': '''package org.json; import java.util.*; public class JSONObject {private final Map<String,Object> m=new HashMap<>(); public JSONObject put(String k,Object v){m.put(k,v);return this;} public String optString(String k){return String.valueOf(m.getOrDefault(k,""));} public boolean optBoolean(String k){return Boolean.TRUE.equals(m.get(k));} public long optLong(String k,long d){Object v=m.get(k);return v instanceof Number n?n.longValue():d;} public JSONArray optJSONArray(String k){Object v=m.get(k);return v instanceof JSONArray a?a:null;} }''',
'org/json/JSONArray.java': '''package org.json; import java.util.*; import java.util.concurrent.*; public class JSONArray {private static final Map<String,List<Object>> feeds=new ConcurrentHashMap<>(); private final List<Object> a; public JSONArray(){a=new ArrayList<>();} public JSONArray(String token)throws JSONException{var f=feeds.get(token);if(f==null)throw new JSONException("Unknown synthetic feed");a=new ArrayList<>(f);} public JSONArray put(Object v){a.add(v);return this;} public int length(){return a.size();} public JSONObject optJSONObject(int i){Object v=a.get(i);return v instanceof JSONObject o?o:null;} public String toString(){String id="fixture-feed-"+feeds.size();feeds.put(id,List.copyOf(a));return id;} }''',
}

def main():
    import re
    strings=sorted(set(re.findall(r'R\.string\.(\w+)',(JAVA/'AppUpdates.java').read_text()+ (JAVA/'OnlineRequests.java').read_text())))
    stubs=dict(STUBS)
    stubs['dev/vitanative/library/R.java']='package dev.vitanative.library; public class R {public static class string {'+''.join(f'public static final int {s}={i};' for i,s in enumerate(strings,1))+'}}'
    with tempfile.TemporaryDirectory(prefix='vn-update-host-') as tmp:
        tmp=Path(tmp); source=tmp/'src'; out=tmp/'out'; out.mkdir()
        for name,data in stubs.items():
            p=source/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(data,encoding='utf8')
        files=[JAVA/n for n in ('AppUpdates.java','UpdateCheckSchedule.java','UpdateVersion.java','UpdateRelease.java','UpdateCachePublication.java','OnlineRequests.java','LibraryRefreshPolicy.java')]
        fixtures=[ROOT/'tests/fixtures/app-updates/ForegroundUpdateCheck.java']+[ROOT/'tests'/n for n in ('UpdateCheckScheduleTest.java','UpdateReleaseTest.java','UpdateCachePublicationTest.java','FixtureFiles.java')]
        exe=lambda n:str(JDK/(n+('.exe' if os.name=='nt' else '')))
        subprocess.run([exe('javac'),'-d',str(out),*[str(p) for p in sorted(source.rglob('*.java'))+files+fixtures]],check=True)
        for test in ('UpdateCheckScheduleTest','UpdateReleaseTest','UpdateCachePublicationTest','ForegroundUpdateCheck'):
            subprocess.run([exe('java'),'-cp',str(out),'dev.vitanative.library.'+test],check=True)

if __name__=='__main__':main()
