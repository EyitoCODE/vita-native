package dev.vitanative.library;

import android.os.Build;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.util.Arrays;
import java.util.Locale;

/** Visual diagnostic identity only. Never chooses or persists a gameplay layout. */
enum ControllerVisualModel {
    GENERIC("generic","Generic controller"),
    RP6_STICK_TOP("rp6_stick_top","Retroid Pocket 6 — stick above D-pad"),
    RP6_DPAD_TOP("rp6_dpad_top","Retroid Pocket 6 — D-pad above stick"),
    DUALSENSE("dualsense","DualSense"),
    DUALSHOCK4("dualshock4","DualShock 4"),
    XBOX_ONE("xbox_one","Xbox One family"),
    XBOX_SERIES("xbox_series","Xbox Series controller"),
    SWITCH_PRO("switch_pro","Nintendo Switch Pro Controller"),
    STEAM_DECK("steam_deck","Steam Deck");

    final String key, label;
    ControllerVisualModel(String key,String label){this.key=key;this.label=label;}
    record Detection(ControllerVisualModel model,String note) {}

    static ControllerVisualModel byKey(String key) {
        for(var model:values()) if(model.key.equals(key)) return model;
        return GENERIC;
    }
    private static String normal(String s) {
        return s==null||s.length()>160?"":s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
    }
    // Exact IDs cross-checked against the pinned SDL controller_list.h and usb_ids.h.
    // OEM adapters, Edge, Elite, Access and Joy-Con are deliberately not guessed.
    private static ControllerVisualModel identified(int vendor,int product) {
        if(vendor==0x054c)return switch(product) {
            case 0x05c4,0x09cc -> DUALSHOCK4;
            case 0x0ce6 -> DUALSENSE;
            default -> GENERIC;
        };
        if(vendor==0x045e)return switch(product) {
            case 0x02d1,0x02dd,0x02ea,0x02e0,0x02fd,0x0b20 -> XBOX_ONE;
            case 0x0b12,0x0b13 -> XBOX_SERIES;
            default -> GENERIC;
        };
        if(vendor==0x057e&&product==0x2009)return SWITCH_PRO;
        if(vendor==0x28de&&product==0x1205)return STEAM_DECK;
        return GENERIC;
    }
    private static ControllerVisualModel exactName(String name) {
        return switch(normal(name)) {
            case "dualsense wireless controller","sony interactive entertainment dualsense wireless controller",
                    "sony dualsense controller","dualsense" -> DUALSENSE;
            case "dualshock 4 wireless controller","dualshock 4","sony dualshock 4" -> DUALSHOCK4;
            case "xbox one controller","xbox one s controller" -> XBOX_ONE;
            case "xbox series controller","xbox series x controller","xbox series x/s controller" -> XBOX_SERIES;
            case "nintendo switch pro controller","switch pro controller" -> SWITCH_PRO;
            case "steam deck controller","steam deck" -> STEAM_DECK;
            default -> GENERIC;
        };
    }
    static Detection detect(boolean pad,boolean external,int vendor,int product,String name,
                            String manufacturer,String buildModel) {
        if(!pad)return new Detection(GENERIC,"No active physical controller reported.");
        var id=identified(vendor,product);
        var reported=exactName(name);
        String normalized=normal(name);
        // A positive indication of another variant invalidates the guessed shell.
        // This is conservative even if an adapter reused a standard product ID.
        boolean variant=normalized.contains("dualsense edge")||normalized.contains("xbox elite")
                ||normalized.contains("adaptive controller")||normalized.contains("access controller")
                ||normalized.contains("joy-con");
        if(id!=GENERIC&&(variant||reported!=GENERIC&&reported!=id))
            return new Detection(GENERIC,"Android reports conflicting controller identifiers. Choose the visual manually.");
        if(id!=GENERIC)return new Detection(id,"Android reported a recognized vendor/product ID.");
        String maker=normal(manufacturer),model=normal(buildModel);
        if(!external&&(maker.equals("retroid")||maker.equals("goretroid"))
                &&(model.equals("retroid pocket 6")||model.equals("rp6"))) {
            // The console name does not distinguish its two different physical layouts.
            return new Detection(GENERIC,"Retroid Pocket 6 reported; stick/D-pad variant is not verified. Choose the visual manually.");
        }
        if(reported!=GENERIC)return new Detection(GENERIC,"Controller name is recognized but its exact product ID is not verified. Choose the visual manually.");
        return new Detection(GENERIC,"Exact controller model is not verified. Choose the visual manually or use Generic.");
    }
    static Detection detect(InputDevice d) {
        if(!ControllerFamilies.isPad(d))return detect(false,false,0,0,null,null,null);
        return detect(true,d.isExternal(),d.getVendorId(),d.getProductId(),d.getName(),Build.MANUFACTURER,Build.MODEL);
    }

