package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** The picker gets one read grant; the app retains only short, validated PCM, not the source URI. */
final class AchievementSoundSettings {
    private static final int PICK = 34;
    private static final String STATE = "achievement_sound_picker_profile";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String pickerProfile;
    private int pickerTier;
    private static final String[] TIERS={"Profile default","Platinum","Gold","Silver","Bronze"};
    private AudioTrack preview;
    private boolean busy;

    AchievementSoundSettings(Activity activity, Bundle saved) {
        this.activity = activity;
        pickerProfile = saved == null ? null : saved.getString(STATE);
        pickerTier=saved==null?0:Math.max(0,Math.min(4,saved.getInt(STATE+"_tier")));
    }

    void save(Bundle state) { state.putString(STATE, pickerProfile);state.putInt(STATE+"_tier",pickerTier); }

    void show() {
        if(busy)return;
        String profile=new UserProfiles(activity).active().id();
        if(TrophyNotificationSettings.available(activity))
            new ReviewSheet.Builder(activity).setTitle("Choose trophy sound tier")
                    .setAdapter(SettingsReviewUi.rows(activity, TIERS),(d,i)->showTier(profile,i)).setNegativeButton("Cancel",null).show();
        else showTier(profile,0);
    }
    private void showTier(String profile,int tier){
        work(()->{
            short[] pcm=AchievementChime.read(activity,profile,tier);
            short[] effective=pcm==null&&tier!=0?AchievementChime.read(activity,profile,0):pcm;
            onUi(()->menu(profile,tier,pcm,effective));
        });
    }
    private void menu(String profile,int tier,short[] current,short[] effective){
        if(!new UserProfiles(activity).active().id().equals(profile))return;
        String label=current==null?(tier==0?"Built-in sound":"Inherit default"):current.length==0?"Muted":"Custom sound";
        String[] rows={"Preview current sound","Choose a WAV file","Use built-in sound",tier==0?"Mute default sounds":"Mute this tier",
                tier==0?"Reset default":"Inherit profile default"};
        new ReviewSheet.Builder(activity).setTitle(TIERS[tier]+": "+label)
                .setAdapter(SettingsReviewUi.rows(activity, rows),(d,i)->{
                    switch(i){
                        case 0 -> {if(effective!=null&&effective.length==0)notice("This cue is muted.");
                            else play(effective==null?AchievementChimePcm.builtIn():effective);}
                        case 1 -> choose(profile,tier);
                        case 2 -> set(profile,tier,tier==0?null:AchievementChimePcm.builtIn(),"Built-in sound selected.");
                        case 3 -> set(profile,tier,new short[0],"Trophy cue muted.");
                        case 4 -> set(profile,tier,null,"Default sound restored.");
                    }
                }).setNegativeButton("Close",null).show();
    }

    private void choose(String profile,int tier) {
        stop();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pickerProfile = profile;pickerTier=tier;
        try {
            activity.startActivityForResult(intent, PICK);
        } catch (android.content.ActivityNotFoundException unavailable) {
            pickerProfile = null;
            notice("No Android file picker is available.");
        }
    }

    boolean result(int request, int result, Intent data) {
        if (request != PICK) return false;
        String profile = pickerProfile;int tier=pickerTier;
        pickerProfile = null;pickerTier=0;
        if (profile == null || result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        work(() -> {
            short[] pcm;
            try (var input = activity.getContentResolver().openInputStream(data.getData())) {
                if (input == null) throw new IOException("Could not read the selected WAV.");
                pcm = AchievementChimePcm.wav(input);
            } catch (SecurityException unavailable) {
                throw new IOException("Android did not grant access to the selected WAV.");
            }
            onUi(() -> confirm(profile,tier,pcm));
        });
        return true;
    }

    private void confirm(String profile,int tier,short[] pcm) {
        AlertDialog dialog = new ReviewSheet.Builder(activity).setTitle("Use this achievement sound?")
                .setView(SettingsReviewUi.message(activity, TIERS[tier], "Preview the sound before saving it for this profile."))
                .setPositiveButton("Use sound", (d, which) -> set(profile,tier,pcm,"Custom achievement sound saved."))
                .setNegativeButton("Cancel", null).setNeutralButton("Preview", null).create();
        dialog.setOnDismissListener(d -> stop());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> play(pcm));
    }

    private void set(String profile,int tier,short[] pcm,String feedback) {
        stop();
        work(() -> {
            if(!new UserProfiles(activity).active().id().equals(profile))throw new IOException("Profile changed.");
            AchievementChime.write(activity,profile,tier,pcm);
            onUi(() -> notice(feedback));
        });
    }

    private void play(short[] pcm) {
        stop();
        try {
            var attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            var format = new AudioFormat.Builder().setSampleRate(AchievementChimePcm.RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
            preview = new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
            if (preview.getState() == AudioTrack.STATE_UNINITIALIZED
                    || preview.write(pcm, 0, pcm.length, AudioTrack.WRITE_BLOCKING) != pcm.length
                    || preview.getState() != AudioTrack.STATE_INITIALIZED)
                throw new IllegalStateException("Audio unavailable");
            if(TrophyNotificationSettings.available(activity))preview.setVolume(TrophyNotificationSettings.volume(activity,new UserProfiles(activity).active().id())/100f);
            preview.play();
            AudioTrack started = preview;
            handler.postDelayed(() -> { if (preview == started) stop(); }, 350 + pcm.length * 1000L / AchievementChimePcm.RATE);
        } catch (RuntimeException unavailable) {
            stop();
            notice("Could not play the preview on this device.");
        }
    }

    void stop() {
        AudioTrack old = preview;
        preview = null;
        if (old != null) old.release();
    }

    private void notice(String message) {
        if (activity instanceof LibraryActivity library) library.launcherFeedback(message, Toast.LENGTH_LONG);
        else Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private interface Job { void run() throws IOException; }
    private void work(Job job) {
        if (busy) return;
        busy = true;
        IO.execute(() -> {
            try {
                job.run();
            } catch (IOException unavailable) {
                String detail = unavailable.getMessage();
                boolean validation = detail != null && (detail.startsWith("Choose a") || detail.startsWith("This WAV"));
                onUi(() -> notice(validation ? detail
                        : "Could not read or save the sound. Your previous setting is unchanged."));
            } catch (RuntimeException unavailable) {
                onUi(() -> notice("Could not read or save the sound. Your previous setting is unchanged."));
            }
        });
    }

    private void onUi(Runnable action) {
        activity.runOnUiThread(() -> {
            busy = false;
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }
}
