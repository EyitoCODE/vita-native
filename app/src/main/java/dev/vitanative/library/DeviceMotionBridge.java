package dev.vitanative.library;

import android.app.Activity;
import android.hardware.*;
import android.view.Surface;
import android.widget.Toast;

/** Foreground device motion only. The native window thread chooses controller,
 * device or stick simulation and drains a bounded last-sample slot. */
public final class DeviceMotionBridge implements SensorEventListener {
    private static native void submit(int kind,float x,float y,float z,long timestamp);
    private static native void reset();
    private static native void recenter();
    private final Activity owner;
    private final SensorManager manager;
    private boolean running,available=true;
    public DeviceMotionBridge(Activity a){owner=a;manager=a.getSystemService(SensorManager.class);}
    public void resume(){
        if(running||!available||manager==null||owner.isFinishing()||owner.isDestroyed())return;
        int source=TouchMotionOptions.motionSource(owner);if(source!=0&&source!=1)return;
        try{reset();}catch(UnsatisfiedLinkError old){available=false;return;}
        Sensor acc=manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),gyro=manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if(acc==null||gyro==null)return;
        try{
            running=manager.registerListener(this,acc,SensorManager.SENSOR_DELAY_GAME)
                    &&manager.registerListener(this,gyro,SensorManager.SENSOR_DELAY_GAME);
            if(!running)manager.unregisterListener(this);
        }catch(RuntimeException missing){running=false;manager.unregisterListener(this);}
    }
    public void pause(){
        if(running){running=false;try{manager.unregisterListener(this);}catch(RuntimeException ignored){}}
        if(available)try{reset();}catch(UnsatisfiedLinkError old){available=false;}
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy){}
    @Override public void onSensorChanged(SensorEvent e){
        if(!running||e.values.length<3||owner.isFinishing()||owner.isDestroyed())return;
        int kind=e.sensor.getType()==Sensor.TYPE_ACCELEROMETER?0:e.sensor.getType()==Sensor.TYPE_GYROSCOPE?1:-1;
        if(kind<0)return;
        float x=e.values[0],y=e.values[1],z=e.values[2];
        // SensorManager axes are natural-device axes; rotate into the
        // display's screen-right/screen-up frame, leaving normal unchanged.
        int rotation=owner.getDisplay()==null?Surface.ROTATION_0:owner.getDisplay().getRotation();
        float u=x,v=y;
        switch(rotation){case Surface.ROTATION_90-> {u=y;v=-x;}case Surface.ROTATION_180-> {u=-x;v=-y;}case Surface.ROTATION_270-> {u=-y;v=x;}default->{}}
        if(!Float.isFinite(u)||!Float.isFinite(v)||!Float.isFinite(z))return;
        try{submit(kind,u,v,z,e.timestamp);}catch(UnsatisfiedLinkError older){available=false;pause();}
    }
    public static void recenterNow(Activity a){
        try{recenter();Toast.makeText(a,"Motion recenter requested.",Toast.LENGTH_SHORT).show();}
        catch(UnsatisfiedLinkError older){Toast.makeText(a,"Motion recenter requires the updated native runtime.",Toast.LENGTH_SHORT).show();}
    }
}
