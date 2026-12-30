package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RectF;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bounded packaged presentation assets. Never identifies a controller or changes a binding. */
final class ControllerArtwork {
    static final String[] ANCHORS={"none","south","east","west","north","start","back","dpad_up","dpad_down",
            "dpad_left","dpad_right","left_stick","right_stick","left_shoulder","right_shoulder","left_trigger","right_trigger","guide","touchpad_click"};
    record Anchor(float x,float y,float radius) {}
    record Model(String key,String name,String front,String rear,Map<String,Anchor> anchors,RectF touchpad) {}
    record Guest(String front,String rear,RectF frontPanel,RectF rearPanel) {}
    private final Context context;
    private final Map<String,Model> models;
    final Guest guest;
    private ControllerArtwork(Context context,Map<String,Model> models,Guest guest){this.context=context;this.models=Collections.unmodifiableMap(models);this.guest=guest;}
    List<Model> models(){return new ArrayList<>(models.values());}
    Model model(String key){return key==null?null:models.get(key);}
    static ControllerArtwork load(Context context){
        Context c=context.getApplicationContext();if(c==null)c=context;
        var models=new LinkedHashMap<String,Model>();Guest guest=null;
        try {
            int id=c.getResources().getIdentifier("vn_controller_models","raw",c.getPackageName());
            if(id==0)return new ControllerArtwork(c,models,null);
            byte[] bytes;
            try(var in=c.getResources().openRawResource(id)){bytes=StreamReads.read(in,65537);}
            if(bytes.length>65536)throw new IOException("Artwork manifest exceeds cap");
            JSONObject root=new JSONObject(new String(bytes,StandardCharsets.UTF_8));JSONArray entries=root.optJSONArray("models");
            if(entries!=null&&entries.length()<=16)for(int i=0;i<entries.length();i++){
                JSONObject row=entries.optJSONObject(i);if(row==null)continue;
                String key=row.optString("key"),name=row.optString("name"),front=row.optString("front");
                if(!key.matches("[a-z0-9_]{1,32}")||name.isBlank()||name.length()>96||!asset(front)||models.containsKey(key))continue;
                var anchors=new LinkedHashMap<String,Anchor>();JSONObject points=row.optJSONObject("anchors");
                if(points!=null)for(int n=1;n<ANCHORS.length;n++){
                    JSONArray a=points.optJSONArray(ANCHORS[n]);if(a==null||a.length()!=3)continue;
                    float x=(float)a.optDouble(0),y=(float)a.optDouble(1),radius=(float)a.optDouble(2);
                    if(unit(x)&&unit(y)&&Float.isFinite(radius)&&radius>0&&radius<=.22f)anchors.put(ANCHORS[n],new Anchor(x,y,radius));
                }
                String rear=row.optString("rear");
                models.put(key,new Model(key,name,front,asset(rear)?rear:null,Collections.unmodifiableMap(anchors),rectangle(row.optJSONArray("touchpad"))));
            }
            JSONObject g=root.optJSONObject("vita");if(g!=null){
                String f=g.optString("front"),r=g.optString("rear");
                RectF fp=rectangle(g.optJSONArray("frontPanel")),rp=rectangle(g.optJSONArray("rearPanel"));
                guest=new Guest(asset(f)&&fp!=null?f:null,asset(r)&&rp!=null?r:null,fp,rp);
            }
        } catch(Exception invalid){models.clear();guest=null;} // always honest fallback
        return new ControllerArtwork(c,models,guest);
    }
    private static boolean unit(float v){return Float.isFinite(v)&&v>=0&&v<=1;}
    private static boolean asset(String s){return s!=null&&s.matches("vn_controller_[a-z0-9_]{1,55}");}
    private static RectF rectangle(JSONArray a){
        if(a==null||a.length()!=4)return null;float l=(float)a.optDouble(0),t=(float)a.optDouble(1),r=(float)a.optDouble(2),b=(float)a.optDouble(3);
        return unit(l)&&unit(t)&&unit(r)&&unit(b)&&r>l&&b>t?new RectF(l,t,r,b):null;
    }
    Bitmap image(String asset){
        if(!asset(asset))return null;
        try{
            int id=context.getResources().getIdentifier(asset,"drawable",context.getPackageName());if(id==0)return null;
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;o.inScaled=false;
            BitmapFactory.decodeResource(context.getResources(),id,o);
            if(o.outWidth<1||o.outHeight<1||o.outWidth>4096||o.outHeight>4096)return null;
            int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>1400 || (long)o.outWidth*o.outHeight/sample/sample>1_600_000)sample*=2;
            o.inJustDecodeBounds=false;o.inSampleSize=sample;return BitmapFactory.decodeResource(context.getResources(),id,o);
        }catch(RuntimeException unavailable){return null;}
    }
    static RectF fit(float w,float h,RectF bounds){
        float[] v=fitBounds(w,h,bounds.left,bounds.top,bounds.right,bounds.bottom);
        return new RectF(v[0],v[1],v[2],v[3]);
    }
    // Pure normalized layout geometry; anchors remain relative to the actual image, never the letterbox.
    static float[] fitBounds(float w,float h,float l,float t,float r,float b){
        if(!Float.isFinite(w)||!Float.isFinite(h)||!Float.isFinite(l)||!Float.isFinite(t)||!Float.isFinite(r)||!Float.isFinite(b)
                ||w<=0||h<=0||r<=l||b<=t)return new float[4];
        float scale=Math.min((r-l)/w,(b-t)/h),dw=w*scale,dh=h*scale,cx=(l+r)/2,cy=(t+b)/2;
        return new float[]{cx-dw/2,cy-dh/2,cx+dw/2,cy+dh/2};
    }
    static RectF relative(RectF bounds,RectF p){return new RectF(bounds.left+bounds.width()*p.left,bounds.top+bounds.height()*p.top,bounds.left+bounds.width()*p.right,bounds.top+bounds.height()*p.bottom);}
}
