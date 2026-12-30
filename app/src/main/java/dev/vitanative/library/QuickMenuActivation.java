package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.view.InputDevice;
import android.view.KeyEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Profile/game launch policy. No disabled methods are given a hidden
 * shortcut on the verified Android-owned native route. */
public final class QuickMenuActivation {
    public static final int BACK=1,PAD=2,LEFT=4,FLOAT=8,KEYBOARD=16,RIGHT=32,DEFAULT=BACK|PAD|LEFT,ALL=63;
    public static final String MASK="menu_activation", CHORD="menu_chord", KEY="menu_keyboard";
    private static final int[] BUTTONS={KeyEvent.KEYCODE_BUTTON_START,KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_L1,KeyEvent.KEYCODE_BUTTON_R1,KeyEvent.KEYCODE_BUTTON_L2,KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL,KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_BUTTON_X,KeyEvent.KEYCODE_BUTTON_Y};
    public static final int DEFAULT_CHORD=(KeyEvent.KEYCODE_BUTTON_START<<16)|KeyEvent.KEYCODE_BUTTON_SELECT;
    private static native boolean requestNativeToggle();
    public record Config(int mask,int first,int second,int keyboard,boolean nativeOwned) {
        public boolean has(int bit){return (mask&bit)!=0;}
        public boolean toggleNative(){if(!nativeOwned)return false;try{return requestNativeToggle();}catch(UnsatisfiedLinkError absent){return false;}}
    }
    public static int mask(int n){return n>0&&(n&~ALL)==0?n:DEFAULT;}
    private static boolean validButton(int n){for(int k:BUTTONS)if(k==n)return true;return false;}
    public static int chord(int packed){
        int a=packed>>>16,b=packed&65535;
        return validButton(a)&&validButton(b)&&a!=b?packed:DEFAULT_CHORD;
    }
    public static int keyboard(int n){return n==KeyEvent.KEYCODE_F11?n:KeyEvent.KEYCODE_F10;}
    static int[] buttons(){return BUTTONS.clone();}
    static String buttonLabel(int k){return switch(k){
        case KeyEvent.KEYCODE_BUTTON_START->"Start";case KeyEvent.KEYCODE_BUTTON_SELECT->"Select / Back";
        case KeyEvent.KEYCODE_BUTTON_L1->"L1";case KeyEvent.KEYCODE_BUTTON_R1->"R1";
        case KeyEvent.KEYCODE_BUTTON_L2->"L2";case KeyEvent.KEYCODE_BUTTON_R2->"R2";
        case KeyEvent.KEYCODE_BUTTON_THUMBL->"L3";case KeyEvent.KEYCODE_BUTTON_THUMBR->"R3";
        case KeyEvent.KEYCODE_BUTTON_A->"A";case KeyEvent.KEYCODE_BUTTON_B->"B";
        case KeyEvent.KEYCODE_BUTTON_X->"X";case KeyEvent.KEYCODE_BUTTON_Y->"Y";default->"?";
    };}
    static String chordLabel(int n){int c=chord(n);return buttonLabel(c>>>16)+" + "+buttonLabel(c&65535);}
    public static Config defaults(){return new Config(DEFAULT,DEFAULT_CHORD>>>16,DEFAULT_CHORD&65535,KeyEvent.KEYCODE_F10,false);}
    static boolean verified(Context c){
        try(var in=c.getAssets().open("nativ/menu-activation-v1.txt")){
            byte[] b=StreamReads.read(in,65);
            return b.length<=64&&"VITANATIVE_MENU_ACTIVATION_V1".equals(new String(b,StandardCharsets.US_ASCII).trim());
        }catch(IOException|RuntimeException unavailable){return false;}
    }
    public static Config configure(Activity a){
        Intent i=a.getIntent();
        int m=mask(i.getIntExtra("vita_"+MASK,DEFAULT)),c=chord(i.getIntExtra("vita_"+CHORD,DEFAULT_CHORD));
        boolean verified=verified(a);
        try{
            Os.setenv("VITANATIVE_ANDROID_MENU_OWNER",verified?"1":"0",true);
        }catch(Exception unavailable){verified=false;}
        // Build 55 SDL also implements Start+Select/Guide on its own. Until
        // that path is gated, don't pretend a remap or disable is exclusive.
        if(!verified){m|=PAD;c=DEFAULT_CHORD;}
        return new Config(m,c>>>16,c&65535,keyboard(i.getIntExtra("vita_"+KEY,KeyEvent.KEYCODE_F10)),verified);
    }