    // This is the pinned Android SDL canonical physical-position convention.
    // An OEM driver can report an unusual mapping: the textual raw Android
    // observation remains authoritative, not the button legend on the art.
    enum Control {
        NONE(0,"none"), SOUTH(1,"south"), EAST(2,"east"), WEST(3,"west"), NORTH(4,"north"),
        START(5,"start"), BACK(6,"back"), DPAD_UP(7,"dpad_up"), DPAD_DOWN(8,"dpad_down"),
        DPAD_LEFT(9,"dpad_left"), DPAD_RIGHT(10,"dpad_right"), LEFT_STICK(11,"left_stick"),
        RIGHT_STICK(12,"right_stick"), LEFT_SHOULDER(13,"left_shoulder"), RIGHT_SHOULDER(14,"right_shoulder"),
        LEFT_TRIGGER(15,"left_trigger"), RIGHT_TRIGGER(16,"right_trigger"), GUIDE(17,"guide"),
        TOUCHPAD_CLICK(18,"touchpad_click");
        final int index; final String key;
        Control(int index,String key){this.index=index;this.key=key;}
        static Control at(int index){return index>=0&&index<values().length?values()[index]:NONE;}
        static Control byKey(String key){for(var c:values())if(c.key.equals(key))return c;return NONE;}
    }
    enum Axis {
        LEFT_X("left_x"),LEFT_Y("left_y"),RIGHT_X("right_x"),RIGHT_Y("right_y"),
        LEFT_TRIGGER("left_trigger"),RIGHT_TRIGGER("right_trigger");
        final String key;Axis(String key){this.key=key;}
    }
    static int buttonIndex(int key) {
        return switch(key){
            case KeyEvent.KEYCODE_BUTTON_A -> 1;
            case KeyEvent.KEYCODE_BUTTON_B -> 2;
            case KeyEvent.KEYCODE_BUTTON_X -> 3;
            case KeyEvent.KEYCODE_BUTTON_Y -> 4;
            case KeyEvent.KEYCODE_BUTTON_START -> 5;
            case KeyEvent.KEYCODE_BUTTON_SELECT -> 6;
            case KeyEvent.KEYCODE_DPAD_UP -> 7;
            case KeyEvent.KEYCODE_DPAD_DOWN -> 8;
            case KeyEvent.KEYCODE_DPAD_LEFT -> 9;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> 10;
            case KeyEvent.KEYCODE_BUTTON_THUMBL -> 11;
            case KeyEvent.KEYCODE_BUTTON_THUMBR -> 12;
            case KeyEvent.KEYCODE_BUTTON_L1 -> 13;
            case KeyEvent.KEYCODE_BUTTON_R1 -> 14;
            case KeyEvent.KEYCODE_BUTTON_L2 -> 15;
            case KeyEvent.KEYCODE_BUTTON_R2 -> 16;
            case KeyEvent.KEYCODE_BUTTON_MODE -> 17;
            default -> 0;
        };
    }
    static boolean keySource(int source) {
        return sourceContains(source,InputDevice.SOURCE_GAMEPAD)
                || sourceContains(source,InputDevice.SOURCE_JOYSTICK)
                || sourceContains(source,InputDevice.SOURCE_DPAD);
    }
    static boolean sourceContains(int source,int mask){return (source&mask)==mask;}
    private static float normalized(float value,float lo,float hi) {
        return Float.isFinite(value)?Math.max(lo,Math.min(hi,value)):Float.NaN;
    }
    static float unit(float value,float min,float max) {
        if(!Float.isFinite(value)||!Float.isFinite(min)||!Float.isFinite(max)||max<=min)return Float.NaN;
        return normalized((float)(((double)value-min)/((double)max-min)),0,1);
    }
    static float signed(float value,float min,float max) {
        if(!Float.isFinite(value)||!Float.isFinite(min)||!Float.isFinite(max)||max<=min)return Float.NaN;
        double center=min<0&&max>0?0:((double)min+max)/2;
        double scale=value<center?center-min:max-center;
        return scale>0?normalized((float)((value-center)/scale),-1,1):Float.NaN;
    }
    private static InputDevice.MotionRange range(MotionEvent e,int axis) {
        var d=e.getDevice();return d==null?null:d.getMotionRange(axis,e.getSource());
    }
    static float signedAxis(MotionEvent e,int axis) {
        var r=range(e,axis);return r==null?Float.NaN:signed(e.getAxisValue(axis),r.getMin(),r.getMax());
    }
    static float triggerAxis(MotionEvent e,int axis,int alternative) {
        int actual=range(e,axis)==null?alternative:axis;
        var r=range(e,actual);return r==null?Float.NaN:unit(e.getAxisValue(actual),r.getMin(),r.getMax());
    }
    // Use the Android-standard right-stick pair if both axes are declared.
    // An alternative RX/RY pair is supported only if complete; never combine
    // unmatched axes or fabricate a zero for an absent range.
    static float[] rightAxes(MotionEvent e) {
        if(range(e,MotionEvent.AXIS_Z)!=null&&range(e,MotionEvent.AXIS_RZ)!=null)
            return new float[]{signedAxis(e,MotionEvent.AXIS_Z),signedAxis(e,MotionEvent.AXIS_RZ)};
        if(range(e,MotionEvent.AXIS_RX)!=null&&range(e,MotionEvent.AXIS_RY)!=null)
            return new float[]{signedAxis(e,MotionEvent.AXIS_RX),signedAxis(e,MotionEvent.AXIS_RY)};
        return new float[]{Float.NaN,Float.NaN};
    }

