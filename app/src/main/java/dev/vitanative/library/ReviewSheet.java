package dev.vitanative.library;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/**
 * Launcher sheets. AlertDialog is retained as a callback contract (including list choice
 * state and post-show validation), but the window content is entirely app-owned.
 */
public class ReviewSheet extends AlertDialog {
    public static final class Builder {
        final Context context;
        CharSequence title, message;
        View content;
        final CharSequence[] labels = new CharSequence[3];
        final OnClickListener[] clicks = new OnClickListener[3];
        ListAdapter adapter;
        int selected=-1, choice, packageStep;
        boolean[] checks;
        boolean cancelable=true, valueRows, expanded;
        OnCancelListener cancel;
        OnDismissListener dismiss;
        OnClickListener item;
        OnMultiChoiceClickListener multiple;
        public Builder(Context context) { this.context=context; }
        Builder packageStep(int step) { packageStep=step; return this; }
        public Context getContext() { return context; }
        public Builder setTitle(CharSequence value) { title=value; return this; }
        public Builder setTitle(int res) { return setTitle(context.getText(res)); }
        public Builder setMessage(CharSequence value) { message=value; return this; }
        public Builder setMessage(int res) { return setMessage(context.getText(res)); }
        public Builder setView(View v) { content=v; return this; }
        public Builder valueRows() { valueRows=true; return this; }
        public Builder expanded() { expanded=true; return this; }
        public Builder setCancelable(boolean value) { cancelable=value; return this; }
        public Builder setOnCancelListener(OnCancelListener listener) { cancel=listener; return this; }
        public Builder setOnDismissListener(OnDismissListener listener) { dismiss=listener; return this; }
        private Builder button(int i,CharSequence label,OnClickListener listener) {
            labels[i]=label; clicks[i]=listener; return this;
        }
        public Builder setPositiveButton(CharSequence label,OnClickListener listener) { return button(0,label,listener); }
        public Builder setNegativeButton(CharSequence label,OnClickListener listener) { return button(1,label,listener); }
        public Builder setNeutralButton(CharSequence label,OnClickListener listener) { return button(2,label,listener); }
        public Builder setPositiveButton(int id,OnClickListener listener) { return button(0,context.getText(id),listener); }
        public Builder setNegativeButton(int id,OnClickListener listener) { return button(1,context.getText(id),listener); }
        public Builder setNeutralButton(int id,OnClickListener listener) { return button(2,context.getText(id),listener); }
        public Builder setAdapter(ListAdapter source,OnClickListener listener) {
            adapter=source; item=listener; return this;
        }
        public Builder setItems(CharSequence[] values,OnClickListener listener) {
            return setAdapter(new ArrayAdapter<>(context,android.R.layout.simple_list_item_1,values),listener);
        }
        public Builder setSingleChoiceItems(CharSequence[] values,int index,OnClickListener listener) {
            return setSingleChoiceItems(new ArrayAdapter<>(context,android.R.layout.simple_list_item_single_choice,values),index,listener);
        }
        public Builder setSingleChoiceItems(ListAdapter source,int index,OnClickListener listener) {
            choice=ListView.CHOICE_MODE_SINGLE; selected=index; return setAdapter(source,listener);
        }
        public Builder setMultiChoiceItems(CharSequence[] values,boolean[] initial,OnMultiChoiceClickListener listener) {
            checks=initial; multiple=listener; choice=ListView.CHOICE_MODE_MULTIPLE;
            return setAdapter(new ArrayAdapter<>(context,android.R.layout.simple_list_item_multiple_choice,values),null);
        }
        public ReviewSheet create() { return new ReviewSheet(this); }
        public ReviewSheet show() { ReviewSheet d=create(); d.show(); return d; }
    }

    private final Builder spec;
    private final Context owner;
    private final HostedMenuVisuals hosted;
    private final Button[] buttons=new Button[3];
    private ListView list;
    private TextView heading, message;
    private final int panel, row, text, subtle, accent, onAccent, border, secondary, focus;
    private final boolean narrow, shortScreen, tablet, light;
    private final int width, height, inset;

