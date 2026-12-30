package dev.vitanative.library;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Request ordinary Android game-audio focus, without using communication
 * mode, forcing routes, changing system volume or registering noisy-intent pause. */
public final class GameplayAudioFocus {
    private static native void setNativeFocus(int level);
    private final AudioManager audio;
    private AudioFocusRequest request;
    private int generation;
    private boolean bridge;
    public GameplayAudioFocus(Activity owner){
        audio=owner.getSystemService(AudioManager.class);
        if(audio!=null&&AudioSettings.available(owner)){
            try{setNativeFocus(0);bridge=true;}catch(UnsatisfiedLinkError absent){/* old runtime */}
        }
    }
    private void level(int value){
        if(bridge)try{setNativeFocus(value);}catch(UnsatisfiedLinkError missing){bridge=false;}
    }
    public void resume(){
        if(request!=null||audio==null)return;
        int token=++generation;
        level(0);
        var attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        var next=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs).setAcceptsDelayedFocusGain(true).setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(change->{
                    if(token!=generation||request==null)return;
                    switch(change){
                        case AudioManager.AUDIOFOCUS_GAIN -> level(100);
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> level(20);
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,AudioManager.AUDIOFOCUS_LOSS -> level(0);
                        default -> {}
                    }
                },new Handler(Looper.getMainLooper())).build();
        request=next;
        try{
            int result=audio.requestAudioFocus(next);
            if(result==AudioManager.AUDIOFOCUS_REQUEST_GRANTED)level(100);
            // DELAYED or FAILED remains silent. Do not retry in a busy loop.
        }catch(RuntimeException unavailable){
            Log.w("VitaAudio","Android focus request unavailable",unavailable);
        }
    }
    public void pause(){
        ++generation;
        level(0);
        var old=request;request=null;
        if(old!=null&&audio!=null)try{audio.abandonAudioFocusRequest(old);}
        catch(RuntimeException unavailable){Log.w("VitaAudio","Android focus release unavailable",unavailable);}
    }
}
