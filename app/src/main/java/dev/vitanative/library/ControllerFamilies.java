package dev.vitanative.library;

import android.app.Activity;
import android.system.Os;
import android.view.InputDevice;
import java.util.Locale;

/** Android-reported controller family; SDL gamepad positions remain canonical
 * so labels do not change the physical meaning of the user's mappings. */
final class ControllerFamilies {
    enum Family { RETROID, XBOX, PLAYSTATION, NINTENDO, GENERIC }
    private ControllerFamilies(){}
    static boolean isPad(InputDevice d){return d!=null&&!d.isVirtual()&&(d.supportsSource(InputDevice.SOURCE_GAMEPAD)||d.supportsSource(InputDevice.SOURCE_JOYSTICK));}
    static Family detect(InputDevice d){
        if(!isPad(d))return Family.GENERIC;
        String n=d.getName()==null?"":d.getName().toLowerCase(Locale.ROOT);
        int vendor=d.getVendorId();
        if(n.contains("retroid")||!d.isExternal())return Family.RETROID;
        if(vendor==0x054c||n.contains("dualsense")||n.contains("dualshock")||n.contains("playstation"))return Family.PLAYSTATION;
        if(vendor==0x045e||n.contains("xbox")||n.contains("x-box"))return Family.XBOX;
        if(vendor==0x057e||n.contains("joy-con")||n.contains("switch pro")||n.contains("nintendo"))return Family.NINTENDO;
        return Family.GENERIC;
    }
    static String label(Family f){return switch(f){case RETROID->"Built-in / Retroid";case XBOX->"Xbox";case PLAYSTATION->"DualShock / DualSense";case NINTENDO->"Nintendo Switch";case GENERIC->"Generic Android";};}
    static String preferredModel(){
        for(int id:InputDevice.getDeviceIds()){var d=InputDevice.getDevice(id);if(isPad(d)&&!d.isExternal()&&d.getVendorId()>0&&d.getProductId()>0)
            return String.format(Locale.ROOT,"%04x%04x",d.getVendorId()&65535,d.getProductId()&65535);}
        return "";
    }
    static void configure(Activity a){
        try{
            String model=preferredModel();if(model.isEmpty())Os.unsetenv("VITANATIVE_BUILTIN_PAD_V1");else Os.setenv("VITANATIVE_BUILTIN_PAD_V1",model,true);
            var bundle=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            int style=bundle==null?3:bundle.getInt("controller_icon_family",3);
            if(style<0||style>5)style=3;
            Os.setenv("VITANATIVE_CONTROLLER_ICON_FAMILY",Integer.toString(style),true);
        }catch(Exception ignored){}
    }
}
