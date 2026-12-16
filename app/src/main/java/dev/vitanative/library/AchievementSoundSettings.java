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
    private AudioTrack preview;
    private boolean busy;

    AchievementSoundSettings(Activity activity, Bundle saved) {
        this.activity = activity;
        pickerProfile = saved == null ? null : saved.getString(STATE);
    }

    void save(Bundle state) { state.putString(STATE, pickerProfile); }

    void show() {
        if (busy) return;
        String profile = new UserProfiles(activity).active().id();
        work(() -> {
            short[] pcm = AchievementChime.read(activity, profile);
            onUi(() -> menu(profile, pcm));
        });
    }

    private void menu(String profile, short[] current) {
        String label = current == null ? "Built-in sound" : current.length == 0 ? "Muted" : "Custom WAV";
        new AlertDialog.Builder(activity).setTitle("Achievement sound: " + label)
                .setItems(new String[]{"Preview current sound", "Choose a WAV file", "Use built-in sound", "Mute achievement sounds"},
                        (d, index) -> {
                            switch (index) {
                                case 0 -> {
                                    if (current != null && current.length == 0) {
                                        notice("Achievement sounds are muted.");
                                    } else {
                                        play(current == null ? AchievementChimePcm.builtIn() : current);
                                    }
                                }
                                case 1 -> choose(profile);
                                case 2 -> set(profile, null, "Built-in achievement sound restored.");
                                case 3 -> set(profile, new short[0], "Achievement sounds muted for this profile.");
                                default -> {}
                            }
                        }).setNegativeButton("Close", null).show();
    }

    private void choose(String profile) {
        stop();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pickerProfile = profile;
        try {
            activity.startActivityForResult(intent, PICK);
        } catch (android.content.ActivityNotFoundException unavailable) {
            pickerProfile = null;
            notice("No Android file picker is available.");
        }
    }

    boolean result(int request, int result, Intent data) {
        if (request != PICK) return false;
        String profile = pickerProfile;
        pickerProfile = null;
        if (profile == null || result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        work(() -> {
            short[] pcm;
            try (var input = activity.getContentResolver().openInputStream(data.getData())) {
                if (input == null) throw new IOException("Could not read the selected WAV.");
                pcm = AchievementChimePcm.wav(input);
            } catch (SecurityException unavailable) {
                throw new IOException("Android did not grant access to the selected WAV.");
            }
            onUi(() -> confirm(profile, pcm));
        });
        return true;
    }

    private void confirm(String profile, short[] pcm) {
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Use this achievement sound?")
                .setMessage("Preview the sound before saving it for this profile.")
                .setPositiveButton("Use sound", (d, which) -> set(profile, pcm, "Custom achievement sound saved."))
                .setNegativeButton("Cancel", null).setNeutralButton("Preview", null).create();
        dialog.setOnDismissListener(d -> stop());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> play(pcm));
    }

    private void set(String profile, short[] pcm, String feedback) {
        stop();
        work(() -> {
            AchievementChime.write(activity, profile, pcm);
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

    private void notice(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }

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
