package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.system.Os;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.Toast;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Explicit opt-in host shortcuts. No implicit F-key, turbo, or repeat actions. */
public final class GameplayHotkeys {
    public static final String EXTRA="game_hotkeys_v1";
    private static final String PREFIX="hotkey.v1.";
    private static final int PAD=1<<24, SHIFT=1<<16, CTRL=1<<17, ALT=1<<18, META=1<<19, MODS=SHIFT|CTRL|ALT|META;
    public enum Action {
        QUICK_MENU("Additional quick menu shortcut"),PAUSE_RESUME("Pause / Resume"),SCREENSHOT("Screenshot"),CLIP("Start / stop recording"),
        OVERLAY("Performance overlay"),FRAME_GENERATION("Frame generation settings"),FPS_LIMIT("Cycle verified guest FPS limit"),
        RESOLUTION("Cycle supported render resolution"),RECENTER("Recenter motion"),TOUCH_MODE("Switch direct front/rear touch"),
        RESTART("Restart game (confirm)"),EXIT("Exit game (confirm)");
        final String label;Action(String label){this.label=label;}
    }
    private GameplayHotkeys(){}
    private static boolean padKey(int k){return k>=KeyEvent.KEYCODE_BUTTON_A&&k<=KeyEvent.KEYCODE_BUTTON_MODE
            ||k>=KeyEvent.KEYCODE_DPAD_UP&&k<=KeyEvent.KEYCODE_DPAD_CENTER;}
    private static boolean keyboardKey(int k){
        return k>=KeyEvent.KEYCODE_0&&k<=KeyEvent.KEYCODE_9 || k>=KeyEvent.KEYCODE_A&&k<=KeyEvent.KEYCODE_Z
                || k>=KeyEvent.KEYCODE_F1&&k<=KeyEvent.KEYCODE_F12 || k>=KeyEvent.KEYCODE_NUMPAD_0&&k<=KeyEvent.KEYCODE_NUMPAD_9
                || Set.of(KeyEvent.KEYCODE_SPACE,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_TAB,KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_GRAVE,KeyEvent.KEYCODE_MINUS,KeyEvent.KEYCODE_EQUALS,KeyEvent.KEYCODE_LEFT_BRACKET,
                KeyEvent.KEYCODE_RIGHT_BRACKET,KeyEvent.KEYCODE_BACKSLASH,KeyEvent.KEYCODE_SEMICOLON,KeyEvent.KEYCODE_APOSTROPHE,
                KeyEvent.KEYCODE_COMMA,KeyEvent.KEYCODE_PERIOD,KeyEvent.KEYCODE_SLASH,KeyEvent.KEYCODE_FORWARD_DEL,
                KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_PAGE_UP,KeyEvent.KEYCODE_PAGE_DOWN,KeyEvent.KEYCODE_MOVE_HOME,KeyEvent.KEYCODE_MOVE_END).contains(k);
    }
    private static boolean valid(int v){
        if(v==0)return true;
        if((v&~(PAD|MODS|65535))!=0)return false;
        int k=v&65535;
        return (v&PAD)!=0?(v&MODS)==0&&padKey(k):keyboardKey(k);
    }
    private static int binding(KeyEvent e){
        int k=e.getKeyCode();
        if(e.isFromSource(InputDevice.SOURCE_GAMEPAD)||e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                ||e.isFromSource(InputDevice.SOURCE_DPAD)&&ControllerFamilies.isPad(e.getDevice()))return padKey(k)?PAD|k:0;
        if(!e.isFromSource(InputDevice.SOURCE_KEYBOARD)||!keyboardKey(k))return 0;
        return k|(e.isShiftPressed()?SHIFT:0)|(e.isCtrlPressed()?CTRL:0)|(e.isAltPressed()?ALT:0)|(e.isMetaPressed()?META:0);
    }
    private static String label(int v){
        if(v==0)return "Unassigned";
        int k=v&65535;
        if((v&PAD)!=0)return "Controller "+(padKey(k)&&Arrays.stream(QuickMenuActivation.buttons()).anyMatch(x->x==k)?QuickMenuActivation.buttonLabel(k):KeyEvent.keyCodeToString(k).replace("KEYCODE_",""));
        return ((v&CTRL)!=0?"Ctrl+":"")+((v&ALT)!=0?"Alt+":"")+((v&SHIFT)!=0?"Shift+":"")+((v&META)!=0?"Meta+":"")+KeyEvent.keyCodeToString(k).replace("KEYCODE_","");
    }
    private static String key(Game game,Action a){return (game==null?"":"game."+game.titleId()+".")+PREFIX+a.name();}
    private static int get(SharedPreferences p,Game g,Action a){
        try{int v=p.getInt(key(g,a),p.getInt(key(null,a),0));return valid(v)?v:0;}catch(RuntimeException bad){return 0;}
    }
    static int[] launch(SharedPreferences p,Game g){int[] v=new int[Action.values().length];for(Action a:Action.values())v[a.ordinal()]=get(p,g,a);return v;}
    private static boolean reserved(int v,QuickMenuActivation.Config menu){
        if(v==0)return false;int k=v&65535;
        if((v&PAD)!=0)return (!menu.nativeOwned() && k==KeyEvent.KEYCODE_BUTTON_MODE)
                || menu.has(QuickMenuActivation.PAD)&&(k==menu.first()||k==menu.second());
        return (v&MODS)==0&&menu.has(QuickMenuActivation.KEYBOARD)&&k==menu.keyboard();
    }
    static QuickMenuActivation.Config config(Activity owner,SharedPreferences p,Game game){
        String prefix=game==null?"":"game."+game.titleId()+".";
        int mask=QuickMenuActivation.mask(p.getInt(prefix+QuickMenuActivation.MASK,p.getInt(QuickMenuActivation.MASK,QuickMenuActivation.DEFAULT)));
        int chord=QuickMenuActivation.chord(p.getInt(prefix+QuickMenuActivation.CHORD,p.getInt(QuickMenuActivation.CHORD,QuickMenuActivation.DEFAULT_CHORD)));
        int key=QuickMenuActivation.keyboard(p.getInt(prefix+QuickMenuActivation.KEY,p.getInt(QuickMenuActivation.KEY,KeyEvent.KEYCODE_F10)));
        boolean verified = QuickMenuActivation.verified(owner);
        if (!verified) { mask |= QuickMenuActivation.PAD; chord = QuickMenuActivation.DEFAULT_CHORD; }
        return new QuickMenuActivation.Config(mask,chord>>>16,chord&65535,key,verified);
    }
    static void edit(Activity owner,SharedPreferences p,Game game,Runnable redraw){
        final String profile=new UserProfiles(owner).active().id();
        Action[] actions=Action.values();String[] rows=new String[actions.length];
        var menu = config(owner, p, game);
        int[] snapshot = launch(p, game);
        for (int i = 0; i < rows.length; i++) {
            int v = snapshot[i];
            boolean shared = v != 0 && Arrays.stream(snapshot).filter(value -> value == v).count() > 1;
            rows[i] = actions[i].label + " — " + label(v) + (reserved(v, menu) ? " (quick menu conflict)" : "")
                    + (shared ? " (shared shortcut)" : "");
        }
        var builder=new ReviewSheet.Builder(owner).setTitle("Gameplay hotkeys (optional)").valueRows()
                .setAdapter(ControlPresentationUi.choices(owner,rows,false),(d,i)->capture(owner,p,game,actions[i],profile,redraw))
                .setNegativeButton("Done",null);
        builder.setNeutralButton(game==null?"Restore defaults":"Use profile defaults",(d,i)->{
            if(!profile.equals(new UserProfiles(owner).active().id()))return;var e=p.edit();for(Action a:actions)e.remove(key(game,a));e.apply();redraw.run();});
        builder.show();
    }
    private static void capture(Activity a,SharedPreferences p,Game g,Action action,String profile,Runnable redraw){
        int prior=get(p,g,action);int[] pending={0,-1,-1};long[] when={0};
        var dialog=new ReviewSheet.Builder(a).setTitle(action.label).setView(ControlPresentationUi.notice(a,"Capture a host shortcut","Press and release a keyboard key (modifiers allowed) or a controller button. The chosen shortcut consumes its input during gameplay."))
                .setNegativeButton("Cancel",null).setNeutralButton("Unassign",(d,w)->{
                    if(profile.equals(new UserProfiles(a).active().id())){p.edit().putInt(key(g,action),0).apply();redraw.run();}}).create();
        dialog.setOnKeyListener((d,k,e)->{
            if(k==KeyEvent.KEYCODE_BACK)return false;
            int v=binding(e);if(v==0)return true;
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){pending[0]=v;pending[1]=e.getDeviceId();pending[2]=k;when[0]=e.getDownTime();return true;}
            if(e.getAction()==KeyEvent.ACTION_UP&&k==pending[2]&&e.getDeviceId()==pending[1]&&when[0]==e.getDownTime()&&!e.isCanceled()){
                int selected=pending[0];dialog.dismiss();apply(a,p,g,action,prior,selected,profile,redraw);
            }return true;
        });
        dialog.show();
    }
    static boolean uniqueSwap(int[] snapshot, int old, int selected) {
        if (old == 0 || selected == 0 || old == selected) return false;
        int from = 0, to = 0;
        for (int binding : snapshot) {
            if (binding == old) from++;
            if (binding == selected) to++;
        }
        return from == 1 && to == 1;
    }

    private static void apply(Activity a,SharedPreferences p,Game g,Action action,int old,int selected,String profile,Runnable redraw){
        if(old==selected||!profile.equals(new UserProfiles(a).active().id())||old!=get(p,g,action))return;
        var menu = config(a,p,g);
        var snapshot = launch(p,g);
        java.util.function.BooleanSupplier current = () -> profile.equals(new UserProfiles(a).active().id())
                && menu.equals(config(a,p,g)) && Arrays.equals(snapshot,launch(p,g));
        if(reserved(selected,menu)){Toast.makeText(a,"Reserved by quick-menu activation. Choose another shortcut.",Toast.LENGTH_LONG).show();return;}
        List<Action> overlaps=Arrays.stream(Action.values()).filter(other->other!=action&&get(p,g,other)==selected).collect(StreamLists.immutable());
        Runnable replace=()->{
            if(!current.getAsBoolean())return;
            var e=p.edit();for(Action other:overlaps)e.putInt(key(g,other),0);e.putInt(key(g,action),selected);e.apply();redraw.run();};
        if(overlaps.isEmpty()){
            new ReviewSheet.Builder(a).setTitle("Assign "+label(selected)+"?").setView(ControlPresentationUi.notice(a,"Host shortcut priority","This host shortcut takes priority over the guest's existing binding. No guest profile is deleted."))
                    .setNegativeButton("Cancel",null).setPositiveButton("Assign",(d,i)->replace.run()).show();return;
        }
        var d=new ReviewSheet.Builder(a).setTitle("Conflicting shortcut").setView(ControlPresentationUi.notice(a,"Shared assignment","Also assigned to "+overlaps.stream().map(o->o.label).collect(java.util.stream.Collectors.joining(", "))+". Host shortcuts never execute two commands at once."))
                .setNegativeButton("Cancel",null).setPositiveButton("Replace",(q,i)->replace.run());
        if(overlaps.size()==1 && uniqueSwap(snapshot,old,selected) && !reserved(old,menu))d.setNeutralButton("Swap",(q,i)->{
            Action other=overlaps.get(0);
            if(current.getAsBoolean() && !reserved(old,menu)){
                p.edit().putInt(key(g,other),old).putInt(key(g,action),selected).apply();redraw.run();}
        });d.show();
    }
    public static void configure(Activity owner){
        ControllerFamilies.configure(owner);
        try{Os.setenv("VITANATIVE_HOTKEY_OWNER","1",true);}catch(Exception unavailable){}
    }
    public static final class Dispatch {
        private record Press(Action action,long downTime){}
        private final QuickMenuActivation.Config menu;
        private final int[] configured;
        private final Predicate<Action> allowed;
        private final Consumer<Action> run;
        private final Map<Long,Press> pending=new HashMap<>();
        public Dispatch(Activity a,QuickMenuActivation.Config menu,Predicate<Action> allowed,Consumer<Action> run){
            this.menu=menu;this.allowed=allowed;this.run=run;
            Bundle g=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            int[] raw=g==null?null:g.getIntArray(EXTRA);
            configured=new int[Action.values().length];
            if(raw!=null&&raw.length==configured.length)for(int i=0;i<raw.length;i++)
                if(valid(raw[i])&&!reserved(raw[i],menu))configured[i]=raw[i];
        }
        private static long id(KeyEvent e){return ((long)e.getDeviceId()<<32)|(e.getKeyCode()&0xffffffffL);}
        public boolean handle(KeyEvent e){
            long id=id(e);Press p=pending.get(id);
            if(e.getAction()==KeyEvent.ACTION_UP&&p!=null){pending.remove(id);if(p.action()!=null&&p.downTime()==e.getDownTime()&&!e.isCanceled()&&allowed.test(p.action()))run.accept(p.action());return true;}
            if(e.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(e.getRepeatCount()!=0)return p!=null;
            if(InputDevice.getDevice(e.getDeviceId())==null)return false;
            int v=binding(e);if(v==0)return false;
            for(Action a:Action.values())if(configured[a.ordinal()]==v&&allowed.test(a)){pending.put(id,new Press(a,e.getDownTime()));return true;}
            return false;
        }
        public void cancel(){pending.replaceAll((id,p)->new Press(null,p.downTime()));}
        public void removeDevice(int device){pending.keySet().removeIf(id->(int)(id>>32)==device);}
    }
}
