package dev.vitanative.library;
import android.view.InputDevice;
import android.view.KeyEvent;

public final class ControllerVisualModelTest {
    private static void ok(boolean result){if(!result)throw new AssertionError();}
    private static ControllerVisualModel.Detection detect(int v,int p,String n){
        return ControllerVisualModel.detect(true,true,v,p,n,"Retroid","Retroid Pocket 6");
    }
    public static void main(String[] args) {
        if(ControlPresentationPolicy.face(1)!=ControlPresentationPolicy.Face.TRIANGLE
                || ControlPresentationPolicy.face(2)!=ControlPresentationPolicy.Face.CIRCLE
                || ControlPresentationPolicy.face(3)!=ControlPresentationPolicy.Face.CROSS
                || ControlPresentationPolicy.face(4)!=ControlPresentationPolicy.Face.SQUARE)
            throw new AssertionError("Vita face symbols are separate existing slots");
        for(int i:new int[]{Integer.MIN_VALUE,-1,0,5,6,7,8,9,10,11,12,Integer.MAX_VALUE})
            if(ControlPresentationPolicy.face(i)!=ControlPresentationPolicy.Face.NONE)throw new AssertionError("non-face slot");
        for(int h:new int[]{1,240,300,360,480,640,900,1920}) {
            int height=ControlPresentationPolicy.previewHeight(h);
            if(height<144||height>230)throw new AssertionError("bounded virtual preview");
        }
        for(int w:new int[]{220,320,640,960})for(int h:new int[]{144,160,230,460}){
            float radius=ControlPresentationPolicy.faceRadius(w,h,40);
            if(radius<=0||2*radius>=w*.06f||2*radius>=h*.11f)throw new AssertionError("default face symbols must remain separate");
        }
        System.out.println("Control presentation face-slot and responsive preview fixtures passed.");
        var g=ControllerVisualModel.GENERIC;
        ok(detect(0x054c,0x0ce6,"Wireless Controller").model()==ControllerVisualModel.DUALSENSE);
        ok(detect(0x054c,0x05c4,"Wireless Controller").model()==ControllerVisualModel.DUALSHOCK4);
        ok(detect(0x054c,0x09cc,"DualShock 4").model()==ControllerVisualModel.DUALSHOCK4);
        ok(detect(0x054c,0x0df2,"DualSense Edge Wireless Controller").model()==g);
        ok(detect(0x054c,0x0ce6,"DualShock 4").model()==g);
        ok(detect(0x054c,0x0ce6,"DualSense Edge").model()==g);
        ok(detect(0x054c,0x0ba0,"Wireless Controller").model()==g);
        ok(detect(0x045e,0x02ea,"Xbox Wireless Controller").model()==ControllerVisualModel.XBOX_ONE);
        ok(detect(0x045e,0x0b13,"Xbox Wireless Controller").model()==ControllerVisualModel.XBOX_SERIES);
        ok(detect(0x045e,0x0b00,"Xbox Elite").model()==g);
        ok(detect(0x045e,0x02ff,"Xbox One Controller").model()==g);
        ok(detect(0x057e,0x2009,"Pro Controller").model()==ControllerVisualModel.SWITCH_PRO);
        ok(detect(0x057e,0x2006,"Joy-Con (L)").model()==g);
        ok(detect(0x28de,0x1205,"Steam Deck").model()==ControllerVisualModel.STEAM_DECK);
        ok(detect(0,0,"DualSense Wireless Controller").model()==g);
        ok(detect(0x045e,0x1234,"Xbox Wireless Controller").model()==g);
        ok(detect(0,0,"RP6").model()==g); // external pad on RP6 host
        var rp=ControllerVisualModel.detect(true,false,0,0,"Retroid","Retroid","Retroid Pocket 6");
        ok(rp.model()==g&&rp.note().contains("variant is not verified"));
        ok(ControllerVisualModel.detect(true,false,0,0,"Generic internal","Other","Other").model()==g);
        ok(ControllerVisualModel.detect(false,true,0x054c,0x0ce6,"DualSense","Retroid","RP6").model()==g);
        ok(ControllerVisualModel.byKey("rp6_stick_top")==ControllerVisualModel.RP6_STICK_TOP);
        ok(ControllerVisualModel.byKey("rp6_dpad_top")==ControllerVisualModel.RP6_DPAD_TOP);
        ok(ControllerVisualModel.byKey("../private")==g);
        ok(ControllerVisualModel.keySource(InputDevice.SOURCE_GAMEPAD));
        ok(!ControllerVisualModel.keySource(InputDevice.SOURCE_TOUCHSCREEN));
        ok(!ControllerVisualModel.keySource(InputDevice.SOURCE_KEYBOARD));
        ok(ControllerVisualModel.signed(-.5f,-1,1)==-.5f);
        ok(ControllerVisualModel.signed(0,0,2)==-1&&ControllerVisualModel.signed(1,0,2)==0);
        ok(ControllerVisualModel.signed(0,-2,1)==0&&ControllerVisualModel.signed(-1,-2,1)==-.5f);
        ok(ControllerVisualModel.unit(30,10,50)==.5f&&ControllerVisualModel.unit(100,10,50)==1);
        ok(Float.isNaN(ControllerVisualModel.unit(1,0,0))&&Float.isNaN(ControllerVisualModel.signed(Float.NaN,-1,1)));
        ok(Float.isNaN(ControllerVisualModel.unit(Float.POSITIVE_INFINITY,0,1)));
        var raw=new ControllerVisualModel.PhysicalState();
        var down=ControllerVisualModel.Control.DPAD_DOWN;
        var up=ControllerVisualModel.Control.DPAD_UP;
        var leftTrigger=ControllerVisualModel.Control.LEFT_TRIGGER;
        var south=ControllerVisualModel.Control.SOUTH;
        ok(raw.device()==-1&&!raw.key(7,KeyEvent.KEYCODE_BUTTON_A,true));
        ok(raw.select(7)&&!raw.select(7));
        ok(raw.key(7,KeyEvent.KEYCODE_DPAD_DOWN,true));
        ok(raw.motion(7,0,0,Float.NaN,Float.NaN,.2f,Float.NaN,0,0));
        ok(raw.pressed(down)); // neutral HAT cannot clear raw key
        ok(raw.active(leftTrigger)&&!raw.pressed(leftTrigger)); // analog movement, not mapped threshold
        ok(Float.isNaN(raw.axis(ControllerVisualModel.Axis.RIGHT_X)));
        ok(raw.motion(7,2,-2,0,0,1.5f,-.1f,0,-1));
        ok(raw.pressed(down)&&raw.pressed(up));
        ok(raw.axis(ControllerVisualModel.Axis.LEFT_X)==1&&raw.axis(ControllerVisualModel.Axis.LEFT_Y)==-1);
        ok(raw.axis(ControllerVisualModel.Axis.LEFT_TRIGGER)==1&&raw.axis(ControllerVisualModel.Axis.RIGHT_TRIGGER)==0);
        ok(raw.key(7,KeyEvent.KEYCODE_DPAD_DOWN,false)&&!raw.pressed(down)&&raw.pressed(up));
        ok(raw.key(7,KeyEvent.KEYCODE_BUTTON_A,true)&&raw.pressed(south));
        ok(!raw.key(8,KeyEvent.KEYCODE_BUTTON_A,false)&&raw.pressed(south));
        ok(!raw.motion(8,0,0,0,0,0,0,0,0)&&raw.pressed(up));
        ok(raw.touchClick(7,true)&&raw.pressed(ControllerVisualModel.Control.TOUCHPAD_CLICK));
        float[] x={.1f,.9f},y={.2f,.8f};
        ok(raw.touch(7,x,y));x[0]=1;ok(raw.touchX()[0]==.1f);
        ok(!raw.touch(8,new float[]{},new float[]{})&&raw.touchX().length==2);
        ok(!raw.touch(7,new float[]{Float.NaN},new float[]{0})&&raw.touchX().length==0);
        ok(raw.select(8)&&!raw.pressed(south)&&!raw.pressed(up)&&!raw.pressed(ControllerVisualModel.Control.TOUCHPAD_CLICK));
        ok(Float.isNaN(raw.axis(ControllerVisualModel.Axis.LEFT_X)));
        ok(raw.key(8,KeyEvent.KEYCODE_BUTTON_L2,true)&&raw.pressed(leftTrigger));
        boolean[] copy=raw.buttons();copy[leftTrigger.index]=false;ok(raw.pressed(leftTrigger));
        raw.clear();ok(raw.device()==-1&&!raw.pressed(leftTrigger)&&raw.touchX().length==0);
        for(int i=1;i<=18;i++)ok(ControllerVisualModel.Control.byKey(ControllerVisualModel.Control.at(i).key).index==i);
        float[] wide=ControllerArtwork.fitBounds(960,480,0,0,800,600);
        ok(wide[0]==0&&wide[2]==800&&wide[1]==100&&wide[3]==500); // fit-center with vertical letterbox
        float[] tall=ControllerArtwork.fitBounds(960,480,0,0,320,300);
        ok(tall[0]==0&&tall[2]==320&&tall[1]==70&&tall[3]==230);
        float[] horizontal=ControllerArtwork.fitBounds(640,480,0,0,1000,400);
        ok(Math.abs(horizontal[0]-233.3333f)<.01f&&Math.abs(horizontal[2]-766.6667f)<.01f);
        ok(java.util.Arrays.equals(ControllerArtwork.fitBounds(0,480,0,0,320,300),new float[4]));
        ok(ControlPresentationPolicy.glyph(0)==ControlPresentationPolicy.Glyph.DPAD);
        ok(ControlPresentationPolicy.glyph(9)==ControlPresentationPolicy.Glyph.STICK);
        ok(ControlPresentationPolicy.glyph(10)==ControlPresentationPolicy.Glyph.STICK);
        for(int i:new int[]{5,6,7,8,11})ok(ControlPresentationPolicy.glyph(i)==ControlPresentationPolicy.Glyph.LABEL);
        for(int screen:new int[]{180,279,280,320,640,649,650,800,1280})for(boolean large:new boolean[]{false,true}){
            int columns=ControlPresentationPolicy.settingsTabColumns(screen,large);
            ok(columns>=1&&columns<=5);
            int body=screen-(screen>=650&&!large?197:0);
            ok(body/columns>=48);
        }
        ok(ControlPresentationPolicy.settingsTabColumns(1280,false)==5);
        ok(ControlPresentationPolicy.settingsTabColumns(1280,true)==2);
        ok(ControlPresentationPolicy.settingsTabColumns(200,false)==1);
        for(int slot:new int[]{7,8,11}) {
            ok(ControlPresentationPolicy.labelHalfWidth(slot,600,14)==14*1.65f);
            ok(ControlPresentationPolicy.labelHalfWidth(slot,200,14)==14);
        }
        ok(ControlPresentationPolicy.labelHalfWidth(1,600,14)==14);
        for(float measured:new float[]{12,20,40,80,120}){
            float size=ControlPresentationPolicy.labelSize(20,measured,30);
            ok(size>0&&size<=20&&measured*size/20<=30.001f);
        }
        System.out.println("Controller visual ID, raw per-device state, HAT/key merge, analog ranges, contacts, fit-center and fallback gates passed.");
    }
}

