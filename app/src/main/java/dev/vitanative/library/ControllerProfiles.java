package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.system.Os;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded controller model profiles for the hosted SDL runtime. The Android
 * vendor/product pair is also read by SDL. Unknown IDs use the all-pad profile. */
public final class ControllerProfiles {
    public static final String EXTRA="controller_profiles_v1";
    private static final String PREFIX="controller.v1.", ALL="00000000";
    private static final int MAX_MODELS=24, SIZE=60;
    private static final String[] NAMES={"none","south","east","west","north","start","back","dpad_up","dpad_down",
            "dpad_left","dpad_right","left_stick","right_stick","left_shoulder","right_shoulder","left_trigger","right_trigger","guide","touchpad_click"};
    private static final String[] LABELS={"None","South position","East position","West position","North position",
            "Start","Select / Back","D-pad up","D-pad down","D-pad left","D-pad right","L3","R3","L1","R1","L2","R2","Guide","Touchpad click (SDL)"};
    private static final String[] ACTIONS={"cross","circle","square","triangle","start","select","up","down","left","right","l3","r3","l","r","l2","r2","ps"};
    private static final String[] ACTION_LABEL={"Cross","Circle","Square","Triangle","Start","Select","D-pad up","D-pad down","D-pad left","D-pad right","L3","R3","Vita L","Vita R","L2 / front cursor","R2 / rear cursor","PS (native menu; host shortcut separate)"};
    record Scope(String profile,String title,String model) {
        Scope { if(profile==null||!profile.matches("default|[a-f0-9-]{36}")||title!=null&&!title.matches("PCS[A-I][0-9]{5}")||!validModel(model))throw new IllegalArgumentException("Invalid controller scope"); }
        String key(){return prefix(title)+model;}
    }
    record Transfer(Scope scope,boolean export,Profile snapshot) {}
    static final class Profile {
        final int[] v;
        Profile(int[] values){validate(values);v=values.clone();}
        String row(String model){var s=new StringBuilder(model);for(int n:v)s.append(',').append(n);return s.toString();}
        String json() {
            try {var a=new JSONArray();for(int n:v)a.put(n);return new JSONObject().put("schema",1).put("values",a).toString();}
            catch(Exception e){throw new IllegalStateException(e);}
        }
    }
    private ControllerProfiles(){}
    private static String prefix(String title){return (title==null?"":"game."+title+".")+PREFIX;}
    private static boolean validModel(String id){return id!=null&&id.matches("[0-9a-f]{8}");}
    private static String model(InputDevice d){return String.format(Locale.ROOT,"%04x%04x",d.getVendorId()&65535,d.getProductId()&65535);}
    private static boolean pad(InputDevice d){return d!=null&&!d.isVirtual()&&(d.supportsSource(InputDevice.SOURCE_GAMEPAD)||d.supportsSource(InputDevice.SOURCE_JOYSTICK));}
    private static void validate(int[] v){
        if(v.length!=SIZE||v[0]<0||v[0]>1||v[1]<50||v[1]>200||v[2]<0||v[2]>30||v[3]<50||v[3]>200||v[4]<0||v[4]>30
                ||v[5]<1||v[5]>100||v[6]<1||v[6]>100||v[7]<0||v[7]>1||v[8]<0||v[8]>1)throw new IllegalArgumentException("Invalid stick or trigger settings");
        for(int i=9;i<SIZE;i+=3){
            for(int j=0;j<3;j++)if(v[i+j]<0||v[i+j]>=NAMES.length)throw new IllegalArgumentException("Unknown button");
            if(v[i+2]!=0&&(v[i]==0||v[i]==v[i+2]))throw new IllegalArgumentException("A chord requires two different buttons");
        }
    }
    private static Profile decode(String raw){
        if(raw==null||raw.length()>4096)throw new IllegalArgumentException("Invalid profile size");
        try{var obj=new JSONObject(raw);var arr=obj.getJSONArray("values");if(obj.length()!=2||obj.getInt("schema")!=1||arr.length()!=SIZE)throw new IOException("Invalid controller profile schema");
            int[] v=new int[SIZE];for(int i=0;i<SIZE;i++){Object value=arr.get(i);if(!(value instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.intValue())throw new IOException("Non-integer setting");v[i]=n.intValue();}
            return new Profile(v);
        }catch(Exception e){throw new IllegalArgumentException("Invalid controller profile",e);}
    }
    static Profile read(Context context,Uri uri)throws IOException{
        try(var in=context.getContentResolver().openInputStream(uri)){
            if(in==null)throw new IOException("Cannot open controller profile");
            byte[] bytes=StreamReads.read(in,4097);if(bytes.length>4096)throw new IOException("Profile exceeds 4 KiB");
            try{return decode(new String(bytes,StandardCharsets.UTF_8));}
            catch(IllegalArgumentException invalid){throw new IOException("Invalid controller profile JSON",invalid);}
        }
    }
    static String write(Context c,Uri uri,Profile profile)throws IOException{
        try(var out=c.getContentResolver().openOutputStream(uri,"wt")){
            if(out==null)throw new IOException("Cannot create controller profile");
            out.write(profile.json().getBytes(StandardCharsets.UTF_8));
        }return "Controller profile exported.";
    }
    static boolean current(Context c,Scope scope){return new UserProfiles(c).active().id().equals(scope.profile());}
    static void store(Context c,SharedPreferences prefs,Scope scope,Profile profile){
        if(!current(c,scope))throw new IllegalStateException("Active profile changed");
        if(!prefs.contains(scope.key())&&models(prefs,scope.title()).size()>=MAX_MODELS)throw new IllegalStateException("Controller profile limit reached");
        if(!prefs.edit().putString(scope.key(),profile.json()).commit())throw new IllegalStateException("Could not save controller profile");
    }
    private static Profile stored(SharedPreferences p,String title,String id){
        try{String raw=p.getString(prefix(title)+id,null);return raw==null?null:decode(raw);}catch(RuntimeException bad){return null;}
    }
    private static Set<String> models(SharedPreferences p,String title){
        var result=new TreeSet<String>();String prefix=prefix(title);
        for(String k:p.getAll().keySet())if(k.startsWith(prefix)){String id=k.substring(prefix.length());if(validModel(id))result.add(id);}
        return result;
    }
    private static Profile overridden(SharedPreferences p,String title,String id){
        Profile selected=stored(p,title,id);
        if(selected!=null)return selected;
        if(title!=null){selected=stored(p,title,ALL);if(selected!=null)return selected;selected=stored(p,null,id);if(selected!=null)return selected;}
        return stored(p,null,ALL);
    }
    private static int number(java.util.function.Function<String,String> get,String key,int fallback,int lo,int hi){
        try{double n=Double.parseDouble(get.apply(key));return Double.isFinite(n)?Math.max(lo,Math.min(hi,(int)Math.round(n*100))):fallback;}catch(RuntimeException invalid){return fallback;}
    }
    private static Profile baseline(SharedPreferences p,Game game){return baseline(key->RuntimeSettings.effective(p,game,key));}
    private static Profile baseline(java.util.function.Function<String,String> get){
        int[] v=new int[SIZE];v[1]=number(get,"stick_l_sens",100,50,200);v[2]=number(get,"stick_l_dead",0,0,30);
        v[3]=number(get,"stick_r_sens",100,50,200);v[4]=number(get,"stick_r_dead",0,0,30);
        v[5]=v[6]=37;v[7]=v[8]=1;
        int[] defs={1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17};
        if("triggers".equals(get.apply("shoulder_buttons"))){defs[12]=15;defs[13]=16;defs[14]=13;defs[15]=14;}
        for(int i=0;i<ACTIONS.length;i++){int n=Arrays.asList(NAMES).indexOf(get.apply("pad_bind_"+ACTIONS[i]));v[9+3*i]=n>=0?n:defs[i];}
        return new Profile(v);
    }
    static String launch(SharedPreferences p,Game game){
        String title=game==null?null:game.titleId();var ids=new LinkedHashSet<String>();
        ids.add(ALL);ids.addAll(models(p,title));
        if(title!=null&&stored(p,title,ALL)==null)ids.addAll(models(p,null));
        var lines=new ArrayList<String>();
        for(String id:ids){Profile profile=overridden(p,title,id);if(profile!=null&&lines.size()<MAX_MODELS)lines.add(profile.row(id));}
        return String.join("\n",lines);
    }
    public static void configure(Activity a){
        try{
            Bundle g=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            String data=g==null?"":g.getString(EXTRA,"");
            if(a.getIntent().hasExtra(PatchPlayActivity.TICKET)||data.length()>16384||data.isEmpty()){Os.unsetenv("VITANATIVE_CONTROLLER_PROFILES_V1");return;}
            var ids=new HashSet<String>();
            for(String line:data.split("\n",-1)){
                var parts=line.split(",",-1);if(parts.length!=SIZE+1||!validModel(parts[0])||!ids.add(parts[0])||ids.size()>MAX_MODELS)throw new IllegalArgumentException("Invalid controller profile payload");
                int[] v=new int[SIZE];for(int i=0;i<SIZE;i++){if(!parts[i+1].matches("[0-9]{1,3}"))throw new IllegalArgumentException("Invalid controller profile value");v[i]=Integer.parseInt(parts[i+1]);}validate(v);
            }
            Os.setenv("VITANATIVE_CONTROLLER_PROFILES_V1",data,true);
        }catch(Exception invalid){try{Os.unsetenv("VITANATIVE_CONTROLLER_PROFILES_V1");}catch(Exception ignored){}}
    }
    static void choose(Activity a,SharedPreferences prefs,Game game,Runnable redraw,Consumer<Transfer> transfer){
        String profile=new UserProfiles(a).active().id(),title=game==null?null:game.titleId();
        var labels=new LinkedHashMap<String,String>();labels.put(ALL,"All controllers (fallback)");
        for(int id:InputDevice.getDeviceIds()){var d=InputDevice.getDevice(id);if(pad(d)&&!ALL.equals(model(d)))labels.putIfAbsent(model(d),d.getName()+" · "+ControllerFamilies.label(ControllerFamilies.detect(d))+" ("+model(d)+")");}
        var saved=new TreeSet<String>(models(prefs,title));saved.addAll(models(prefs,null));for(String id:saved)labels.putIfAbsent(id,"Saved model "+id);
        String[] ids=labels.keySet().toArray(new String[0]);
        new ReviewSheet.Builder(a).setTitle(game==null?"Profile controller layouts":"Controller layouts for this game")
            .setAdapter(ControlPresentationUi.choices(a,labels.values().toArray(new String[0]),false),(d,i)->{
                Scope scope=new Scope(profile,title,ids[i]);if(current(a,scope))actions(a,prefs,game,scope,redraw,transfer);
            }).setNegativeButton("Cancel",null).show();
    }
    private static void actions(Activity a,SharedPreferences p,Game game,Scope scope,Runnable redraw,Consumer<Transfer> transfer){
        Profile effective=overridden(p,scope.title(),scope.model());if(effective==null)effective=baseline(p,game);
        Profile config=effective;
        String[] choices={"Edit layout","Test controller live","Import layout JSON","Export layout JSON","Restore inherited/default layout","Choose built-in controller profile"};
        new ReviewSheet.Builder(a).setTitle(ALL.equals(scope.model())?"All controllers":"Controller "+scope.model())
            .setAdapter(ControlPresentationUi.choices(a,choices,false),(d,i)->{if(!current(a,scope))return;switch(i){
                case 0->edit(a,p,game,scope,config,redraw);
                case 1->test(a,scope,config);
                case 2->transfer.accept(new Transfer(scope,false,config));
                case 3->transfer.accept(new Transfer(scope,true,config));
                case 4->new ReviewSheet.Builder(a).setTitle("Restore inherited/default layout?").setView(ControlPresentationUi.notice(a,"Selected override only","Only this controller override is removed; inherited bindings stay intact."))
                    .setNegativeButton("Cancel",null).setPositiveButton("Restore",(q,w)->{if(current(a,scope)){p.edit().remove(scope.key()).apply();redraw.run();}}).show();
                case 5->new ReviewSheet.Builder(a).setTitle("Built-in profiles (SDL physical positions)")
                    .setAdapter(ControlPresentationUi.choices(a,Arrays.stream(ControllerFamilies.Family.values()).map(ControllerFamilies::label).toArray(String[]::new),false),(q,w)->
                        new ReviewSheet.Builder(a).setTitle("Use "+ControllerFamilies.label(ControllerFamilies.Family.values()[w])+" layout?")
                        .setView(ControlPresentationUi.notice(a,"Physical positions to Vita actions","SDL normalizes button positions; this starts with Vita position mappings, L1/R1 and default stick/trigger settings."))
                        .setNegativeButton("Cancel",null).setPositiveButton("Use",(dd,ww)->{
                            if(current(a,scope)){store(a,p,scope,baseline(key->""));redraw.run();}
                        }).show()).setNegativeButton("Cancel",null).show();
            }}).setNegativeButton("Cancel",null).show();
    }
    private static TextView label(Activity a,LinearLayout rows,String text){return ControlPresentationUi.label(a,rows,text,15,BrandColors.TEXT,false);}
    static void review(Activity a, SharedPreferences prefs, Game game, Scope scope, Profile before,
                       Profile proposed, Runnable done) {
        var conflicts = ControllerMapping.overlaps(proposed.v);
        if (conflicts.isEmpty()) {
            commitReviewed(a, prefs, game, scope, before, proposed, done);
            return;
        }
        var labels = new ArrayList<String>();
        var choices = new ArrayList<Runnable>();
        var message = new StringBuilder();
        for (var pair : conflicts) {
            if (message.length() > 0) message.append("\n");
            message.append(LABELS[pair.button()]).append(" · ").append(actionName(pair.first()))
                    .append(" / ").append(actionName(pair.second()));
        }
        var pair = conflicts.get(0);
        for (int displaced : new int[]{pair.first(), pair.second()}) {
            labels.add("Replace " + actionName(displaced) + " on " + LABELS[pair.button()]);
            choices.add(() -> review(a, prefs, game, scope, before,
                    new Profile(ControllerMapping.replace(proposed.v, displaced)), done));
        }
        var swapped = ControllerMapping.swap(before.v, proposed.v, pair);
        if (swapped != null) {
            labels.add("Swap assignments on " + LABELS[pair.button()]);
            choices.add(() -> review(a, prefs, game, scope, before, new Profile(swapped), done));
        }
        labels.add(conflicts.size() == 1 ? "Keep both" : "Keep all shared buttons");
        choices.add(() -> commitReviewed(a, prefs, game, scope, before, proposed, done));
        var scroll=ControlPresentationUi.notice(a,"Shared physical positions",message.toString());
        new ReviewSheet.Builder(a).setTitle("Shared buttons and chords")
                .setView(scroll).setNegativeButton("Edit / Cancel", null)
                .setPositiveButton("Review choices", (d,w) -> new ReviewSheet.Builder(a)
                        .setTitle(actionName(pair.first()) + " / " + actionName(pair.second()))
                        .setAdapter(ControlPresentationUi.choices(a,labels.toArray(new String[0]),false), (dialog,i) -> choices.get(i).run())
                        .setNegativeButton("Cancel", null).show()).show();
    }

    private static String actionName(int index) {
        return ACTION_LABEL[(index - 9) / 3] + (index % 3 == 1 ? " alternate" : " primary");
    }

    private static void commitReviewed(Activity a, SharedPreferences prefs, Game game, Scope scope,
                                       Profile before, Profile proposed, Runnable done) {
        try {
            Profile live = overridden(prefs, scope.title(), scope.model());
            if (live == null) live = baseline(prefs, game);
            if (!current(a, scope) || !java.util.Objects.equals(scope.title(), game == null ? null : game.titleId())
                    || !Arrays.equals(before.v, live.v)) throw new IllegalStateException();
            store(a, prefs, scope, proposed);
            done.run();
        } catch (RuntimeException stale) {
            Toast.makeText(a, "Could not save the layout. Check the profile and review its bindings again.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private static void edit(Activity a,SharedPreferences p,Game game,Scope scope,Profile config,Runnable redraw){
        var rows=ControlPresentationUi.body(a);
        String scopeLabel=(scope.title()==null?"Profile defaults":scope.title())+" · "
                +(ALL.equals(scope.model())?"All controllers / fallback":"Android model "+scope.model());
        ControlPresentationUi.label(a,rows,scopeLabel,13,BrandColors.SUBTLE,false);
        var sticks=rows;
        var swap=ControlPresentationUi.toggle(a,sticks,"Swap analogue sticks",config.v[0]!=0);
        var triggers=rows;
        String[] titles={"Left stick sensitivity (50-200%)","Left dead zone (0-30%)","Right stick sensitivity (50-200%)","Right dead zone (0-30%)","L2 press threshold (1-100%)","R2 press threshold (1-100%)"};
        EditText[] nums=new EditText[6];for(int i=0;i<nums.length;i++)nums[i]=ControlPresentationUi.percentage(a,i<4?sticks:triggers,titles[i],config.v[i+1],i<4?(i%2==0?50:0):1,i<4?(i%2==0?200:30):100);
        Switch[] digital=new Switch[2];for(int i=0;i<2;i++)digital[i]=ControlPresentationUi.toggle(a,triggers,(i==0?"L2":"R2")+" convert analogue input to digital button",config.v[i+7]!=0);
        label(a,rows,"Physical positions are independent of printed controller labels. Each Vita action: primary physical position, alternative, optional modifier for primary. Native PS menu shortcuts remain separately controlled.");
        Spinner[][] binds=new Spinner[17][3];
        for(int i=0;i<17;i++){
            var group=ControlPresentationUi.card(rows,ACTION_LABEL[i]);
            float effectiveScale=a instanceof LibraryActivity shell?shell.launcherAccessibility().effectiveFontScale(a.getResources().getConfiguration().fontScale):a.getResources().getConfiguration().fontScale;
            boolean columns=a.getResources().getConfiguration().screenWidthDp>=650 && effectiveScale<=1.15f;
            var line=new LinearLayout(a);line.setOrientation(columns?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);group.addView(line,-1,-2);
            for(int k=0;k<3;k++){
                var column=new LinearLayout(a);column.setOrientation(LinearLayout.VERTICAL);
                line.addView(column,new LinearLayout.LayoutParams(columns?0:-1,-2,columns?1:0));
                String name=new String[]{"Primary","Alternative","Modifier"}[k];
                var pick=ControlPresentationUi.spinner(a,column,name,LABELS,config.v[9+3*i+k]);
                pick.setContentDescription(ACTION_LABEL[i]+" "+name+" physical position");
                binds[i][k]=pick;
            }
        }
        var scroll=new ScrollView(a);scroll.addView(rows);
        var dialog=new ReviewSheet.Builder(a).setTitle("Controller layout").expanded().setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{int[] out=config.v.clone();out[0]=swap.isChecked()?1:0;for(int i=0;i<6;i++)out[i+1]=Integer.parseInt(nums[i].getText().toString());for(int i=0;i<2;i++)out[i+7]=digital[i].isChecked()?1:0;
                for(int i=0;i<17;i++)for(int k=0;k<3;k++)out[9+3*i+k]=binds[i][k].getSelectedItemPosition();
                Profile next=new Profile(out);
                review(a, p, game, scope, config, next, () -> { dialog.dismiss(); redraw.run(); });
            }catch(RuntimeException invalid){Toast.makeText(a,invalid.getMessage()==null?"Invalid controller settings":invalid.getMessage(),Toast.LENGTH_LONG).show();}
        }));dialog.show();
    }
    private static int keyCode(int k){
        return switch(k){case KeyEvent.KEYCODE_BUTTON_A->1;case KeyEvent.KEYCODE_BUTTON_B->2;case KeyEvent.KEYCODE_BUTTON_X->3;case KeyEvent.KEYCODE_BUTTON_Y->4;case KeyEvent.KEYCODE_BUTTON_START->5;case KeyEvent.KEYCODE_BUTTON_SELECT->6;case KeyEvent.KEYCODE_DPAD_UP->7;case KeyEvent.KEYCODE_DPAD_DOWN->8;case KeyEvent.KEYCODE_DPAD_LEFT->9;case KeyEvent.KEYCODE_DPAD_RIGHT->10;case KeyEvent.KEYCODE_BUTTON_THUMBL->11;case KeyEvent.KEYCODE_BUTTON_THUMBR->12;case KeyEvent.KEYCODE_BUTTON_L1->13;case KeyEvent.KEYCODE_BUTTON_R1->14;case KeyEvent.KEYCODE_BUTTON_L2->15;case KeyEvent.KEYCODE_BUTTON_R2->16;case KeyEvent.KEYCODE_BUTTON_MODE->17;default->0;};
    }
    private static float trigger(MotionEvent e,int axis,int fallback){
        InputDevice d=e.getDevice();
        if(d==null)return 0;
        int actual=d.getMotionRange(axis,e.getSource())!=null?axis:fallback;
        var range=d.getMotionRange(actual,e.getSource());if(range==null||range.getRange()<=0)return 0;
        return Math.max(0,Math.min(1,(e.getAxisValue(actual)-range.getMin())/range.getRange()));
    }
    static void testHosted(Activity a,String title){
        var g=a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        JSONObject basic;try{basic=new JSONObject(g==null?"{}":g.getString("runtime_settings","{}"));}catch(Exception bad){basic=new JSONObject();}
        JSONObject values=basic;
        Profile fallback=baseline(key->values.optString(key,""));
        var layouts=new HashMap<String,Profile>();
        try{if(g!=null)for(String line:g.getString(EXTRA,"").split("\n")){
            String[] parts=line.split(",",-1);if(parts.length!=SIZE+1||!validModel(parts[0]))continue;
            int[] v=new int[SIZE];for(int i=0;i<SIZE;i++)v[i]=Integer.parseInt(parts[i+1]);layouts.put(parts[0],new Profile(v));
        }}catch(RuntimeException invalid){layouts.clear();}
        String profile=a.getIntent().getStringExtra("vita_profile");if(profile==null)return;
        var ids=new LinkedHashMap<String,String>();ids.put(ALL,"Any controller (fallback layout)");
        for(int id:InputDevice.getDeviceIds()){var d=InputDevice.getDevice(id);if(pad(d)&&!ALL.equals(model(d)))ids.putIfAbsent(model(d),d.getName());}
        String[] keys=ids.keySet().toArray(new String[0]);
        new ReviewSheet.Builder(a).setTitle("Test launch controller layout").setAdapter(ControlPresentationUi.choices(a,ids.values().toArray(new String[0]),false),(d,i)->
            test(a,new Scope(profile,title,keys[i]),layouts.getOrDefault(keys[i],layouts.getOrDefault(ALL,fallback))))
            .setNegativeButton("Cancel",null).show();
    }
    private static float[] curve(float x,float y,int sens,int dead){
        float m=(float)Math.hypot(x,y);if(m<=dead/100f||m==0)return new float[]{0,0};
        float radius=Math.min(1,Math.max(0,(m-dead/100f)/(1-dead/100f))*sens/100f);
        return new float[]{x*radius/m,y*radius/m};
    }
    private static boolean digital(float value,int threshold,boolean enabled,boolean held){
        return enabled&&(held?100*value>Math.max(0,threshold-12):100*value>=threshold);
    }
    static void test(Activity a,Scope scope,Profile config){
        var rows=ControlPresentationUi.body(a);
        var physical=ControlPresentationUi.card(rows,"Android-reported physical input");
        TextView data=label(a,physical,"Move sticks or press buttons on one controller. No game input or settings are changed.");
        var reference=ControlPresentationUi.card(rows,"Controller illustration (display only)");
        TextView display=label(a,reference,"Controller artwork is a display-only preview of Android-reported positions.");
        var diagram=new ControllerDiagram(a);
        label(a,reference,"Reference illustrations, not calibration drawings. Artwork: Xelu / Paul Paun (CC0) and original model references.");
        var modelKeys=new ArrayList<String>();var modelLabels=new ArrayList<String>();
        modelKeys.add(null);modelLabels.add("Automatic - detected model");
        modelKeys.add("generic");modelLabels.add("Generic - positional illustration");
        for(var artwork:diagram.availableModels())if(!"generic".equals(artwork.key())){
            modelKeys.add(artwork.key());modelLabels.add(artwork.name()+" (display only)");
        }
        var modelPicker=ControlPresentationUi.spinner(a,reference,"Controller illustration, display only",modelLabels.toArray(new String[0]),0);
        // The live drawing and readings lead. Device overrides, attribution and
        // raw reports stay in the same scroll region underneath the live view.
        rows.setPadding(0,0,0,0);
        int diagramHeight=Math.min(195,Math.max(128,a.getResources().getConfiguration().screenHeightDp/3));
        rows.addView(diagram,0,new LinearLayout.LayoutParams(-1,ControlPresentationUi.dp(a,diagramHeight)));
        var help=new TextView(a);
        help.setText("Move sticks and triggers or press buttons.");
        ControlPresentationUi.control(a,help);
        help.setTextColor(ControlPresentationUi.color(a,BrandColors.TEXT));
        rows.addView(help,1,new LinearLayout.LayoutParams(-1,-2));
        Button rearReference=ControlPresentationUi.button(a,reference,"Show rear reference");rearReference.setVisibility(android.view.View.GONE);
        var mappedCard=ControlPresentationUi.card(rows,"Mapped Vita preview (not gameplay)");
        TextView mappedData=label(a,mappedCard,"No mapped input yet.");
        var samples=ControlPresentationUi.card(rows,"Reported sensors and touchpad");
        TextView sensors=label(a,samples,"Controller sensors: no Android sensor samples yet.");
        TextView touchInfo=label(a,samples,"Touchpad: no Android touchpad contacts reported.");
        Button switchDevice=ControlPresentationUi.button(a,rows,"Use another connected controller");
        rows.removeView(samples);
        rows.addView(samples,2);
        rows.removeView(physical);
        rows.addView(physical);
        var scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.addView(rows,new android.widget.FrameLayout.LayoutParams(-1,-2));
        class TestDialog extends ReviewSheet {
            final ControllerVisualModel.PhysicalState raw=new ControllerVisualModel.PhysicalState();
            int current=-1;InputDevice device;boolean mappedLt,mappedRt;
            String lastRaw="No input yet";ControllerVisualModel.Detection detected=ControllerVisualModel.detect((InputDevice)null);
            android.hardware.SensorManager sensorManager;android.hardware.SensorEventListener sensorListener;long sensorEpoch;
            final String[] sensorReadings={"Unavailable","Unavailable"};
            boolean testFocused(){return getWindow()!=null&&getWindow().getDecorView().hasWindowFocus();}
            void detachSensors(){sensorEpoch++;if(sensorManager!=null&&sensorListener!=null)sensorManager.unregisterListener(sensorListener);sensorManager=null;sensorListener=null;}
            void attachSensors(){
                detachSensors();sensorReadings[0]=sensorReadings[1]="Unavailable";
                if(android.os.Build.VERSION.SDK_INT>=31&&device!=null&&testFocused())try{
                    sensorManager=device.getSensorManager();
                    if(sensorManager!=null){
                        final long epoch=sensorEpoch;final int selected=current;
                        sensorListener=new android.hardware.SensorEventListener(){
                            public void onAccuracyChanged(android.hardware.Sensor s,int accuracy){}
                            public void onSensorChanged(android.hardware.SensorEvent e){
                                if(epoch!=sensorEpoch||selected!=current||sensorManager==null||!testFocused()||e.values.length<3)return;
                                int type=e.sensor.getType();if(type!=android.hardware.Sensor.TYPE_ACCELEROMETER&&type!=android.hardware.Sensor.TYPE_GYROSCOPE)return;
                                if(!Float.isFinite(e.values[0])||!Float.isFinite(e.values[1])||!Float.isFinite(e.values[2]))return;
                                int i=type==android.hardware.Sensor.TYPE_GYROSCOPE?1:0;
                                sensorReadings[i]=String.format(Locale.ROOT,"%.3f, %.3f, %.3f",e.values[0],e.values[1],e.values[2]);
                                sensors.setText("Controller accelerometer (m/s²): "+sensorReadings[0]+"\nController gyro (rad/s): "+sensorReadings[1]);
                            }
                        };
                        var acc=sensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
                        var gyro=sensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE);
                        if(acc!=null&&sensorManager.registerListener(sensorListener,acc,android.hardware.SensorManager.SENSOR_DELAY_UI))sensorReadings[0]="Waiting";
                        if(gyro!=null&&sensorManager.registerListener(sensorListener,gyro,android.hardware.SensorManager.SENSOR_DELAY_UI))sensorReadings[1]="Waiting";
                    }
                }catch(RuntimeException unavailable){detachSensors();}
                sensors.setText("Controller accelerometer: "+sensorReadings[0]+"\nController gyro: "+sensorReadings[1]);
            }
            android.hardware.input.InputManager manager;
            final android.hardware.input.InputManager.InputDeviceListener listener=new android.hardware.input.InputManager.InputDeviceListener(){
                @Override public void onInputDeviceAdded(int id){}
                @Override public void onInputDeviceChanged(int id){if(current==id)clear(true);}
                @Override public void onInputDeviceRemoved(int id){if(current==id)clear(true);}
            };
            TestDialog(){super(new ReviewSheet.Builder(a).setTitle("Live controller test").setView(scroll).setPositiveButton("Done",null));}
            void clear(boolean forget){
                detachSensors();raw.clear();mappedLt=mappedRt=false;lastRaw="No fresh input";
                if(forget){current=-1;device=null;detected=ControllerVisualModel.detect((InputDevice)null);}else if(current>=0)raw.select(current);
                diagram.touch(new float[0],new float[0]);touchInfo.setText("Touchpad: no reported contacts.");sensors.setText("Controller sensors: no fresh samples.");report();
            }
            @Override protected void onStart(){super.onStart();manager=a.getSystemService(android.hardware.input.InputManager.class);if(manager!=null)manager.registerInputDeviceListener(listener,null);}
            @Override protected void onStop(){clear(true);if(manager!=null){manager.unregisterInputDeviceListener(listener);manager=null;}super.onStop();}
            @Override public void onWindowFocusChanged(boolean hasFocus){super.onWindowFocusChanged(hasFocus);if(hasFocus)attachSensors();else clear(false);}
            boolean select(InputDevice d){
                if(!pad(d)||(!ALL.equals(scope.model())&&!scope.model().equals(model(d))))return false;
                // Pin one physical Android device (not merely a vendor/product model) until the user switches it.
                if(current>=0&&current!=d.getId())return false;
                if(current<0){current=d.getId();device=d;raw.select(current);detected=ControllerVisualModel.detect(d);attachSensors();}
                return true;
            }
            float axis(ControllerVisualModel.Axis a){return raw.axis(a);}
            String value(float v){return Float.isFinite(v)?String.format(Locale.ROOT,"%.2f",v):"not reported";}
            String percent(float v){return Float.isFinite(v)?String.format(Locale.ROOT,"%.0f%%",v*100):"not reported";}
            String pair(float x,float y){return value(x)+", "+value(y);}
            String mappedPair(float x,float y,int sens,int dead){
                if(!Float.isFinite(x)||!Float.isFinite(y))return "not available";
                var v=curve(x,y,sens,dead);return pair(v[0],v[1]);
            }
            void report(){
                float lx=axis(ControllerVisualModel.Axis.LEFT_X),ly=axis(ControllerVisualModel.Axis.LEFT_Y),rx=axis(ControllerVisualModel.Axis.RIGHT_X),ry=axis(ControllerVisualModel.Axis.RIGHT_Y);
                float lt=axis(ControllerVisualModel.Axis.LEFT_TRIGGER),rt=axis(ControllerVisualModel.Axis.RIGHT_TRIGGER);
                boolean[] physical=raw.buttons(),mapped=physical.clone();
                mappedLt=Float.isFinite(lt)&&digital(lt,config.v[5],config.v[7]!=0,mappedLt);
                mappedRt=Float.isFinite(rt)&&digital(rt,config.v[6],config.v[8]!=0,mappedRt);
                mapped[15]=config.v[7]!=0&&(mapped[15]||mappedLt);mapped[16]=config.v[8]!=0&&(mapped[16]||mappedRt);
                var on=new ArrayList<String>();for(int i=0;i<17;i++){int k=9+3*i;if((mapped[config.v[k]]&&(config.v[k+2]==0||mapped[config.v[k+2]]))||mapped[config.v[k+1]])on.add(ACTION_LABEL[i]);}
                var rawNames=new ArrayList<String>();for(int i=1;i<physical.length;i++)if(physical[i])rawNames.add(ControllerVisualModel.Control.at(i).key.replace('_',' '));
                String l=mappedPair(lx,ly,config.v[1],config.v[2]),r=mappedPair(rx,ry,config.v[3],config.v[4]);
                if(config.v[0]!=0){String t=l;l=r;r=t;}
                diagram.state(physical,lx,ly,rx,ry,lt,rt,detected.model().key);diagram.touch(raw.touchX(),raw.touchY());
                display.setText((diagram.automatic()?"Automatic illustration: ":"Display override: ")+diagram.displayLabel()+"\nDetected: "+detected.model().label+" — "+detected.note()+"\nRaw Android positions, not saved Vita mappings.");
                rearReference.setVisibility(diagram.canShowRear()?android.view.View.VISIBLE:android.view.View.GONE);
                rearReference.setText(diagram.rearReference()?"Show front and live highlights":"Show rear reference");
                String info=device==null?"No controller selected":device.getName()+" / "+model(device)+(device.isExternal()?" / external":" / built-in");
                data.setText(info+"\nLast raw event: "+lastRaw+"\nReported positions: "+(rawNames.isEmpty()?"None":String.join(", ",rawNames))
                        +"\nRaw left "+pair(lx,ly)+" / right "+pair(rx,ry)+"\nL2 "+percent(lt)+" / R2 "+percent(rt));
                mappedData.setText("Mapped preview: left "+l+" / right "+r+"\nL2 threshold "+config.v[5]+"% / R2 threshold "+config.v[6]+"%"
                        +"\nMapped actions: "+(on.isEmpty()?"None":String.join(", ",on)));
            }
            @Override public boolean dispatchKeyEvent(KeyEvent e){
                int action=e.getAction(),k=ControllerVisualModel.buttonIndex(e.getKeyCode());
                if(!testFocused()||k==0||!ControllerVisualModel.keySource(e.getSource())||(action!=KeyEvent.ACTION_DOWN&&action!=KeyEvent.ACTION_UP)||!select(e.getDevice()))return super.dispatchKeyEvent(e);
                raw.key(current,e.getKeyCode(),action==KeyEvent.ACTION_DOWN&&!e.isCanceled());lastRaw=KeyEvent.keyCodeToString(e.getKeyCode())+(action==KeyEvent.ACTION_DOWN?" down":" up");report();return true;
            }
            boolean touchpad(MotionEvent e){
                if(!testFocused()||!e.isFromSource(InputDevice.SOURCE_TOUCHPAD))return false;
                int action=e.getActionMasked();
                boolean button=(action==MotionEvent.ACTION_BUTTON_PRESS||action==MotionEvent.ACTION_BUTTON_RELEASE)&&e.getActionButton()==MotionEvent.BUTTON_PRIMARY;
                if(!button&&action!=MotionEvent.ACTION_DOWN&&action!=MotionEvent.ACTION_MOVE&&action!=MotionEvent.ACTION_POINTER_DOWN
                        &&action!=MotionEvent.ACTION_POINTER_UP&&action!=MotionEvent.ACTION_UP&&action!=MotionEvent.ACTION_CANCEL)return false;
                if(!select(e.getDevice()))return false;
                if(button){raw.touchClick(current,action==MotionEvent.ACTION_BUTTON_PRESS);lastRaw="Touchpad click";report();return true;}
                if(action==MotionEvent.ACTION_CANCEL)raw.touchClick(current,false);
                if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){raw.touch(current,new float[0],new float[0]);touchInfo.setText("Touchpad: released");lastRaw="Touchpad released";report();return true;}
                int skip=action==MotionEvent.ACTION_POINTER_UP?e.getActionIndex():-1;
                int count=Math.min(8,e.getPointerCount()-(skip<0?0:1));var xr=device.getMotionRange(MotionEvent.AXIS_X,e.getSource());var yr=device.getMotionRange(MotionEvent.AXIS_Y,e.getSource());
                if(xr==null||yr==null||xr.getRange()<=0||yr.getRange()<=0){raw.touch(current,new float[0],new float[0]);touchInfo.setText("Touchpad reported "+count+" pointer(s); normalized coordinates unavailable.");lastRaw="Touchpad contact";report();return true;}
                float[] x=new float[count],y=new float[count];for(int i=0,j=0;i<e.getPointerCount()&&j<count;i++){if(i==skip)continue;x[j]=ControllerVisualModel.unit(e.getX(i),xr.getMin(),xr.getMax());y[j]=ControllerVisualModel.unit(e.getY(i),yr.getMin(),yr.getMax());j++;}
                boolean good=raw.touch(current,x,y);touchInfo.setText("Touchpad: "+count+" reported pointer(s)"+(good?"":"; coordinates unavailable"));lastRaw="Touchpad contact";report();return true;
            }
            @Override public boolean dispatchTouchEvent(MotionEvent e){return touchpad(e)||super.dispatchTouchEvent(e);}
            @Override public boolean dispatchGenericMotionEvent(MotionEvent e){
                if(touchpad(e))return true;
                if(!testFocused()||!e.isFromSource(InputDevice.SOURCE_JOYSTICK)||e.getActionMasked()!=MotionEvent.ACTION_MOVE||!select(e.getDevice()))return super.dispatchGenericMotionEvent(e);
                float[] right=ControllerVisualModel.rightAxes(e);
                raw.motion(current,ControllerVisualModel.signedAxis(e,MotionEvent.AXIS_X),ControllerVisualModel.signedAxis(e,MotionEvent.AXIS_Y),right[0],right[1],
                        ControllerVisualModel.triggerAxis(e,MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_BRAKE),ControllerVisualModel.triggerAxis(e,MotionEvent.AXIS_RTRIGGER,MotionEvent.AXIS_GAS),
                        ControllerVisualModel.signedAxis(e,MotionEvent.AXIS_HAT_X),ControllerVisualModel.signedAxis(e,MotionEvent.AXIS_HAT_Y));lastRaw="Joystick movement";report();return true;
            }
        }
        var dialog=new TestDialog();
        modelPicker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> parent){}public void onItemSelected(AdapterView<?> parent,android.view.View v,int position,long id){diagram.displayModel(modelKeys.get(position));dialog.report();}});
        rearReference.setOnClickListener(v->{diagram.toggleRear();dialog.report();});
        switchDevice.setOnClickListener(v->dialog.clear(true));
        dialog.report();dialog.show();
    }
}