    /** Diagnostic state for one Android device, isolated from Vita mapping,
     * thresholds, stick swapping, profile save, and synthetic input. Call select
     * only after validating the input device and event source/action. */
    static final class PhysicalState {
        private int device=-1;
        private final boolean[] keys=new boolean[19],hats=new boolean[19];
        private final float[] axes=new float[Axis.values().length];
        private float[] x=new float[0],y=new float[0];
        PhysicalState(){reset();}
        private void reset(){Arrays.fill(keys,false);Arrays.fill(hats,false);Arrays.fill(axes,Float.NaN);x=new float[0];y=new float[0];}
        int device(){return device;}
        boolean select(int id){if(id<0||id==device)return false;reset();device=id;return true;}
        void clear(){reset();device=-1;}
        private boolean owns(int id){return id>=0&&id==device;}
        boolean key(int id,int androidKeyCode,boolean down){
            int index=buttonIndex(androidKeyCode);
            if(!owns(id)||index==0)return false;
            keys[index]=down;return true;
        }
        boolean motion(int id,float lx,float ly,float rx,float ry,float lt,float rt,float hatX,float hatY){
            if(!owns(id))return false;
            axes[0]=normalized(lx,-1,1);axes[1]=normalized(ly,-1,1);
            axes[2]=normalized(rx,-1,1);axes[3]=normalized(ry,-1,1);
            axes[4]=normalized(lt,0,1);axes[5]=normalized(rt,0,1);
            hats[7]=Float.isFinite(hatY)&&hatY<-.5f;hats[8]=Float.isFinite(hatY)&&hatY>.5f;
            hats[9]=Float.isFinite(hatX)&&hatX<-.5f;hats[10]=Float.isFinite(hatX)&&hatX>.5f;
            return true;
        }
        boolean touchClick(int id,boolean down){if(!owns(id))return false;keys[18]=down;return true;}
        boolean touch(int id,float[] nx,float[] ny) {
            if(!owns(id))return false;
            if(nx==null||ny==null||nx.length!=ny.length||nx.length>8){x=new float[0];y=new float[0];return false;}
            for(int i=0;i<nx.length;i++)if(!Float.isFinite(nx[i])||nx[i]<0||nx[i]>1
                    ||!Float.isFinite(ny[i])||ny[i]<0||ny[i]>1){x=new float[0];y=new float[0];return false;}
            x=nx.clone();y=ny.clone();return true;
        }
        boolean pressed(Control c){return c!=Control.NONE&&(keys[c.index]||hats[c.index]);}
        boolean[] buttons(){boolean[] b=new boolean[19];for(int i=1;i<b.length;i++)b[i]=keys[i]||hats[i];return b;}
        float axis(Axis a){return axes[a.ordinal()];}
        private boolean moved(Axis a){float v=axis(a);return Float.isFinite(v)&&v!=0;}
        boolean active(Control c){
            // Trigger/stick movement is an observed analog highlight, not a
            // threshold or a Vita logical button press.
            return pressed(c)||switch(c){
                case LEFT_TRIGGER -> moved(Axis.LEFT_TRIGGER);
                case RIGHT_TRIGGER -> moved(Axis.RIGHT_TRIGGER);
                case LEFT_STICK -> moved(Axis.LEFT_X)||moved(Axis.LEFT_Y);
                case RIGHT_STICK -> moved(Axis.RIGHT_X)||moved(Axis.RIGHT_Y);
                default -> false;
            };
        }
        float[] touchX(){return x.clone();}float[] touchY(){return y.clone();}
    }
}

