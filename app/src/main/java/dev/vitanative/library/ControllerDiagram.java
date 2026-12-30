package dev.vitanative.library;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Diagnostic-only physical input illustration. Actual samples are never gameplay events. */
final class ControllerDiagram extends View {
    private static final int FG=0xffe8f6ff, BG=0xff14232e, ACTIVE=0xff00c8a5;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final ControllerArtwork art;
    private final boolean[] held=new boolean[19];
    private float lx=Float.NaN,ly=Float.NaN,rx=Float.NaN,ry=Float.NaN,lt=Float.NaN,rt=Float.NaN;
    private float[] touchX=new float[0],touchY=new float[0];
    private String detected="generic",override,shown;
    private ControllerArtwork.Model model;
    private Bitmap front;private boolean rearReference;
    ControllerDiagram(Context c){super(c);art=ControllerArtwork.load(c);setContentDescription("Physical controller input display only");setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    List<ControllerArtwork.Model> availableModels(){return art.models();}
    void displayModel(String key){override=key;refreshModel();invalidate();}
    String displayLabel(){return model!=null&&front!=null?model.name()+(rearReference?" — rear reference, no live anchors":""):"Generic input display — no verified model artwork";}
    boolean canShowRear(){return model!=null&&model.rear()!=null&&front!=null;}
    boolean rearReference(){return rearReference;}
    void toggleRear(){
        if(!canShowRear())return;boolean next=!rearReference;Bitmap b=art.image(next?model.rear():model.front());
        if(b!=null){front=b;rearReference=next;invalidate();}
    }
    boolean automatic(){return override==null;}
    private void refreshModel(){
        String key=override==null?detected:override;
        if(java.util.Objects.equals(key,shown))return;
        shown=key;rearReference=false;model=art.model(key);
        if(model==null)model=art.model("generic"); // explicitly labeled positional reference for unsupported exact shells
        front=model==null?null:art.image(model.front());
    }
    void state(boolean[] b,float lx,float ly,float rx,float ry,float lt,float rt,String detected){
        Arrays.fill(held,false);System.arraycopy(b,0,held,0,Math.min(b.length,held.length));
        this.lx=axis(lx);this.ly=axis(ly);this.rx=axis(rx);this.ry=axis(ry);this.lt=trigger(lt);this.rt=trigger(rt);
        this.detected=detected==null?"generic":detected;refreshModel();invalidate();
    }
    void touch(float[] x,float[] y){
        int count=Math.min(8,Math.min(x.length,y.length));touchX=Arrays.copyOf(x,count);touchY=Arrays.copyOf(y,count);invalidate();
    }
    private static float axis(float v){return Float.isFinite(v)?Math.max(-1,Math.min(1,v)):Float.NaN;}
    private static float trigger(float v){return Float.isFinite(v)?Math.max(0,Math.min(1,v)):Float.NaN;}
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    @Override protected void onMeasure(int w,int h){
        int width=resolveSize(Math.round(dp(320)),w);int height=resolveSize(Math.round(Math.min(dp(300),Math.max(dp(176),width*.60f))),h);setMeasuredDimension(width,height);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);float w=getWidth(),h=getHeight();if(w<2||h<2)return;
        if(front==null||model==null){generic(c,w,h);return;}
        RectF bounds=ControllerArtwork.fit(front.getWidth(),front.getHeight(),new RectF(dp(6),dp(6),w-dp(6),h-dp(6)));
        paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.FILL);c.drawBitmap(front,null,bounds,paint);
        if(rearReference)return; // Rear artwork is a reference, never fabricate rear buttons or contacts.
        float min=Math.min(bounds.width(),bounds.height());
        for(int i=1;i<held.length;i++){
            ControllerArtwork.Anchor a=model.anchors().get(ControllerArtwork.ANCHORS[i]);if(a==null)continue;
            float x=bounds.left+a.x()*bounds.width(),y=bounds.top+a.y()*bounds.height(),r=Math.max(dp(3),a.radius()*min);
            if(held[i])halo(c,x,y,r);
            if(i==11||i==12){float dx=i==11?lx:rx,dy=i==11?ly:ry;
                if((Float.isFinite(dx)&&dx!=0)||(Float.isFinite(dy)&&dy!=0)){
                    halo(c,x,y,r);
                    if(Float.isFinite(dx)&&Float.isFinite(dy)){paint.setStyle(Paint.Style.FILL);paint.setColor(ACTIVE);
                        c.drawCircle(x+dx*r*.62f,y+dy*r*.62f,Math.max(dp(2),r*.22f),paint);}
                }
            }
            if(i==15||i==16){float v=i==15?lt:rt;if(Float.isFinite(v)&&v>0){
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(dp(2),r*.16f));paint.setColor(ACTIVE);
                c.drawArc(x-r,y-r,x+r,y+r,-90,v*360,false,paint);paint.setStyle(Paint.Style.FILL);
            }}
        }
        if(model.touchpad()!=null){RectF pad=ControllerArtwork.relative(bounds,model.touchpad());paint.setColor(ACTIVE);paint.setStyle(Paint.Style.FILL);
            for(int i=0;i<touchX.length;i++)if(Float.isFinite(touchX[i])&&Float.isFinite(touchY[i])&&touchX[i]>=0&&touchX[i]<=1&&touchY[i]>=0&&touchY[i]<=1){
                float x=pad.left+touchX[i]*pad.width(),y=pad.top+touchY[i]*pad.height();c.drawCircle(x,y,dp(4),paint);
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(FG);c.drawCircle(x,y,dp(4),paint);paint.setStyle(Paint.Style.FILL);paint.setColor(ACTIVE);
            }
        }
    }
    private void halo(Canvas c,float x,float y,float r){
        paint.setStyle(Paint.Style.FILL);paint.setColor(0x6500c8a5);c.drawCircle(x,y,r,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(ACTIVE);c.drawCircle(x,y,r,paint);
        paint.setStrokeWidth(dp(1));paint.setColor(FG);c.drawCircle(x,y,r+dp(1),paint);paint.setStyle(Paint.Style.FILL);
    }
    private void generic(Canvas c,float w,float h){
        String[] labels={"South","East","West","North","Start","Back","Up","Down","Left","Right","L3","R3","L1","R1","L2","R2","Guide","Pad click"};
        paint.setColor(FG);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(dp(12));c.drawText("Generic input · no verified model artwork",w/2,dp(18),paint);
        int cols=6,rows=3;float pad=dp(6),cw=(w-pad*2)/cols,ch=Math.max(1,(h-dp(32)-pad)/rows);
        for(int i=0;i<labels.length;i++){
            float l=pad+(i%cols)*cw,t=dp(26)+(i/cols)*ch;
            boolean active=held[i+1]||i==14&&Float.isFinite(lt)&&lt>0||i==15&&Float.isFinite(rt)&&rt>0;
            RectF cell=new RectF(l+dp(2),t+dp(2),l+cw-dp(2),t+ch-dp(2));paint.setStyle(Paint.Style.FILL);paint.setColor(active?0xff145f59:0xff293c4a);c.drawRoundRect(cell,dp(4),dp(4),paint);
            if(active){paint.setColor(ACTIVE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));c.drawRoundRect(cell,dp(4),dp(4),paint);paint.setStyle(Paint.Style.FILL);}
            paint.setColor(FG);paint.setTextSize(Math.max(dp(8),Math.min(dp(12),cw/5f)));c.drawText(labels[i],cell.centerX(),cell.centerY()+paint.getTextSize()*.34f,paint);
        }
    }
}
