package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.InputDevice;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Short, opt-in launcher cues. No gameplay, trophy or notification state is shared. */
final class LibraryFeedback {
    enum Cue {
        MOVE("Navigation", AudioManager.FX_FOCUS_NAVIGATION_DOWN),
        SELECT("Confirm", AudioManager.FX_KEY_CLICK),
        BACK("Cancel", AudioManager.FX_FOCUS_NAVIGATION_LEFT),
        PLAY("Launch", AudioManager.FX_FOCUS_NAVIGATION_UP);
        final String label;
        final int effect;
        Cue(String label, int effect) { this.label = label; this.effect = effect; }
        String key(String kind) { return "launcher_feedback." + kind + "." + name(); }
    }

    private static final int PICK = 6206;
    private static final String VOLUME = "launcher_feedback.volume", POWER = "launcher_feedback.power";
    private static final String SCREEN = "launcher_feedback.touch", PAD = "launcher_feedback.controller";
    private static final String PROFILE = "feedback_picker_profile", SOUND = "feedback_picker_sound";
    private final Activity activity;
    private final SharedPreferences prefs;
    private final UserProfiles profiles;
    private String pendingProfile;
    private Cue pending;
    private AudioTrack track;
    private long lastMove;
    private boolean reading;

    LibraryFeedback(Activity activity, SharedPreferences prefs, UserProfiles profiles, Bundle state) {
        this.activity = activity;
        this.prefs = prefs;
        this.profiles = profiles;
        if (state != null) {
            pendingProfile = state.getString(PROFILE);
            int index = state.getInt(SOUND, -1);
            if (index >= 0 && index < Cue.values().length) pending = Cue.values()[index];
        }
    }

    static List<String> keys() {
        var keys = new ArrayList<>(List.of(VOLUME, POWER, SCREEN, PAD));
        for (var cue : Cue.values())
            for (String kind : List.of("sound", "buzz", "pcm")) keys.add(cue.key(kind));
        return List.copyOf(keys);
    }

    static int level(int percent) { return Math.max(0, Math.min(100, percent)); }

    static boolean vibrate(boolean action, boolean touchscreen, boolean controller, int device) {
        return action && (device < 0 ? touchscreen : controller);
    }

    void save(Bundle state) {
        if (pending == null) return;
        state.putString(PROFILE, pendingProfile);
        state.putInt(SOUND, pending.ordinal());
    }

    void release() {
        if (track != null) {
            track.release();
            track = null;
        }
    }