    /** Near-simultaneous same-pad chord. Buffer only the first selected
     * button for 140 ms: a solo tap replays its original down/up, while a
     * recognized chord never sends either down into guest gameplay. No chord
     * assembled across controllers or long-held gameplay buttons. */
    public static final class Chord {
        private static final long WINDOW=140;
        private final Config config;
        private final Consumer<KeyEvent> forward;
        private final Runnable open;
        private final BooleanSupplier active;
        private final Handler main=new Handler(Looper.getMainLooper());
        private final HashMap<Integer,State> states=new HashMap<>();
        private static final class State {
            int consumed;
            KeyEvent pending;
            int pendingBit;
            Runnable timer;
            final KeyEvent[] forwarded=new KeyEvent[2];
            final Runnable[] soloRelease=new Runnable[2];
            int held(){return (pending!=null?pendingBit:0)|(forwarded[0]!=null?1:0)|(forwarded[1]!=null?2:0);}
        }
        public Chord(Config config,Consumer<KeyEvent> forward,Runnable open,BooleanSupplier active){
            this.config=config;this.forward=forward;this.open=open;this.active=active;
        }
        private int bit(KeyEvent e){return e.getKeyCode()==config.first()?1:e.getKeyCode()==config.second()?2:0;}
        private static boolean pad(KeyEvent e){
            int s=e.getSource();
            return (s&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD
                    ||(s&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK;
        }
        private void clearPending(State s){
            if(s.timer!=null)main.removeCallbacks(s.timer);
            s.timer=null;s.pending=null;s.pendingBit=0;
        }
        private static KeyEvent canceledUp(KeyEvent down){
            return new KeyEvent(down.getDownTime(),android.os.SystemClock.uptimeMillis(),KeyEvent.ACTION_UP,down.getKeyCode(),0,
                    down.getMetaState(),down.getDeviceId(),down.getScanCode(),down.getFlags()|KeyEvent.FLAG_CANCELED,down.getSource());
        }
        private void flush(State s){
            KeyEvent event=s.pending;int bit=s.pendingBit;clearPending(s);
            if(event==null)return;
            if(active.getAsBoolean()){s.forwarded[bit==1?0:1]=event;forward.accept(event);}
            else s.consumed|=bit;
        }
        public boolean handle(KeyEvent event){
            if(!config.has(PAD)||!pad(event)||InputDevice.getDevice(event.getDeviceId())==null)return false;
            int bit=bit(event);if(bit==0)return false;
            int device=event.getDeviceId();
            State s=states.get(device);
            if(s==null){
                if(event.getAction()!=KeyEvent.ACTION_DOWN||!active.getAsBoolean())return false;
                if(states.size()>=16)states.entrySet().removeIf(e->InputDevice.getDevice(e.getKey())==null||e.getValue().held()==0);
                if(states.size()>=16)return false;
                s=new State();states.put(device,s);
            }
            if(event.getAction()==KeyEvent.ACTION_UP){
                if((s.consumed&bit)!=0){s.consumed&=~bit;return true;}
                if(s.pendingBit==bit){
                    KeyEvent down=s.pending;clearPending(s);
                    if(!event.isCanceled()&&active.getAsBoolean()){
                        // Do not deliver down/up in one SDL pump for a short
                        // solo tap: allow a guest input poll to observe it.
                        int index=bit==1?0:1;
                        State state=s;
                        state.forwarded[index]=down;forward.accept(down);
                        KeyEvent up=new KeyEvent(event);
                        Runnable release=()->{
                            state.soloRelease[index]=null;
                            if(state.forwarded[index]==down){state.forwarded[index]=null;forward.accept(up);}
                        };
                        state.soloRelease[index]=release;
                        main.postDelayed(release,24);
                    }
                    return true;
                }
                if(s.forwarded[bit==1?0:1]!=null){s.forwarded[bit==1?0:1]=null;return false;}
                return false;
            }
            if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(event.getRepeatCount()!=0){
                if((s.consumed&bit)!=0)return true;
                if(s.pendingBit==bit)flush(s);
                return (s.consumed&bit)!=0;
            }
            // A dialog may have consumed an earlier release. A fresh down
            // clears that stale suppression, never a held/repeat event.
            s.consumed&=~bit;
            int index=bit==1?0:1;
            if(s.soloRelease[index]!=null){
                Runnable release=s.soloRelease[index];main.removeCallbacks(release);release.run();
            }
            if(!active.getAsBoolean())return false;
            if(s.pendingBit==bit)return true;
            if(s.pending!=null){
                if(event.getEventTime()-s.pending.getEventTime()<=WINDOW && event.getEventTime()>=s.pending.getEventTime()){
                    clearPending(s);s.consumed|=3;cancelAll();open.run();return true;
                }
                flush(s);
            }
            if(s.held()!=0){s.forwarded[bit==1?0:1]=new KeyEvent(event);return false;}
            s.pending=new KeyEvent(event);s.pendingBit=bit;
            final State state=s;s.timer=()->flush(state);main.postDelayed(s.timer,WINDOW);
            return true;
        }
        /** Cancel pending presses and balance only presses actually delivered
         * on menu entry, window focus loss or backgrounding. */
        public void cancelDevice(int id){
            State s=states.remove(id);
            if(s!=null)cancelState(s);
        }
        public void cancelAll(){
            for(State s:states.values())cancelState(s);
        }
        private void cancelState(State s){
                if(s.pending!=null){s.consumed|=s.pendingBit;clearPending(s);}
                for(int i=0;i<2;i++){
                    if(s.soloRelease[i]!=null){main.removeCallbacks(s.soloRelease[i]);s.soloRelease[i]=null;}
                    if(s.forwarded[i]!=null){
                        forward.accept(canceledUp(s.forwarded[i]));s.forwarded[i]=null;s.consumed|=1<<i;
                    }
                }
        }
    }
}
