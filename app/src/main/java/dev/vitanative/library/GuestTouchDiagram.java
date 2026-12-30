package dev.vitanative.library;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Arrays;

/** A draft configuration preview of emulated Vita touch coordinates, never live controller contacts. */
final class GuestTouchDiagram extends View {
    private static final int BG=0xff14232e,FG=0xffe8f6ff,ACCENT=0xff00c8a5;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Bitmap[] images=new Bitmap[2];private final RectF[] panels=new RectF[2];
    private final int[] button=new int[4],panel=new int[4],x=new int[4],y=new int[4];
    private final String[] actions;
    private boolean strip,direct;private String frontCursor="",rearCursor="",routing="";
    GuestTouchDiagram(Context c,String[] actions){super(c);this.actions=actions.clone();var art=ControllerArtwork.load(c);
        if(art.guest!=null){images[0]=art.image(art.guest.front());images[1]=art.image(art.guest.rear());panels[0]=art.guest.frontPanel();panels[1]=art.guest.rearPanel();}
        Arrays.fill(x,-1);Arrays.fill(y,-1);setContentDescription("Draft Vita guest front and rear touch-zone configuration, not physical touch input");setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    void update(int[] buttons,int[] panels,int[] xs,int[] ys,boolean direct,boolean strip,String front,String rear,String routing){
        System.arraycopy(buttons,0,button,0,4);System.arraycopy(panels,0,panel,0,4);System.arraycopy(xs,0,x,0,4);System.arraycopy(ys,0,y,0,4);
        this.direct=direct;this.strip=strip;frontCursor=front;rearCursor=rear;this.routing=routing;setContentDescription(description());invalidate();
    }
    private boolean valid(int i){return button[i]>0&&button[i]<actions.length&&panel[i]>=0&&panel[i]<2&&x[i]>=0&&x[i]<=100&&y[i]>=0&&y[i]<=100;}
    String description(){
        StringBuilder s=new StringBuilder("Draft guest touch layout, not reported contacts. X left to right, Y top to bottom in each logical panel. ");
        s.append(direct?"Direct front touch on. ":"Direct front touch off. ");if(strip)s.append("Bottom 12% of the game picture routes rear touch. ");
        s.append("Front cursor: ").append(frontCursor).append(". Rear cursor: ").append(rearCursor).append(". Physical controller touchpad: ").append(routing).append('.');
        for(int i=0;i<4;i++)if(valid(i))s.append("\nZone ").append(i+1).append(": ").append(actions[button[i]]).append(" / ").append(panel[i]==0?"front":"rear").append(" X ").append(x[i]).append("% Y ").append(y[i]).append('%');
        else if(button[i]>0)s.append("\nZone ").append(i+1).append(": invalid coordinates hidden until both are 0–100.");
        return s.toString();
    }
    @Override protected void onMeasure(int ws,int hs){
        int w=resolveSize(Math.round(dp(320)),ws);boolean wide=w>=dp(570);float panelWidth=wide?w*.5f:w;
        int ph=Math.round(Math.max(dp(142),Math.min(dp(230),panelWidth*.57f+dp(25))));
        setMeasuredDimension(w,resolveSize(wide?ph:ph*2,hs));
    }
    @Override protected void onDraw(Canvas c){super.onDraw(c);c.drawColor(BG);float w=getWidth(),h=getHeight();if(w<2||h<2)return;
        boolean wide=w>=dp(570);if(wide){drawPanel(c,0,new RectF(0,0,w/2,h));drawPanel(c,1,new RectF(w/2,0,w,h));}
        else {drawPanel(c,0,new RectF(0,0,w,h/2));drawPanel(c,1,new RectF(0,h/2,w,h));}
    }
    private void drawPanel(Canvas c,int which,RectF cell){
        paint.setStyle(Paint.Style.FILL);paint.setColor(FG);paint.setTextSize(dp(12));paint.setTextAlign(Paint.Align.CENTER);
        c.drawText(which==0?"Vita guest front touchscreen":"Vita guest rear touch surface",cell.centerX(),cell.top+dp(17),paint);
        RectF available=new RectF(cell.left+dp(12),cell.top+dp(26),cell.right-dp(12),cell.bottom-dp(19));RectF active;
        if(images[which]!=null&&panels[which]!=null){
            Bitmap b=images[which];RectF bounds=ControllerArtwork.fit(b.getWidth(),b.getHeight(),available);paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.FILL);c.drawBitmap(b,null,bounds,paint);
            active=ControllerArtwork.relative(bounds,panels[which]);
        }else{
            // Logical panel only, never imply an unverified hardware illustration.
            active=ControllerArtwork.fit(16,9,available);paint.setColor(0xff233b4b);c.drawRoundRect(active,dp(3),dp(3),paint);
            paint.setColor(FG);paint.setTextSize(dp(10));c.drawText("Logical coordinates only",active.centerX(),active.centerY()+dp(3),paint);
        }
        if(which==0&&strip){paint.setStyle(Paint.Style.FILL);paint.setColor(0x5500c8a5);c.drawRect(active.left,active.bottom-active.height()*.12f,active.right,active.bottom,paint);}
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(ACCENT);c.drawRect(active,paint);paint.setStyle(Paint.Style.FILL);
        paint.setColor(FG);paint.setTextSize(dp(10));paint.setTextAlign(Paint.Align.LEFT);c.drawText("0,0",active.left,Math.max(cell.top+dp(24),active.top-dp(3)),paint);
        paint.setTextAlign(Paint.Align.RIGHT);c.drawText("100,100",active.right,Math.min(cell.bottom-dp(3),active.bottom+dp(12)),paint);
        for(int i=0;i<4;i++)if(valid(i)&&panel[i]==which){
            float px=active.left+active.width()*x[i]/100f,py=active.top+active.height()*y[i]/100f,rad=dp(8);
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff124e48);c.drawCircle(px,py,rad,paint);paint.setStyle(Paint.Style.STROKE);paint.setColor(ACCENT);paint.setStrokeWidth(dp(2));c.drawCircle(px,py,rad,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(FG);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(dp(10));c.drawText(Integer.toString(i+1),px,py+dp(3.5f),paint);
        }
    }
}