    void emit(Cue cue, int device) {
        if (cue == Cue.MOVE) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastMove < 65) return;
            lastMove = now;
        }
        if (prefs.getBoolean(cue.key("sound"), false)) sound(cue);
        if (!vibrate(prefs.getBoolean(cue.key("buzz"), false), prefs.getBoolean(SCREEN, false),
                prefs.getBoolean(PAD, false), device)) return;
        int power = level(prefs.getInt(POWER, 50));
        if (power == 0) return;
        try {
            InputDevice pad = device < 0 ? null : InputDevice.getDevice(device);
            Vibrator motor = device < 0 ? activity.getSystemService(Vibrator.class)
                    : pad == null ? null : pad.getVibrator();
            if (motor != null && motor.hasVibrator())
                motor.vibrate(VibrationEffect.createOneShot(cue == Cue.MOVE ? 12 : 24, power * 255 / 100));
        } catch (RuntimeException unavailable) { /* Disconnected controller or disabled vibrator. */ }
    }

    private void sound(Cue cue) {
        float volume = level(prefs.getInt(VOLUME, 50)) / 100f;
        if (volume == 0) return;
        try {
            release();
            String data = prefs.getString(cue.key("pcm"), null);
            if (data == null) {
                activity.getSystemService(AudioManager.class).playSoundEffect(cue.effect, volume);
                return;
            }
            if (data.length() > 130000) return;
            short[] pcm = AchievementChimePcm.decode(new ByteArrayInputStream(Base64.getDecoder().decode(data)));
            track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(AchievementChimePcm.RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.length * 2).setTransferMode(AudioTrack.MODE_STATIC).build();
            track.setVolume(volume);
            if (track.write(pcm, 0, pcm.length) == pcm.length) track.play();
        } catch (IOException | RuntimeException unavailable) { release(); }
    }

    private String status(String key) { return prefs.getBoolean(key, false) ? "On" : "Off"; }

    void show() {
        var rows = new ArrayList<String>();
        rows.add("Sound volume · " + level(prefs.getInt(VOLUME, 50)) + "%");
        rows.add("Vibration intensity · " + level(prefs.getInt(POWER, 50)) + "%");
        rows.add("Touchscreen vibration · " + status(SCREEN));
        rows.add("Controller vibration · " + status(PAD));
        for (var cue : Cue.values()) {
            rows.add(cue.label + " sound · " + status(cue.key("sound")));
            rows.add(cue.label + " vibration · " + status(cue.key("buzz")));
            rows.add(cue.label + " cue · " + (prefs.contains(cue.key("pcm")) ? "Custom WAV" : "System"));
        }
        new ReviewSheet.Builder(activity).setTitle("Library sounds and vibration").valueRows()
                .setAdapter(SettingsReviewUi.rows(activity, rows.toArray(new String[0])), (d, i) -> {
                    if (i < 2) {
                        new ReviewSheet.Builder(activity).setTitle(i == 0 ? "Volume" : "Intensity")
                                .setItems(new String[]{"0%", "25%", "50%", "75%", "100%"}, (s, n) -> {
                                    prefs.edit().putInt(i == 0 ? VOLUME : POWER, n * 25).apply();
                                    show();
                                }).show();
                    } else if (i < 4) toggle(i == 2 ? SCREEN : PAD);
                    else {
                        Cue cue = Cue.values()[(i - 4) / 3];
                        switch ((i - 4) % 3) {
                            case 0 -> toggle(cue.key("sound"));
                            case 1 -> toggle(cue.key("buzz"));
                            case 2 -> choose(cue);
                        }
                    }
                }).setNegativeButton("Close", null).show();
    }

    private void toggle(String key) {
        prefs.edit().putBoolean(key, !prefs.getBoolean(key, false)).apply();
        show();
    }

    private void choose(Cue cue) {
        new ReviewSheet.Builder(activity).setTitle(cue.label)
                .setNegativeButton(R.string.cancel, null)
                .setAdapter(SettingsReviewUi.rows(activity, new String[]{"Preview", "Import WAV (up to one second)", "Use system sound"}), (d, i) -> {
                    if (i == 0) sound(cue);
                    else if (i == 2) prefs.edit().remove(cue.key("pcm")).apply();
                    else if (!reading) {
                        pending = cue;
                        pendingProfile = profiles.active().id();
                        try {
                            activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PICK);
                        } catch (android.content.ActivityNotFoundException e) {
                            pending = null;
                            Toast.makeText(activity, "No file picker available.", Toast.LENGTH_SHORT).show();
                        }
                    }
                }).show();
    }

    boolean result(int request, int result, Intent data) {
        if (request != PICK) return false;
        Cue cue = pending;
        String profile = pendingProfile;
        pending = null;
        if (cue == null || result != Activity.RESULT_OK || data == null || data.getData() == null
                || !profiles.active().id().equals(profile)) return true;
        reading = true;
        new Thread(() -> {
            String encoded = null;
            try (var input = activity.getContentResolver().openInputStream(data.getData())) {
                if (input != null) encoded = Base64.getEncoder().encodeToString(
                        AchievementChimePcm.encode(AchievementChimePcm.wav(input)));
            } catch (IOException | RuntimeException invalid) { encoded = null; }
            String validated = encoded;
            activity.runOnUiThread(() -> {
                reading = false;
                if (activity.isFinishing() || activity.isDestroyed() || !profiles.active().id().equals(profile)) return;
                if (validated == null) {
                    Toast.makeText(activity, "Choose a short PCM WAV file.", Toast.LENGTH_LONG).show();
                    return;
                }
                new ReviewSheet.Builder(activity).setTitle("Use this sound for " + cue.label + "?")
                        .setView(SettingsReviewUi.message(activity, "Validated WAV", "Save this cue for the active profile. The original file is not modified."))
                        .setPositiveButton("Use sound", (d, i) -> {
                            if (profiles.active().id().equals(profile))
                                prefs.edit().putString(cue.key("pcm"), validated).apply();
                        }).setNegativeButton("Cancel", null).show();
            });
        }, "library-wav").start();
        return true;
    }
}