    ReviewSheet(Builder spec) {
        super(spec.context,android.R.style.Theme_Material_Dialog_NoActionBar);
        this.spec=spec;
        owner=spec.context;
        hosted=owner instanceof android.app.Activity a && !(owner instanceof LibraryActivity)?HostedMenuVisuals.read(a):null;
        var config=owner.getResources().getConfiguration();
        width=config.screenWidthDp; height=config.screenHeightDp;
        narrow=width<650; shortScreen=height<450; tablet=width>1050;
        inset=narrow?15:24;
        panel=color(BrandColors.PANEL,0xff121e34);
        text=color(BrandColors.TEXT,0xfff1f5ff);
        subtle=color(BrandColors.SUBTLE,0xffb5c4dc);
        accent=color(BrandColors.PRIMARY,0xff6af2cf);
        onAccent=color(BrandColors.ON_PRIMARY,0xff080f1e);
        border=color(BrandColors.OUTLINE,0xff344660);
        focus=color(BrandColors.HIGHLIGHT,0xff6af2cf);
        light=Color.luminance(panel)>.5;
        row=panel==0xff121e34?0xff1e2d47:color(BrandColors.SURFACE,0xff1e2d47);
        secondary=panel==0xff121e34?0xff293a55:color(BrandColors.ACTIVE,0xff293a55);
        setCancelable(spec.cancelable);
        setCanceledOnTouchOutside(spec.cancelable);
        if(spec.cancel!=null)setOnCancelListener(spec.cancel);
        if(spec.dismiss!=null)setOnDismissListener(spec.dismiss);
    }
    private int color(int role,int fallback) {
        return owner instanceof LibraryActivity activity ? activity.launcherColor(role) : hosted!=null?hosted.color(role):fallback;
    }
    private int dp(int n){return Math.round(n*owner.getResources().getDisplayMetrics().density);}
    private GradientDrawable fill(int bg,int radius,int edge,int stroke) {
        var d=new GradientDrawable();d.setCornerRadius(dp(radius));d.setColor(bg);
        if(stroke>0)d.setStroke(dp(stroke),edge);
        return d;
    }
    private Drawable states(int normal,int active,boolean action) {
        var states=new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},fill(row,11,0,0));
        var ring=new LayerDrawable(new Drawable[]{fill(0,16,focus,3),fill(active,11,0,0)});
        ring.setLayerInset(1,dp(5),dp(5),dp(5),dp(5));
        states.addState(new int[]{android.R.attr.state_focused},ring);
        if(action)states.addState(new int[]{android.R.attr.state_activated},ring);
        states.addState(new int[]{android.R.attr.state_selected},fill(active,11,focus,3));
        states.addState(new int[]{android.R.attr.state_pressed},fill(active,11,focus,3));
        states.addState(new int[0],fill(normal,11,0,0));
        return states;
    }
    private void font(TextView t,int size,int tint,boolean bold) {
        t.setTextSize(owner instanceof LibraryActivity a?a.launcherAccessibility().textSp(size):hosted!=null?hosted.sp(size):size);
        t.setTypeface(Typeface.create(Typeface.DEFAULT,bold?(size>=22?750:600):500,false));
        t.setTextColor(tint); t.setIncludeFontPadding(false); t.setSingleLine(false);
        t.setLetterSpacing(size>=22?-.026f:-.006f);
        t.setLineSpacing(0,1.08f);
    }
    private TextView label(CharSequence s,int size,int tint,boolean bold) {
        TextView t=new TextView(owner);font(t,size,tint,bold);t.setText(s);return t;
    }
    private static boolean danger(CharSequence label) {
        if(label==null)return false;
        return label.toString().toLowerCase(Locale.ROOT).matches("(?s)^(remove|reset|delete|exit|quit|overwrite|disconnect|restart|cancel (active )?build|uninstall|clear (cache|current|pipeline)|replace|permanently|confirm replacement|löschen|entfernen|zurücksetzen).*");
    }
    private static boolean hasEditor(View v) {
        if(v instanceof EditText)return true;
        if(v instanceof ViewGroup group)
            for(int i=0;i<group.getChildCount();i++)if(hasEditor(group.getChildAt(i)))return true;
        return false;
    }
    private boolean warn() {
        String title=String.valueOf(spec.title).toLowerCase(Locale.ROOT);
        return danger(spec.labels[0]) || danger(spec.labels[2]) || title.matches("(?s).*(fail|unavailable|cannot|error|invalid|conflict|missing|warning|not found|not available|could not|fehler|nicht verfügbar).*");
    }
    @Override public Button getButton(int which){return which>=-3&&which<0?buttons[-which-1]:null;}
    @Override public ListView getListView(){return list;}
    @Override public void setTitle(CharSequence title){
        super.setTitle(title);
        if(heading!=null)heading.setText(title);
    }
    @Override public void setMessage(CharSequence value) {
        if(spec!=null)spec.message=value;
        if(message!=null){message.setText(value);message.setVisibility(value==null?View.GONE:View.VISIBLE);}
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w=getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(.68f);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        w.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        if(spec.packageStep!=0 && owner instanceof LibraryActivity activity){
            w.setLayout(-1,-1);
            w.setGravity(Gravity.TOP);
            w.setTitle(spec.title);
            var content=PackageSteps.surface(activity,spec.packageStep,spec.title,spec.content,
                    spec.cancelable?this::cancel:null,actions(width));
            setContentView(content);
            preferSafeAction();
            return;
        }
        if(height>width)w.setGravity(Gravity.BOTTOM);
        boolean wide=spec.adapter!=null&&spec.adapter.getCount()>7;
        int pad=narrow?10:15;
        int sheetWidth=narrow?width-2*pad:Math.round((width-2*pad)*(tablet?.57f:shortScreen?.86f:spec.expanded?.76f:wide?.76f:.67f));
        w.setLayout(dp(sheetWidth),-2);
        var sheet=new LinearLayout(owner);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(fill(panel,22,border,1));sheet.setClipToOutline(true);
        sheet.setPadding(dp(1),dp(1),dp(1),dp(1));
        if(spec.title!=null){
            w.setTitle(spec.title);
            heading=label(spec.title,shortScreen?22:height>width?23:25,text,true);
            heading.setAccessibilityHeading(true);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            int side=dp(narrow?16:shortScreen?20:25);
            heading.setPadding(side,dp(shortScreen?13:21),side,dp(shortScreen?6:10));
            heading.setCompoundDrawablesRelative(ReviewIcons.icon(owner,warn()?"warn":ReviewIcons.symbol(spec.title),
                    warn()&&!light?0xffffbe6c:focus,28),null,null,null);
            heading.setCompoundDrawablePadding(dp(12));
            sheet.addView(heading,-1,-2);
        }
        View body=spec.adapter==null?content():choices();
        sheet.addView(body,new LinearLayout.LayoutParams(-1,-2,1f));
        if(spec.labels[0]!=null||spec.labels[1]!=null||spec.labels[2]!=null){
            View line=new View(owner);line.setBackgroundColor(border);sheet.addView(line,-1,dp(1));
            sheet.addView(actions(sheetWidth),-1,-2);
        }
        // The only bounded child is the scroll region. The header and actions remain reachable.
        var frame=new FrameLayout(owner);
        frame.setPadding(0,dp(spec.expanded?4:pad),0,dp(spec.expanded?4:pad));
        frame.addView(sheet,-1,-2);
        setContentView(frame);
        preferSafeAction();
    }
    private void preferSafeAction(){
        Button safe=buttons[1]!=null?buttons[1]:buttons[0];
        if(safe==null || danger(safe.getText()) || hasEditor(spec.content))return;
        safe.setFocusedByDefault(true);
        // One real safe focus target avoids simultaneously outlining the list's
        // initial selection and the Cancel action in touch mode.
        safe.setFocusableInTouchMode(true);
        safe.requestFocus();
        if(list!=null){
            // AbsListView can retain an initial selector even after focus leaves it.
            var selector=new StateListDrawable();
            selector.addState(new int[]{android.R.attr.state_focused},fill(0,11,focus,3));
            selector.addState(new int[]{android.R.attr.state_pressed},fill(0,11,focus,3));
            selector.addState(new int[0],fill(0,11,0,0));
            list.setSelector(selector);
        }
    }
    private View content() {
        var column=new LinearLayout(owner);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(inset),dp(narrow?10:12),dp(inset),dp(spec.expanded?0:narrow?10:18));
        boolean warning=warn()&&spec.message!=null;
        message=label(spec.message,warning?16:17,warning&&!light?0xffffe0ac:text,false);
        message.setId(android.R.id.message);message.setLineSpacing(0,warning?1.28f:1.18f);
        message.setPadding(dp(warning?16:5),dp(warning?13:7),dp(warning?16:5),dp(warning?13:7));
        if(warning){
            message.setBackground(fill(light?0xffffefd4:0xff423529,12,0,0));
            if(light) message.setTextColor(0xff533701);
            message.setCompoundDrawablesRelative(ReviewIcons.icon(owner,"warn",light?0xff855300:0xffffbf62,23),null,null,null);
            message.setCompoundDrawablePadding(dp(12));
        }
        if(spec.message==null)message.setVisibility(View.GONE);
        column.addView(message,-1,-2);
        if(spec.content!=null){
            if(spec.content instanceof EditText field) styleInput(field);
            column.addView(spec.content,new LinearLayout.LayoutParams(-1,-2,1f));
            if(spec.content instanceof ScrollView || spec.content instanceof ListView)return column;
        }
        var scroll=new ScrollView(owner);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.addView(column,-1,-2);
        return scroll;
    }
    private void styleInput(EditText field) {
        field.setTextColor(focus); field.setHintTextColor(subtle);
        field.setBackgroundTintList(null);
        field.setBackground(fill(row,11,color(BrandColors.CONTROL_OUTLINE,0xff7385a2),1));
        field.setPadding(dp(15),dp(11),dp(15),dp(11));field.setMinHeight(dp(53));
    }
    private View choices() {
        list=new ListView(owner);
        list.setPadding(dp(inset),dp(12),dp(inset),dp(18));list.setClipToPadding(false);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));list.setDividerHeight(dp(5));
        list.setSelector(fill(0,11,focus,3));
        list.setDrawSelectorOnTop(true);
        list.setChoiceMode(spec.choice);
        list.setAdapter(new Rows(spec.adapter));
        if(spec.selected>=0&&spec.selected<spec.adapter.getCount()){
            list.setItemChecked(spec.selected,true);list.setSelection(spec.selected);
        }
        if(spec.checks!=null)for(int i=0;i<spec.checks.length;i++)list.setItemChecked(i,spec.checks[i]);
        list.setOnItemClickListener((parent,v,i,id)->{
            if(spec.choice==ListView.CHOICE_MODE_MULTIPLE){
                boolean on=list.isItemChecked(i);
                if(spec.checks!=null)spec.checks[i]=on;
                if(spec.multiple!=null)spec.multiple.onClick(this,i,on);
            } else {
                if(spec.item!=null)spec.item.onClick(this,i);
                if(spec.choice==ListView.CHOICE_MODE_NONE)dismiss();
            }
        });
        if(spec.message==null && spec.content==null)return list;
        var column=new LinearLayout(owner);
        column.setOrientation(LinearLayout.VERTICAL);
        // Lists must not hide the safety guidance or custom fields supplied by the caller.
        var guidance=new FrameLayout(owner){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int limit=Math.min(MeasureSpec.getSize(heightSpec),dp(Math.max(80,height/3)));
                if(MeasureSpec.getMode(heightSpec)==MeasureSpec.UNSPECIFIED)limit=dp(Math.max(80,height/3));
                super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        guidance.addView(content(),new FrameLayout.LayoutParams(-1,-2));
        column.addView(guidance,new LinearLayout.LayoutParams(-1,-2));
        column.addView(list,new LinearLayout.LayoutParams(-1,-2,1f));
        return column;
    }
    private final class Rows extends BaseAdapter {
        final ListAdapter source;
        Rows(ListAdapter source){this.source=source;}
        @Override public int getCount(){return source.getCount();}
        @Override public Object getItem(int i){return source.getItem(i);}
        @Override public long getItemId(int i){return source.getItemId(i);}
        @Override public boolean isEnabled(int i){return source.isEnabled(i);}
        @Override public boolean areAllItemsEnabled(){return source.areAllItemsEnabled();}
        @Override public int getViewTypeCount(){return source.getViewTypeCount();}
        @Override public int getItemViewType(int i){return source.getItemViewType(i);}
        @Override public void registerDataSetObserver(android.database.DataSetObserver o){source.registerDataSetObserver(o);}
        @Override public void unregisterDataSetObserver(android.database.DataSetObserver o){source.unregisterDataSetObserver(o);}
        @Override public View getView(int i, View recycled, ViewGroup parent) {
            View v=source.getView(i,!spec.valueRows || recycled instanceof TextView ? recycled : null,parent);
            if(v instanceof TextView t){
                if(spec.valueRows && spec.choice==ListView.CHOICE_MODE_NONE && !danger(t.getText())){
                    String full=t.getText().toString();
                    int split=full.indexOf(": ");int skip=2;
                    if(split<0){split=full.indexOf(" · ");skip=3;}
                    if(split<0){split=full.indexOf(" — ");skip=3;}
                    if(split>0 && split+skip<full.length())return valueRow(full,split,skip,source.isEnabled(i));
                }
                boolean risk=danger(t.getText());
                font(t,17,risk&&!light?0xffffafac:text,true);
                t.setEllipsize(null);t.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
                t.setBackground(states(row,secondary,false));
                t.setMinHeight(dp(53));
                t.setPadding(dp(narrow?12:16),dp(10),dp(narrow?12:16),dp(10));
                Drawable start=t.getCompoundDrawablesRelative()[0];
                Drawable end=null;
                if(spec.choice!=ListView.CHOICE_MODE_NONE){
                    if(t instanceof CheckedTextView checked)checked.setCheckMarkDrawable(null);
                    if(start instanceof GradientDrawable)end=start;
                    StateListDrawable mark=new StateListDrawable();
                    int radius=spec.choice==ListView.CHOICE_MODE_MULTIPLE?4:10;
                    Drawable tick=ReviewIcons.icon(owner,"check",onAccent,16);
                    LayerDrawable checked=new LayerDrawable(new Drawable[]{fill(accent,radius,0,0),tick});
                    checked.setLayerInset(1,dp(2),dp(2),dp(2),dp(2));
                    mark.addState(new int[]{android.R.attr.state_checked},checked);
                    mark.addState(new int[]{android.R.attr.state_activated},checked);
                    mark.addState(new int[0],fill(0,radius,subtle,2));
                    mark.setBounds(0,0,dp(20),dp(20));start=mark;
                }else{
                    if(!(start instanceof GradientDrawable))start=ReviewIcons.icon(owner,ReviewIcons.symbol(t.getText()),light?subtle:0xffafc2f6,narrow?20:23);
                    end=ReviewIcons.icon(owner,"right",subtle,16);
                }
                t.setCompoundDrawablesRelative(start,null,end,null);t.setCompoundDrawablePadding(dp(13));
                t.setAlpha(source.isEnabled(i)?1f:.50f);
            }
            return v;
        }
    }
    private View valueRow(String full,int split,int skip,boolean enabled) {
        TextView name=label(full.substring(0,split),17,text,true);
        TextView value=label(full.substring(split+skip),16,accent,true);
        var tile=new LinearLayout(owner){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int available=MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
                name.measure(MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED),heightSpec);
                value.measure(MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED),heightSpec);
                boolean stack=name.getMeasuredWidth()+value.getMeasuredWidth()+dp(18)>available;
                setOrientation(stack?VERTICAL:HORIZONTAL);
                name.setLayoutParams(new LinearLayout.LayoutParams(stack?-1:0,-2,stack?0:1));
                var lp=new LinearLayout.LayoutParams(stack?-1:-2,-2);
                lp.topMargin=stack?dp(4):0;lp.setMarginStart(stack?0:dp(14));value.setLayoutParams(lp);
                value.setGravity(stack?Gravity.START:Gravity.END);
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        tile.setGravity(Gravity.CENTER_VERTICAL);tile.setMinimumHeight(dp(53));
        tile.setPadding(dp(narrow?12:16),dp(10),dp(narrow?12:16),dp(10));
        tile.setBackground(states(row,secondary,false));tile.setEnabled(enabled);tile.setAlpha(enabled?1f:.5f);
        tile.setContentDescription(full);tile.setScreenReaderFocusable(true);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(name);tile.addView(value);return tile;
    }
    private View actions(int widthDp) {
        var bar=new LinearLayout(owner);
        int side=dp(narrow?12:shortScreen?14:20),vertical=dp(narrow?13:shortScreen?10:16);
        bar.setPadding(side,vertical,side,vertical);bar.setGravity(Gravity.END);
        int total=side*2;
        // Cancel leads two-button sheets. Preserve utility, cancel, confirm order on three-button forms.
        int[] order=spec.labels[0]==null?new int[]{1,2}:
                hasEditor(spec.content) && "Clear".contentEquals(String.valueOf(spec.labels[2]))?new int[]{1,2,0}:new int[]{2,1,0};
        for(int i:order){
            CharSequence label=spec.labels[i]; if(label==null)continue;
            Button b=buttons[i]=new Button(owner);
            b.setId(i==0?android.R.id.button1:i==1?android.R.id.button2:android.R.id.button3);
            b.setText(label);b.setAllCaps(false);b.setStateListAnimator(null);
            boolean risk=danger(label);
            boolean primary=!risk && (i==0 || (i==2 && spec.labels[0]==null));
            int bg=risk?(light?0xffffdce1:0xff442a37):primary?accent:secondary;
            int fg=risk?(light?0xff8d1435:0xffffafac):primary?onAccent:text;
            font(b,shortScreen?15:16,fg,true);
            b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{subtle,fg}));
            b.setBackgroundTintList(null);b.setBackground(states(bg,bg,true));b.setGravity(Gravity.CENTER);
            b.setMinWidth(dp(48));b.setMinimumWidth(dp(48));b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));
            int horizontal=dp(narrow?13:shortScreen?15:19);
            b.setPadding(horizontal,dp(10),horizontal,dp(10));
            b.setOnClickListener(v->{
                if(spec.clicks[i]!=null)spec.clicks[i].onClick(this,-i-1);
                dismiss();
            });
            b.measure(0,0);total+=b.getMeasuredWidth()+(bar.getChildCount()==0?0:dp(10));
            var slot=new LinearLayout.LayoutParams(-2,-2);
            if(bar.getChildCount()>0)slot.setMarginStart(dp(10));
            bar.addView(b,slot);
        }
        if(total>dp(widthDp-2) && bar.getChildCount()==3 && buttons[0]!=null){
            Button confirm=buttons[0];
            int topWidth=total-confirm.getMeasuredWidth()-dp(10);
            if(topWidth<=dp(widthDp-2)){
                bar.removeView(confirm);
                var wrap=new LinearLayout(owner);wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.addView(bar,-1,-2);
                var last=new LinearLayout(owner);last.setGravity(Gravity.END);
                last.setPadding(side,0,side,vertical);
                last.addView(confirm,new LinearLayout.LayoutParams(-2,-2));wrap.addView(last,-1,-2);
                return wrap;
            }
        }
        if(total>dp(widthDp-2)){
            bar.setOrientation(LinearLayout.VERTICAL);
            for(int i=0;i<bar.getChildCount();i++){
                var lp=new LinearLayout.LayoutParams(-1,-2);
                lp.topMargin=i==0?0:dp(6);bar.getChildAt(i).setLayoutParams(lp);
            }
        }
        return bar;
    }
}

