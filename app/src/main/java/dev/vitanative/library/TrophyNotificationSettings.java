package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.view.accessibility.AccessibilityManager;
import java.nio.charset.StandardCharsets;

/** Hosted trophy-only settings. The imported Build 55 native host must not
 * advertise the new position, duration, vibration or volume before rebuild. */
public final class TrophyNotificationSettings {
    private static final String ENABLE="trophy.notice.enabled", CORNER="trophy.notice.corner",
            DURATION="trophy.notice.duration", VOLUME="trophy.notice.volume", VIBRATE="trophy.notice.vibrate";
    private static final int[] DURATIONS={0,3000,5000,8000,12000,20000};
    private TrophyNotificationSettings(){}
    static boolean available(Context c){
        try(var in=c.getAssets().open("nativ/trophy-controls-v1.txt")){
            return "VITANATIVE_TROPHY_CONTROLS_V1".equals(new String(StreamReads.read(in,128),StandardCharsets.US_ASCII).trim());
        }catch(java.io.IOException|RuntimeException unavailable){return false;}
    }
    private static SharedPreferences prefs(Context c,String profile){return new UserProfiles(c).settingsForNoticeProfile(profile);}
    private static int value(SharedPreferences p,String key,int fallback,int min,int max){
        if(p==null)return fallback;
        Object raw=p.getAll().get(key);return raw instanceof Integer n&&n>=min&&n<=max?n:fallback;
    }
    private static boolean flag(SharedPreferences p,String key,boolean fallback){
        Object raw=p==null?null:p.getAll().get(key);return raw instanceof Boolean b?b:fallback;
    }
    static int volume(Context c,String profile){return value(prefs(c,profile),VOLUME,100,0,100);}
    public static boolean vibrates(Context c,String profile){
        return available(c)&&flag(prefs(c,profile),ENABLE,true)&&flag(prefs(c,profile),VIBRATE,false);
    }
    static void configureNative(Context c,String profile,int normal)throws android.system.ErrnoException{
        for(String key:new String[]{"VITANATIVE_TROPHY_NOTICES","VITANATIVE_TROPHY_CORNER","VITANATIVE_TROPHY_VOLUME",
                "VITANATIVE_TROPHY_VIBRATION","VITANATIVE_TROPHY_EXPLICIT_DURATION"})Os.unsetenv(key);
        if(!available(c))return;
        var p=prefs(c,profile);
        Os.setenv("VITANATIVE_TROPHY_NOTICES",flag(p,ENABLE,true)?"1":"0",true);
        Os.setenv("VITANATIVE_TROPHY_CORNER",Integer.toString(value(p,CORNER,0,0,3)),true);
        Os.setenv("VITANATIVE_TROPHY_VOLUME",Integer.toString(volume(c,profile)),true);
        Os.setenv("VITANATIVE_TROPHY_VIBRATION",vibrates(c,profile)?"1":"0",true);
        int requested=DURATIONS[value(p,DURATION,0,0,DURATIONS.length-1)];
        if(requested>0){
            var access=c.getSystemService(AccessibilityManager.class);
            var minimum=p==null?LibraryNoticeDuration.SYSTEM:LibraryNoticeDuration.restore(p.getAll());
            int base=minimum.request(requested);
            int recommended=access==null?base:access.getRecommendedTimeoutMillis(base,
                    AccessibilityManager.FLAG_CONTENT_TEXT|AccessibilityManager.FLAG_CONTENT_ICONS);
            Os.setenv("VITANATIVE_TROPHY_NOTICE_MS",Integer.toString(Math.min(60000,Math.max(base,recommended))),true);
            Os.setenv("VITANATIVE_TROPHY_EXPLICIT_DURATION","1",true);
        }
    }
    static void show(Activity owner){
        if(!available(owner)){
            new ReviewSheet.Builder(owner).setTitle("Trophy notifications")
                    .setMessage("Advanced trophy notification controls require the new native runtime. The built-in popup and default sound still work.")
                    .setPositiveButton("OK",null).show();return;
        }
        String profile=new UserProfiles(owner).active().id();var p=prefs(owner,profile);
        if(p==null)return;
        String[] corners={"Top right","Top left","Bottom right","Bottom left"};
        String[] durations={"Original / accessibility","3 seconds","5 seconds","8 seconds","12 seconds","20 seconds"};
        boolean enabled=flag(p,ENABLE,true),vibrate=flag(p,VIBRATE,false);
        String[] rows={"Notifications: "+(enabled?"On":"Off"),"Position: "+corners[value(p,CORNER,0,0,3)],
                "Duration: "+durations[value(p,DURATION,0,0,DURATIONS.length-1)],
                "Sound volume: "+volume(owner,profile)+"%","Vibration: "+(vibrate?"On":"Off")};
        new ReviewSheet.Builder(owner).setTitle("Trophy notification settings").valueRows()
                .setItems(rows,(d,i)->{
                    if(!new UserProfiles(owner).active().id().equals(profile))return;
                    switch(i){
                        case 0 -> {p.edit().putBoolean(ENABLE,!enabled).apply();show(owner);}
                        case 1 -> choices(owner,p,profile,"Popup position",CORNER,corners,value(p,CORNER,0,0,3));
                        case 2 -> choices(owner,p,profile,"Popup duration",DURATION,durations,value(p,DURATION,0,0,DURATIONS.length-1));
                        case 3 -> {
                            var body=AddGameReviewUi.body(owner);
                            var seek=new android.widget.SeekBar(owner);seek.setMax(100);seek.setProgress(volume(owner,profile));
                            seek.setContentDescription("Trophy sound volume (0 mutes)");
                            var readout=new android.widget.TextView(owner);
                            readout.setText(seek.getProgress()+"%");
                            readout.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
                            if(owner instanceof LibraryActivity library){
                                readout.setTextSize(library.launcherAccessibility().textSp(20));
                                readout.setTextColor(library.launcherColor(BrandColors.TEXT));
                            }else readout.setTextSize(20);
                            body.addView(readout);
                            seek.setMinimumHeight(Math.round(48*owner.getResources().getDisplayMetrics().density));
                            body.addView(seek);
                            seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
                                public void onProgressChanged(android.widget.SeekBar bar,int progress,boolean user){readout.setText(progress+"%");}
                                public void onStartTrackingTouch(android.widget.SeekBar bar){}
                                public void onStopTrackingTouch(android.widget.SeekBar bar){}
                            });
                            new ReviewSheet.Builder(owner).setTitle("Sound volume (0 = mute)").setView(AddGameReviewUi.scroll(owner,body))
                                    .setNegativeButton("Cancel",null).setPositiveButton("Save",(dialog,w)->{
                                        if(new UserProfiles(owner).active().id().equals(profile))p.edit().putInt(VOLUME,seek.getProgress()).apply();
                                        show(owner);
                                    }).show();
                        }
                        case 4 -> {p.edit().putBoolean(VIBRATE,!vibrate).apply();show(owner);}
                    }
                }).setNegativeButton("Done",null).show();
    }
    private static void choices(Activity owner,SharedPreferences p,String profile,String title,String key,String[] choices,int selected){
        new ReviewSheet.Builder(owner).setTitle(title).setSingleChoiceItems(choices,selected,(d,i)->{
            if(new UserProfiles(owner).active().id().equals(profile))p.edit().putInt(key,i).apply();
            d.dismiss();show(owner);
        }).setNegativeButton("Cancel",null).show();
    }
}
