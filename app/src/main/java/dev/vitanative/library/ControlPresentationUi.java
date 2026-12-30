package dev.vitanative.library;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

/** Scoped visual helpers for control setup and input-test dialogs; no input dispatch or persistence. */
final class ControlPresentationUi {
    private ControlPresentationUi(){}
    static int dp(Activity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    static int color(Activity a,int role){return a instanceof LibraryActivity shell?shell.launcherColor(role):role;}
    static float sp(Activity a,int n){return a instanceof LibraryActivity shell?shell.launcherAccessibility().textSp(n):n;}
    static LinearLayout body(Activity a){
        var row=new LinearLayout(a);row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(a,16),dp(a,8),dp(a,16),dp(a,12));return row;
    }
    static LinearLayout card(LinearLayout parent,String title){
        if(parent instanceof SettingsSurface.Pane p) return p.ui.group(parent,title);
        Activity a=(Activity)parent.getContext();
        var card=new LinearLayout(a);card.setOrientation(LinearLayout.VERTICAL);
        var bg=new GradientDrawable();
        bg.setColor(a instanceof LibraryActivity shell?shell.launcherPanelColor(BrandColors.PANEL):BrandColors.PANEL);
        bg.setCornerRadius(dp(a,LauncherVisualStyle.PANEL_RADIUS_DP));
        card.setBackground(bg);card.setPadding(dp(a,14),dp(a,10),dp(a,14),dp(a,12));
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.topMargin=dp(a,6);slot.bottomMargin=dp(a,6);parent.addView(card,slot);
        if(title!=null&&!title.isBlank())label(a,card,title,18,BrandColors.TEXT,true);return card;
    }
    static TextView label(Activity a,LinearLayout parent,String text,int size,int role,boolean heading){
        var v=new TextView(a);v.setText(text);v.setTextSize(sp(a,size));v.setTextColor(color(a,role));
        v.setLineSpacing(0,1.08f);v.setPadding(0,dp(a,5),0,dp(a,3));
        if(heading){v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));v.setAccessibilityHeading(true);}
        parent.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    static void control(Activity a,TextView v){
        v.setMinHeight(dp(a,48));v.setTextSize(sp(a,16));v.setSingleLine(false);
        if(a instanceof LibraryActivity shell&&v instanceof CompoundButton b){
            b.setTextColor(shell.launcherColor(BrandColors.TEXT));
            b.setButtonTintList(android.content.res.ColorStateList.valueOf(shell.launcherColor(BrandColors.HIGHLIGHT)));
        }
    }
    static CheckBox check(Activity a,LinearLayout parent,String name,boolean checked){
        var v=new CheckBox(a);v.setText(name);v.setChecked(checked);control(a,v);
        if(a instanceof LibraryActivity shell){
            v.setBackground(CatalogUi.states(shell,shell.launcherPanelColor(BrandColors.SURFACE),11,false));
            v.setPaddingRelative(dp(a,10),dp(a,8),dp(a,12),dp(a,8));
        }
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,5);
        parent.addView(v,slot);return v;
    }
    static Switch toggle(Activity a,LinearLayout parent,String name,boolean checked){
        var control=new Switch(a);control.setText(name);control.setChecked(checked);control.setShowText(false);
        control.setTextSize(sp(a,16));control.setTextColor(color(a,BrandColors.TEXT));
        control.setMinHeight(dp(a,53));control.setPadding(dp(a,16),dp(a,6),dp(a,16),dp(a,6));
        int accent=color(a,BrandColors.HIGHLIGHT);
        control.setThumbTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{color(a,BrandColors.ON_PRIMARY),android.graphics.Color.WHITE}));
        control.setTrackTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{accent,color(a,BrandColors.SUBTLE)}));
        if(a instanceof LibraryActivity shell)control.setBackground(CatalogUi.states(shell,shell.launcherPanelColor(BrandColors.SURFACE),11,false));
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,5);parent.addView(control,slot);return control;
    }
    static Button disclosure(Activity a,LinearLayout parent,String name,View detail){
        var control=button(a,parent,name);detail.setVisibility(View.GONE);control.setStateDescription("Collapsed");
        control.setOnClickListener(v->{boolean open=detail.getVisibility()!=View.VISIBLE;detail.setVisibility(open?View.VISIBLE:View.GONE);
            control.setStateDescription(open?"Expanded":"Collapsed");
            if(open)detail.post(()->detail.requestRectangleOnScreen(new android.graphics.Rect(0,0,detail.getWidth(),Math.min(detail.getHeight(),dp(a,180)))));
        });return control;
    }
    static EditText inlineNumber(Activity a,LinearLayout parent,String name,int value){
        var row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);
        var title=new TextView(a);title.setText(name);title.setTextSize(sp(a,16));title.setTextColor(color(a,BrandColors.TEXT));
        row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        var input=a instanceof LibraryActivity shell?shell.launcherField():new EditText(a);
        input.setId(View.generateViewId());title.setLabelFor(input.getId());input.setContentDescription(name);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);input.setText(Integer.toString(value));input.setGravity(Gravity.CENTER);
        input.setTextColor(color(a,BrandColors.HIGHLIGHT));input.setMinHeight(dp(a,48));
        row.addView(input,new LinearLayout.LayoutParams(dp(a,80),-2));row.setPadding(dp(a,12),dp(a,3),dp(a,12),dp(a,3));
        if(a instanceof LibraryActivity shell)row.setBackground(CatalogUi.states(shell,shell.launcherPanelColor(BrandColors.SURFACE),11,false));
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,5);parent.addView(row,slot);return input;
    }
    static Button button(Activity a,LinearLayout parent,String name){
        Button v = a instanceof LibraryActivity shell
                ? CatalogUi.choice(shell,name,"",ReviewIcons.symbol(name),false,()->{}) : new Button(a);
        v.setText(name);v.setAllCaps(false);control(a,v);
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,5);
        parent.addView(v,slot);return v;
    }
    static Spinner spinner(Activity a,LinearLayout parent,String name,String[] names,int i){
        var label=label(a,parent,name,15,BrandColors.SUBTLE,false);
        var v=new Spinner(a);v.setId(View.generateViewId());label.setLabelFor(v.getId());v.setContentDescription(name);
        var adapter=new ArrayAdapter<String>(a,android.R.layout.simple_spinner_item,names){
            @Override public View getView(int position,View recycled,ViewGroup parent){
                var row=super.getView(position,recycled,parent);
                if(row instanceof TextView text){text.setTextSize(sp(a,16));text.setTextColor(color(a,BrandColors.TEXT));text.setSingleLine(false);text.setEllipsize(null);}
                return row;
            }
            @Override public View getDropDownView(int position,View recycled,ViewGroup parent){
                var row=super.getDropDownView(position,recycled,parent);if(row instanceof TextView text)rowText(a,text);return row;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);v.setAdapter(adapter);v.setSelection(i);
        v.setMinimumHeight(dp(a,48));parent.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    static EditText number(Activity a,LinearLayout parent,String name,int value){
        var label=label(a,parent,name,15,BrandColors.SUBTLE,false);
        EditText input=a instanceof LibraryActivity shell?shell.launcherField():new EditText(a);
        input.setId(View.generateViewId());label.setLabelFor(input.getId());
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);input.setText(Integer.toString(value));input.setMinHeight(dp(a,48));
        parent.addView(input,new LinearLayout.LayoutParams(-1,-2));return input;
    }
    static EditText percentage(Activity a,LinearLayout parent,String name,int value,int min,int max){
        var group=new LinearLayout(a);group.setOrientation(LinearLayout.VERTICAL);
        boolean compact=a.getResources().getConfiguration().screenWidthDp>=320
                && (a instanceof LibraryActivity shell?shell.launcherAccessibility().effectiveFontScale(a.getResources().getConfiguration().fontScale):a.getResources().getConfiguration().fontScale)<=1.15f;
        group.setPadding(dp(a,12),dp(a,2),dp(a,12),dp(a,2));
        if(a instanceof LibraryActivity shell)
            group.setBackground(CatalogUi.states(shell,shell.launcherPanelColor(BrandColors.SURFACE),11,false));
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,4);parent.addView(group,slot);
        int range=name.indexOf(" (");String display=range>0?name.substring(0,range):name;
        TextView title=compact?new TextView(a):label(a,group,name,16,BrandColors.TEXT,false);
        title.setContentDescription(name);title.setTooltipText(name);
        if(compact){title.setText(display);title.setTextSize(sp(a,16));title.setTextColor(color(a,BrandColors.TEXT));title.setIncludeFontPadding(false);}
        var row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);group.addView(row,-1,-2);
        if(compact)row.addView(title,new LinearLayout.LayoutParams(0,-2,.55f));
        var slider=new SeekBar(a);slider.setMin(min);slider.setMax(max);slider.setProgress(value);
        slider.setContentDescription(name+", percent");slider.setMinimumHeight(dp(a,48));
        int accent=color(a,BrandColors.HIGHLIGHT);
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        slider.setThumbTintList(android.content.res.ColorStateList.valueOf(accent));
        row.addView(slider,new LinearLayout.LayoutParams(0,dp(a,48),compact?.45f:1));
        EditText input=a instanceof LibraryActivity shell?shell.launcherField():new EditText(a);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);input.setText(Integer.toString(value));
        input.setContentDescription(name+", direct percentage entry");input.setGravity(Gravity.CENTER);
        input.setTextSize(sp(a,16));input.setTextColor(accent);input.setMinHeight(dp(a,48));
        input.setId(View.generateViewId());title.setLabelFor(input.getId());
        input.setHint(min+"–"+max+"%");
        row.addView(input,new LinearLayout.LayoutParams(dp(a,compact?58:66),-2));
        var unit=new TextView(a);unit.setText("%");unit.setTextColor(accent);unit.setTextSize(sp(a,14));
        unit.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);row.addView(unit);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar v){}
            public void onStopTrackingTouch(SeekBar v){}
            public void onProgressChanged(SeekBar v,int progress,boolean user){if(user)input.setText(Integer.toString(progress));}
        });
        input.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                try{int n=Integer.parseInt(s.toString());if(n>=min&&n<=max)slider.setProgress(n);}
                catch(NumberFormatException ignored){/* The owning Save handler retains validation. */}
            }
            public void afterTextChanged(android.text.Editable value){}
        });
        return input;
    }
    static ScrollView notice(Activity a,String title,String value){
        var body=body(a);var card=card(body,title);label(a,card,value,15,BrandColors.TEXT,false);
        var scroll=new ScrollView(a);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));return scroll;
    }
    private static void rowText(Activity a,TextView v){
        v.setTextSize(sp(a,16));v.setTextColor(color(a,BrandColors.TEXT));v.setSingleLine(false);v.setEllipsize(null);
        v.setMinHeight(dp(a,53));v.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);v.setPadding(dp(a,16),dp(a,10),dp(a,16),dp(a,10));
        if(v instanceof CheckedTextView checked)checked.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(color(a,BrandColors.HIGHLIGHT)));
    }
    static ListAdapter choices(Activity a,String[] values,boolean checked){
        return new ArrayAdapter<String>(a,checked?android.R.layout.simple_list_item_single_choice:android.R.layout.simple_list_item_1,values){
            @Override public View getView(int position,View recycled,ViewGroup parent){
                var row=super.getView(position,recycled,parent);if(row instanceof TextView text)rowText(a,text);return row;
            }
        };
    }
}
