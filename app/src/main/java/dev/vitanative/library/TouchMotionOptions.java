package dev.vitanative.library;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.*;
import android.net.Uri;
import android.os.Bundle;
import android.system.Os;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** Hosted per-user/per-game input layout. Portable JSON contains only bounded
 * controls, not user, title, controller identity, paths, or executable data. */
public final class TouchMotionOptions {
    public static final String EXTRA="touch_motion_v1";
    private static final String KEY="input.layout.v1";
    private static final int N=59, LEGACY_N=57;
    private static final String[] ACTIONS={"Unassigned","Cross","Circle","Square","Triangle","Start","Select","D-pad up","D-pad down","D-pad left","D-pad right","L3","R3","Vita L","Vita R","L2","R2"};
    private static final String[] CONTROLS={"D-pad","Triangle","Circle","Cross","Square","L","R","Select","Start","Left stick","Right stick","Menu"};
    record Scope(String profile,String title){
        Scope{if(profile==null||!profile.matches("default|[a-f0-9-]{36}")||title!=null&&!title.matches("PCS[A-I][0-9]{5}"))throw new IllegalArgumentException("Invalid scope");}
        String key(){return title==null?KEY:"game."+title+"."+KEY;}
    }
    record Transfer(Scope scope,boolean export,Config snapshot){}
    static final class Config{
        final int[] v;
        Config(int[] v){
            if(v.length==LEGACY_N){v=Arrays.copyOf(v,N);v[58]=100;}
            validate(v);this.v=v.clone();
        }
        String payload(){var b=new StringBuilder();for(int n:v){if(b.length()>0)b.append(',');b.append(n);}return b.toString();}
        String json(){try{var a=new JSONArray();for(int n:v)a.put(n);return new JSONObject().put("schema",2).put("values",a).toString();}catch(Exception e){throw new IllegalStateException(e);}}
    }
    private TouchMotionOptions(){}
    private static Config defaults(){
        int[] v=new int[N];int[] base={0,11,12,1,100,100,100,0,0,0,100,0,0,1,0,0,
                15,1,25,50,16,1,75,50,0,0,50,50,0,0,50,50};
        System.arraycopy(base,0,v,0,base.length);Arrays.fill(v,32,56,101);v[58]=100;return new Config(v);
    }
    private static boolean between(int v,int lo,int hi){return v>=lo&&v<=hi;}
    private static void validate(int[] v){
        if(v.length!=N||!between(v[0],0,1)||!between(v[1],0,16)||!between(v[2],0,16)||
                v[1]!=0&&v[1]==v[2]||!between(v[3],0,1)||!between(v[4],50,200)||!between(v[5],0,100)
                ||!between(v[6],10,100)||v[7]!=0&&!between(v[7],75,150)||!between(v[8],0,4)||!between(v[9],0,7)
                ||!between(v[10],0,100)||!between(v[11],0,2)||!between(v[12],0,1)||!between(v[13],0,1)
                ||v[14]!=0&&!between(v[14],25,300)||!between(v[15],0,1)||!between(v[56],0,4095)||!between(v[57],0,2)||!between(v[58],25,200))throw new IllegalArgumentException("Touch or motion settings are out of range.");
        for(int i=16;i<32;i+=4)if(!between(v[i],0,16)||!between(v[i+1],0,1)||!between(v[i+2],0,100)||!between(v[i+3],0,100)
                ||v[i]!=0&&(v[i]==v[1]||v[i]==v[2]))throw new IllegalArgumentException("A zone button cannot also select a cursor.");
        for(int i=32;i<56;i+=2)if(!between(v[i],0,101)||!between(v[i+1],0,101)||(v[i]==101)!=(v[i+1]==101))throw new IllegalArgumentException("Invalid virtual button placement.");
    }
    private static Config parse(String payload){
        if(payload==null||payload.length()>512)throw new IllegalArgumentException("Invalid input layout.");
        String[] parts=payload.split(",",-1);if(parts.length!=N&&parts.length!=LEGACY_N)throw new IllegalArgumentException("Invalid layout length.");
        int[] v=new int[parts.length];for(int i=0;i<v.length;i++){if(!parts[i].matches("[0-9]{1,4}"))throw new IllegalArgumentException("Invalid layout value.");v[i]=Integer.parseInt(parts[i]);}return new Config(v);
    }
    private static Config decode(String raw){
        if(raw==null||raw.length()>4096)throw new IllegalArgumentException("Invalid layout size.");
        try{var obj=new JSONObject(raw);var a=obj.getJSONArray("values");int schema=obj.getInt("schema");
            if(obj.length()!=2||!(schema==1&&a.length()==LEGACY_N||schema==2&&a.length()==N))throw new IOException("Unsupported input layout schema");
            int[] v=new int[a.length()];for(int i=0;i<v.length;i++){Object x=a.get(i);if(!(x instanceof Number q)||!Double.isFinite(q.doubleValue())||q.doubleValue()!=q.intValue())throw new IOException("Invalid integer");v[i]=q.intValue();}return new Config(v);
        }catch(Exception bad){throw new IllegalArgumentException("Invalid input layout JSON",bad);}
    }
    static boolean current(Context c,Scope s){return new UserProfiles(c).active().id().equals(s.profile());}
    static Config stored(SharedPreferences p,String title){try{String raw=p.getString(title==null?KEY:"game."+title+"."+KEY,null);return raw==null?null:decode(raw);}catch(RuntimeException e){return null;}}
    static Config effective(SharedPreferences p,String title){Config c=stored(p,title);if(c==null&&title!=null)c=stored(p,null);return c==null?defaults():c;}
    static String launch(SharedPreferences p,Game g){Config c=stored(p,g==null?null:g.titleId());if(c==null)c=stored(p,null);return c==null?"":c.payload();}
    static void save(Context c,SharedPreferences p,Scope s,Config cfg){if(!current(c,s))throw new IllegalStateException("Active profile changed");if(!p.edit().putString(s.key(),cfg.json()).commit())throw new IllegalStateException("Could not save input layout.");}
    static Config read(Context c,Uri uri)throws IOException{
        try(var in=c.getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("Cannot open layout");byte[] b=StreamReads.read(in,4097);if(b.length>4096)throw new IOException("Layout exceeds 4 KiB");try{return decode(new String(b,StandardCharsets.UTF_8));}catch(IllegalArgumentException bad){throw new IOException("Invalid layout JSON",bad);}}
    }
    static String write(Context c,Uri uri,Config cfg)throws IOException{try(var out=c.getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("Cannot export layout");out.write(cfg.json().getBytes(StandardCharsets.UTF_8));return "Input layout exported.";}}
    private static Config launchConfig(Activity a){
        try{var g=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");String raw=g==null?"":g.getString(EXTRA,"");return raw.isEmpty()||a.getIntent().hasExtra(PatchPlayActivity.TICKET)?defaults():parse(raw);}catch(RuntimeException invalid){return defaults();}
    }
    public static int motionSource(Activity a){return launchConfig(a).v[8];}
    public static boolean handsetHaptics(Activity a){return launchConfig(a).v[12]!=0;}
    public static void configure(Activity a){
        try{var g=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");String raw=g==null?"":g.getString(EXTRA,"");if(raw.isEmpty()||a.getIntent().hasExtra(PatchPlayActivity.TICKET)){Os.unsetenv("VITANATIVE_INPUT_V1");return;}
            Config cfg=parse(raw);Os.setenv("VITANATIVE_INPUT_V1",cfg.payload(),true);
            if(cfg.v[15]!=0)Os.setenv("VITA_GYRO_CAL","1",true);
        }catch(Exception invalid){try{Os.unsetenv("VITANATIVE_INPUT_V1");}catch(Exception ignored){}}
    }
    static void show(Activity a,SharedPreferences p,Game game,Runnable redraw,Consumer<Transfer> transfer){
        Scope scope=new Scope(new UserProfiles(a).active().id(),game==null?null:game.titleId());
        String[] options={"Touch zones and cursor","Virtual controls layout","Motion, vibration and mouse capture","Live device sensor test","Import input layout JSON","Export input layout JSON","Restore inherited/default layout"};
        new ReviewSheet.Builder(a).setTitle(scope.title()==null?"Input layout defaults":"Input layout for this game").setAdapter(ControlPresentationUi.choices(a,options,false),(d,i)->{
            if(!current(a,scope))return;Config c=effective(p,scope.title());
            switch(i){case 0->touch(a,p,scope,c,redraw);case 1->layout(a,p,scope,c,redraw);case 2->motion(a,p,scope,c,redraw);case 3->sensorTest(a);
                case 4->transfer.accept(new Transfer(scope,false,null));case 5->transfer.accept(new Transfer(scope,true,c));
                case 6->new ReviewSheet.Builder(a).setTitle("Restore inherited/default input layout?").setView(ControlPresentationUi.notice(a,"Selected input layout only","Remove only this scope’s input layout override.")).setNegativeButton("Cancel",null).setPositiveButton("Restore",(dd,w)->{if(current(a,scope)){p.edit().remove(scope.key()).apply();redraw.run();}}).show();}
        }).setNegativeButton("Cancel",null).show();
    }
    private static LinearLayout rows(Activity a){return ControlPresentationUi.body(a);}
    private static TextView label(Activity a,LinearLayout r,String text){return ControlPresentationUi.label(a,r,text,15,BrandColors.TEXT,false);}
    private static CheckBox check(Activity a,LinearLayout r,String text,boolean checked){return ControlPresentationUi.check(a,r,text,checked);}
    private static Spinner spinner(Activity a,LinearLayout r,String name,String[] labels,int i){return ControlPresentationUi.spinner(a,r,name,labels,i);}
    private static EditText number(Activity a,LinearLayout r,String text,int val){return ControlPresentationUi.number(a,r,text,val);}
    private static int intValue(EditText v){return Integer.parseInt(v.getText().toString());}
    private static void commitDialog(Activity a,SharedPreferences p,Scope scope,String title,LinearLayout content,java.util.function.Supplier<Config> supplier,Runnable redraw){
        var scroll=new ScrollView(a);scroll.addView(content);var d=new ReviewSheet.Builder(a).setTitle(title).setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        d.setOnShowListener(x->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{save(a,p,scope,supplier.get());d.dismiss();redraw.run();}catch(RuntimeException bad){Toast.makeText(a,bad.getMessage()==null?"Invalid input settings":bad.getMessage(),Toast.LENGTH_LONG).show();}}));d.show();
    }
    private static void touch(Activity a,SharedPreferences p,Scope scope,Config c,Runnable redraw){
        var r=rows(a);var description=ControlPresentationUi.card(r,"Logical Vita touchscreen and rear surface");label(a,description,"Controller actions refer to the logical Vita mapping. A zone holds a contact at its coordinate while the assigned button is held. Front/rear cursor buttons cannot also own a zone.");
        label(a,description,"The original Vita reference illustrations below show emulated front/rear coordinates. They are not the actual RP6/controller touch hardware. Use Live controller test for reported physical inputs.");
        var guestPreview=new GuestTouchDiagram(a,ACTIONS);description.addView(guestPreview,new LinearLayout.LayoutParams(-1,-2));
        TextView guestSummary=label(a,description,"");
        var routing=ControlPresentationUi.card(r,"Touch routing and cursor");
        var direct=check(a,routing,"Direct front touchscreen",c.v[13]!=0);
        var strip=check(a,routing,"Drag from bottom 12% of game picture to emulate rear touch",c.v[0]!=0);
        var front=spinner(a,routing,"Hold for front cursor",ACTIONS,c.v[1]);var rear=spinner(a,routing,"Hold for rear cursor",ACTIONS,c.v[2]);
        var touchpad=spinner(a,routing,"Physical controller touchpad routing",new String[]{"Front (rear cursor hold selects rear)","Rear","Split: left front, right rear"},c.v[57]);
        var padSens=number(a,routing,"Controller touchpad sensitivity (25–200%)",c.v[58]);
        var indicators=ControlPresentationUi.card(r,"Touch and cursor indicators");
        var markers=check(a,indicators,"Show touch and cursor indicators",c.v[3]!=0);var size=number(a,indicators,"Indicator size (50–200%)",c.v[4]);var opacity=number(a,indicators,"Indicator opacity (0–100%)",c.v[5]);
        Spinner[] buttons=new Spinner[4],panels=new Spinner[4];EditText[] x=new EditText[4],y=new EditText[4];
        for(int i=0;i<4;i++){int k=16+4*i;var zone=ControlPresentationUi.card(r,"Touch zone "+(i+1));buttons[i]=spinner(a,zone,"Button",ACTIONS,c.v[k]);panels[i]=spinner(a,zone,"Panel",new String[]{"Front","Rear"},c.v[k+1]);x[i]=number(a,zone,"X (0–100%, left to right)",c.v[k+2]);y[i]=number(a,zone,"Y (0–100%, top to bottom)",c.v[k+3]);}
        // Preview observes draft values only. Save still uses the original validated Config.
        Runnable updatePreview=()->{
            int[] bp=new int[4],pp=new int[4],xp=new int[4],yp=new int[4];
            for(int i=0;i<4;i++){bp[i]=buttons[i].getSelectedItemPosition();pp[i]=panels[i].getSelectedItemPosition();xp[i]=previewCoordinate(x[i]);yp[i]=previewCoordinate(y[i]);}
            guestPreview.update(bp,pp,xp,yp,direct.isChecked(),strip.isChecked(),String.valueOf(front.getSelectedItem()),String.valueOf(rear.getSelectedItem()),String.valueOf(touchpad.getSelectedItem()));
            guestSummary.setText(guestPreview.description());
        };
        AdapterView.OnItemSelectedListener selections=new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> parent){updatePreview.run();}public void onItemSelected(AdapterView<?> parent,View view,int position,long id){updatePreview.run();}};
        front.setOnItemSelectedListener(selections);rear.setOnItemSelectedListener(selections);touchpad.setOnItemSelectedListener(selections);
        direct.setOnCheckedChangeListener((b,on)->updatePreview.run());strip.setOnCheckedChangeListener((b,on)->updatePreview.run());
        android.text.TextWatcher edits=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){updatePreview.run();}public void afterTextChanged(android.text.Editable s){}};
        for(int i=0;i<4;i++){buttons[i].setOnItemSelectedListener(selections);panels[i].setOnItemSelectedListener(selections);x[i].addTextChangedListener(edits);y[i].addTextChangedListener(edits);}
        updatePreview.run();
        commitDialog(a,p,scope,"Touch zones and cursor",r,()->{int[] v=c.v.clone();v[13]=direct.isChecked()?1:0;v[0]=strip.isChecked()?1:0;v[1]=front.getSelectedItemPosition();v[2]=rear.getSelectedItemPosition();v[3]=markers.isChecked()?1:0;v[4]=intValue(size);v[5]=intValue(opacity);v[57]=touchpad.getSelectedItemPosition();v[58]=intValue(padSens);
            for(int i=0;i<4;i++){int k=16+4*i;v[k]=buttons[i].getSelectedItemPosition();v[k+1]=panels[i].getSelectedItemPosition();v[k+2]=intValue(x[i]);v[k+3]=intValue(y[i]);}return new Config(v);},redraw);
    }
    private static int previewCoordinate(EditText field){
        try{int n=intValue(field);return between(n,0,100)?n:-1;}catch(RuntimeException invalid){return -1;}
    }
    private static void layout(Activity a,SharedPreferences p,Scope scope,Config c,Runnable redraw){
        var r=rows(a);int[] v=c.v.clone();
        var artwork=ControllerArtwork.load(a);
        if(artwork.guest!=null && artwork.guest.front()!=null){
            var bitmap=artwork.image(artwork.guest.front());
            if(bitmap!=null){var hero=new ImageView(a);hero.setImageBitmap(bitmap);hero.setScaleType(ImageView.ScaleType.FIT_CENTER);
                hero.setContentDescription("Vita hardware reference. Triangle above, Circle right, Cross below, Square left.");
                r.addView(hero,new LinearLayout.LayoutParams(-1,ControlPresentationUi.dp(a,a.getResources().getConfiguration().screenHeightDp>a.getResources().getConfiguration().screenWidthDp?130:112)));}
        }
        var diagramCard=ControlPresentationUi.card(r,"Vita virtual control placement");
        label(a,diagramCard,"Drag any button to place it. The saved position is proportional to the window, so it adapts to rotation and different screen sizes.");
        class LayoutPreview extends View {
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);int picked=-1;
            final float[][] def={{.13f,.40f},{.87f,.29f},{.93f,.40f},{.87f,.51f},{.81f,.40f},{.11f,.09f},{.89f,.09f},{.36f,.90f},{.64f,.90f},{.13f,.76f},{.87f,.76f},{.50f,.90f}};
            LayoutPreview(){super(a);setContentDescription("Drag virtual control positions");}
            float x(int i){return (v[32+2*i]==101?def[i][0]:v[32+2*i]/100f)*getWidth();}
            float y(int i){return (v[33+2*i]==101?def[i][1]:v[33+2*i]/100f)*getHeight();}
            @Override protected void onDraw(Canvas c){super.onDraw(c);
                // Draw the movable overlay separately from the fixed Vita hardware reference.
                c.drawColor(ControlPresentationUi.color(a,BrandColors.DEEP));
                float radius=Math.max(14,getHeight()*.052f);paint.setTextSize(Math.max(11,radius*.56f));paint.setTextAlign(Paint.Align.CENTER);
                for(int i=0;i<12;i++){
                    float px=x(i),py=y(i),drawRadius=ControlPresentationPolicy.face(i)==ControlPresentationPolicy.Face.NONE?radius:ControlPresentationPolicy.faceRadius(getWidth(),getHeight(),radius);
                    float halfWidth=ControlPresentationPolicy.labelHalfWidth(i,getWidth(),drawRadius);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(ControlPresentationUi.color(a,(v[56]&(1<<i))!=0?BrandColors.BACKGROUND:i==picked?BrandColors.ACTIVE:BrandColors.SURFACE));
                    if(halfWidth>drawRadius)c.drawRoundRect(px-halfWidth,py-drawRadius,px+halfWidth,py+drawRadius,drawRadius,drawRadius,paint);
                    else c.drawCircle(px,py,drawRadius,paint);
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,drawRadius*.10f));
                    paint.setColor(ControlPresentationUi.color(a,i==picked?BrandColors.HIGHLIGHT:BrandColors.CONTROL_OUTLINE));
                    if(halfWidth>drawRadius)c.drawRoundRect(px-halfWidth,py-drawRadius,px+halfWidth,py+drawRadius,drawRadius,drawRadius,paint);
                    else c.drawCircle(px,py,drawRadius,paint);
                    paint.setColor(ControlPresentationUi.color(a,(v[56]&(1<<i))!=0?BrandColors.SUBTLE:BrandColors.TEXT));
                    float f=drawRadius*.48f;
                    switch(ControlPresentationPolicy.face(i)){
                        case TRIANGLE -> {var path=new android.graphics.Path();path.moveTo(px,py-f);path.lineTo(px+f,py+f);path.lineTo(px-f,py+f);path.close();c.drawPath(path,paint);}
                        case CIRCLE -> c.drawCircle(px,py,f,paint);
                        case CROSS -> {c.drawLine(px-f,py-f,px+f,py+f,paint);c.drawLine(px-f,py+f,px+f,py-f,paint);}
                        case SQUARE -> c.drawRect(px-f,py-f,px+f,py+f,paint);
                        default -> {
                            switch(ControlPresentationPolicy.glyph(i)) {
                                case DPAD -> {
                                    // Cross-shaped D-pad with four arms, not an abbreviated text button.
                                    float arm=drawRadius*.69f, half=drawRadius*.23f;
                                    var cross=new android.graphics.Path();
                                    cross.moveTo(px-half,py-arm);cross.lineTo(px+half,py-arm);
                                    cross.lineTo(px+half,py-half);cross.lineTo(px+arm,py-half);
                                    cross.lineTo(px+arm,py+half);cross.lineTo(px+half,py+half);
                                    cross.lineTo(px+half,py+arm);cross.lineTo(px-half,py+arm);
                                    cross.lineTo(px-half,py+half);cross.lineTo(px-arm,py+half);
                                    cross.lineTo(px-arm,py-half);cross.lineTo(px-half,py-half);
                                    cross.close();paint.setStyle(Paint.Style.FILL);c.drawPath(cross,paint);
                                }
                                case STICK -> {
                                    // Both analog sticks have an outer socket and inset thumb cap.
                                    paint.setStyle(Paint.Style.STROKE);
                                    c.drawCircle(px,py,drawRadius*.68f,paint);
                                    c.drawCircle(px,py,drawRadius*.40f,paint);
                                    paint.setStyle(Paint.Style.FILL);
                                    c.drawCircle(px,py,drawRadius*.22f,paint);
                                }
                                case LABEL -> {
                                    paint.setStyle(Paint.Style.FILL);
                                    String name=CONTROLS[i];
                                    float preferred=Math.max(11,drawRadius*.56f);
                                    paint.setTextSize(preferred);
                                    paint.setTextSize(ControlPresentationPolicy.labelSize(preferred,
                                            paint.measureText(name),halfWidth*1.65f));
                                    var metrics=paint.getFontMetrics();
                                    c.drawText(name,px,py-(metrics.ascent+metrics.descent)*.5f,paint);
                                }
                            }
                        }
                    }
                }
                paint.setStyle(Paint.Style.FILL);
            }
            @Override public boolean onTouchEvent(MotionEvent e){if(getWidth()==0||getHeight()==0)return false;
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN){float best=Float.MAX_VALUE;for(int i=0;i<12;i++){float dx=e.getX()-x(i),dy=e.getY()-y(i);float k=dx*dx+dy*dy;if(k<best){best=k;picked=i;}}getParent().requestDisallowInterceptTouchEvent(true);}
                if(picked>=0&&(e.getActionMasked()==MotionEvent.ACTION_DOWN||e.getActionMasked()==MotionEvent.ACTION_MOVE)){v[32+2*picked]=Math.max(0,Math.min(100,Math.round(100*e.getX()/getWidth())));v[33+2*picked]=Math.max(0,Math.min(100,Math.round(100*e.getY()/getHeight())));invalidate();}
                if(e.getActionMasked()==MotionEvent.ACTION_UP||e.getActionMasked()==MotionEvent.ACTION_CANCEL){picked=-1;invalidate();getParent().requestDisallowInterceptTouchEvent(false);}return true;}
        }
        var preview=new LayoutPreview();preview.setTag("touch-placement-surface");
        diagramCard.addView(preview,new LinearLayout.LayoutParams(-1,ControlPresentationUi.dp(a,ControlPresentationPolicy.previewHeight(a.getResources().getConfiguration().screenHeightDp))));
        var placement=ControlPresentationUi.disclosure(a,r,"Drag virtual control positions",diagramCard);
        r.removeView(placement);r.addView(placement,r.indexOfChild(diagramCard));
        diagramCard.setTag("touch-layout-placement");
        var face=ControlPresentationUi.card(r,"");
        var faceAction=ControlPresentationUi.disclosure(a,r,"D-pad · Triangle · Circle · Cross · Square",face);
        r.removeView(faceAction);r.addView(faceAction,r.indexOfChild(face));
        var other=ControlPresentationUi.card(r,"");
        var otherAction=ControlPresentationUi.disclosure(a,r,"L · R · Select · Start · Left stick · Right stick · Menu",other);
        r.removeView(otherAction);r.addView(otherAction,r.indexOfChild(other));
        var vis=new CheckBox[12];for(int i=0;i<12;i++){final int index=i;vis[i]=check(a,i<5?face:other,"Show "+CONTROLS[i],(v[56]&(1<<i))==0);vis[i].setOnCheckedChangeListener((b,on)->{if(on)v[56]&=~(1<<index);else v[56]|=1<<index;preview.invalidate();});}
        var size=ControlPresentationUi.inlineNumber(a,r,"Size (75–150%, 0 uses ordinary setting)",v[7]);
        var opacity=ControlPresentationUi.percentage(a,r,"Opacity (10–100%)",v[6],10,100);
        var reset=ControlPresentationUi.button(a,r,"Reset placement and visibility");reset.setOnClickListener(w->{Arrays.fill(v,32,56,101);v[56]=0;for(var check:vis)check.setChecked(true);preview.invalidate();});
        commitDialog(a,p,scope,"Virtual controls layout",r,()->{v[7]=intValue(size);v[6]=intValue(opacity);return new Config(v);},redraw);
    }
    private static void motion(Activity a,SharedPreferences p,Scope scope,Config c,Runnable redraw){
        var r=rows(a);var motion=ControlPresentationUi.card(r,"Motion source and axes");var source=spinner(a,motion,"Motion source",new String[]{"Automatic (controller, device, simulated)","Device sensors","Controller sensors","Analogue stick / keyboard simulation","Off"},c.v[8]);
        var sx=check(a,motion,"Invert gyro X", (c.v[9]&1)!=0);var sy=check(a,motion,"Invert gyro Y",(c.v[9]&2)!=0);var sz=check(a,motion,"Invert gyro Z",(c.v[9]&4)!=0);
        var sens=number(a,motion,"Gyro sensitivity (25–300%, 0 uses ordinary setting)",c.v[14]);var cal=check(a,motion,"Calibrate stationary gyro at launch",c.v[15]!=0);
        var haptics=ControlPresentationUi.card(r,"Game vibration");
        var vib=number(a,haptics,"Gameplay vibration strength (0–100%, 0 off)",c.v[10]);var handset=check(a,haptics,"Use device vibration if controller rumble unavailable",c.v[12]!=0);
        var pointer=ControlPresentationUi.card(r,"Mouse pointer capture");
        var mouse=spinner(a,pointer,"Mouse cursor capture",new String[]{"Hold Alt to free pointer","Press Alt to toggle capture","Always free pointer (touch)"},c.v[11]);
        label(a,r,"Gameplay vibration requires a title requesting supported guest actuator input and a compatible motor. Existing keyboard remapping and mouse look sensitivity are in Controls.");
        commitDialog(a,p,scope,"Motion, vibration and mouse",r,()->{int[] v=c.v.clone();v[8]=source.getSelectedItemPosition();v[9]=(sx.isChecked()?1:0)|(sy.isChecked()?2:0)|(sz.isChecked()?4:0);v[14]=intValue(sens);v[15]=cal.isChecked()?1:0;v[10]=intValue(vib);v[12]=handset.isChecked()?1:0;v[11]=mouse.getSelectedItemPosition();return new Config(v);},redraw);
    }
    static void sensorTest(Activity a){
        var r=rows(a);var readings=ControlPresentationUi.card(r,"Android device sensors");var reading=label(a,readings,"Waiting for Android sensor samples.");var m=a.getSystemService(SensorManager.class);
        if(m==null){reading.setText("Android sensor service unavailable");new ReviewSheet.Builder(a).setTitle("Live device sensors").setView(r).setPositiveButton("Done",null).show();return;}
        var acc=m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);var gyro=m.getDefaultSensor(Sensor.TYPE_GYROSCOPE);String[] v={acc==null?"Unavailable":"Waiting",gyro==null?"Unavailable":"Waiting"};
        SensorEventListener listener=new SensorEventListener(){public void onAccuracyChanged(Sensor s,int n){}public void onSensorChanged(SensorEvent e){int i=e.sensor.getType()==Sensor.TYPE_ACCELEROMETER?0:1;v[i]=String.format(Locale.ROOT,"%.3f, %.3f, %.3f",e.values[0],e.values[1],e.values[2]);reading.setText("Accelerometer (m/s²): "+v[0]+"\nGyroscope (rad/s): "+v[1]);}};
        var d=new ReviewSheet.Builder(a).setTitle("Live device sensors").setView(r).setPositiveButton("Done",null).create();
        android.view.ViewTreeObserver.OnWindowFocusChangeListener focus=active->{
            m.unregisterListener(listener);
            if(active&&d.isShowing()){
                if(acc!=null)m.registerListener(listener,acc,SensorManager.SENSOR_DELAY_UI);
                if(gyro!=null)m.registerListener(listener,gyro,SensorManager.SENSOR_DELAY_UI);
            }
        };
        d.setOnDismissListener(x->{m.unregisterListener(listener);if(r.getViewTreeObserver().isAlive())r.getViewTreeObserver().removeOnWindowFocusChangeListener(focus);});
        d.show();r.getViewTreeObserver().addOnWindowFocusChangeListener(focus);
        reading.setText("Accelerometer: "+v[0]+"\nGyroscope: "+v[1]);
        if(r.hasWindowFocus())focus.onWindowFocusChanged(true);
    }
}
