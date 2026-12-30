package dev.vitanative.library;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Button;
import android.widget.TextView;
import java.util.Map;
import android.graphics.Typeface;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;

/** Java-hosted menu visuals only, isolated from guest input and settings persistence. */
public final class HostedMenuVisuals {
    private final Activity owner;
    private final LibraryTheme theme;
    private final LibraryAccessibility accessibility;
    private HostedMenuVisuals(Activity owner, Map<String,?> values) {
        this.owner=owner;
        this.theme=values==null
                ? LibraryTheme.DEFAULT
                : LibraryTheme.restore(values);
        this.accessibility=LibraryAccessibility.restore(values==null?Map.of():values);
    }
    public static HostedMenuVisuals read(Activity owner) {
        String profile=owner.getIntent().getStringExtra("vita_profile");
        Map<String,?> values=null;
        // Missing or stale launch identity must never resolve to the currently active profile.
        if(profile!=null && profile.matches("default|[a-f0-9-]{36}")) try {
            var exact=new UserProfiles(owner).settingsForNoticeProfile(profile);
            if(exact!=null) values=exact.getAll();
        } catch(RuntimeException ignored) {}
        return new HostedMenuVisuals(owner,values);
    }
    private boolean dark(){return (owner.getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;}
    int color(int role){return accessibility.highContrast()?accessibility.color(role):theme.color(role,dark());}
    public int panel(){return color(BrandColors.PANEL);}
    public int surface(){return color(BrandColors.SURFACE);}
    public int text(){return color(BrandColors.TEXT);}
    public int muted(){return color(BrandColors.SUBTLE);}
    public int focus(){return color(BrandColors.HIGHLIGHT);}
    public float sp(int size){return accessibility.textSp(size);}
    float fontScale(){return accessibility.effectiveFontScale(owner.getResources().getConfiguration().fontScale);}
    private int dp(int value){return Math.max(1,Math.round(owner.getResources().getDisplayMetrics().density*value));}
    public void label(TextView view,int size,boolean secondary) {
        view.setTextSize(sp(size));
        view.setTextColor(secondary?muted():text());
        view.setIncludeFontPadding(false);

        view.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
    }
    public void warning(TextView view) {
        label(view,16,false);
        int fill=accessibility.highContrast()?panel():0xff423529;
        int ink=accessibility.highContrast()?text():0xffffe0ac;
        view.setBackground(shape(fill,fill,0));
        view.setTextColor(ink);
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(ReviewIcons.icon(owner,"warn",ink,22),null,null,null);
        view.setCompoundDrawablePadding(dp(12));
        view.setPadding(dp(16),dp(13),dp(16),dp(13));
        view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }
    public Button button(boolean primary) {
        Button result=new Button(owner);styleButton(result,primary);return result;
    }
    public void styleButton(Button button,boolean primary) {
        button.setAllCaps(false);button.setSingleLine(false);
        button.setMinHeight(dp(LauncherVisualStyle.TOUCH_MIN_DP));
        button.setTextSize(sp(17));
        button.setBackgroundTintList(null);
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},
                new int[]{muted(),primary?color(BrandColors.ON_PRIMARY):text()}));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setLetterSpacing(0);
        button.setIncludeFontPadding(false);
        button.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
        if(!primary){
            styleCell(button);
            button.setMinHeight(dp(53));
            return;
        }
        var state=new StateListDrawable();
        int normal=primary?color(BrandColors.PRIMARY):surface();
        int selected=primary?normal:color(BrandColors.ACTIVE);
        int outline=primary?color(BrandColors.ON_PRIMARY):focus();
        state.addState(new int[]{-android.R.attr.state_enabled},shape(panel(),color(BrandColors.OUTLINE),1));
        state.addState(new int[]{android.R.attr.state_focused},shape(selected,outline,accessibility.focusDp(3)));
        state.addState(new int[]{android.R.attr.state_pressed},shape(selected,outline,accessibility.focusDp(3)));
        state.addState(new int[]{android.R.attr.state_selected},shape(selected,outline,2));
        state.addState(new int[0],shape(normal,color(BrandColors.CONTROL_OUTLINE),1));
        button.setBackground(state);
        button.setPadding(dp(12),dp(8),dp(12),dp(8));
    }
    private GradientDrawable shape(int fill,int edge,int width) {
        var result=new GradientDrawable();result.setColor(fill);
        result.setCornerRadius(dp(11));
        if(width>0)result.setStroke(dp(width),edge);return result;
    }
    static String changeLabel(boolean changed,boolean rebuild,boolean restart,boolean actualLive) {
        if(!changed) return "";
        if(rebuild) return "Not saved · build review";
        if(actualLive) return "Live preview · not saved";
        return restart?"Not saved · restart required":"Not saved · apply on Save";
    }

    public int drawerColor(){
        return !accessibility.highContrast() && theme.equals(LibraryTheme.DEFAULT) ? 0xff0b1325 : panel();
    }
    private boolean compact(){
        var c=owner.getResources().getConfiguration();
        return c.screenHeightDp<450 || fontScale()>1.3f;
    }
    private boolean portrait(){
        var c=owner.getResources().getConfiguration();
        return c.screenHeightDp>c.screenWidthDp;
    }

    private TextView copy(String text,int size,int color,int weight) {
        var view=new TextView(owner);
        view.setText(text);
        view.setTextSize(sp(size));
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(Typeface.DEFAULT,weight,false));
        return view;
    }

    LinearLayout heading(String title,String game) {
        var row=new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int v=compact()?0:dp(8);
        row.setPadding(0,v,0,compact()?dp(4):dp(16));
        var block=new LinearLayout(owner);
        block.setOrientation(LinearLayout.VERTICAL);
        var name=copy(title,compact()?22:29,text(),800);
        name.setLetterSpacing(-.025f);
        name.setAccessibilityHeading(true);
        block.addView(name);
        if(game!=null&&!game.trim().isEmpty()){
            var subtitle=copy(game,compact()?14:16,muted(),600);
            subtitle.setPadding(0,dp(2),0,0);
            subtitle.setSingleLine(true);
            subtitle.setHorizontallyScrolling(false);
            subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            block.addView(subtitle);
        }
        row.addView(block,new LinearLayout.LayoutParams(0,-2,1));
        var logo=new android.widget.ImageView(owner);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        logo.setImageDrawable(ReviewIcons.icon(owner,"brand",focus(),32));
        logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        row.addView(logo,new LinearLayout.LayoutParams(dp(32),dp(32)));
        return row;
    }

    private void prompt(LinearLayout row,String key,String label){
        var disc=copy(key,14,text(),700);
        disc.setGravity(Gravity.CENTER);
        var ring=new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(dp(1),color(BrandColors.CONTROL_OUTLINE));
        disc.setBackground(ring);
        var slot=new LinearLayout.LayoutParams(dp(25),dp(25));
        slot.setMarginStart(dp(22));
        row.addView(disc,slot);
        var caption=copy(label,15,muted(),600);
        caption.setPadding(dp(7),0,0,0);
        row.addView(caption);
    }

    private static String iconName(int label) {
        if(label==R.string.quick_menu_resume)return "play";
        if(label==R.string.quick_menu_performance_overlay || label==R.string.quick_menu_performance_report)return "chart";
        if(label==R.string.quick_menu_restart)return "keep";
        if(label==R.string.quick_menu_exit)return "exit";
        if(label==R.string.quick_menu_back_settings)return "back";
        if(label==R.string.quick_menu_capture_frame || label==R.string.quick_menu_screenshot
                || label==R.string.quick_menu_clip || label==R.string.quick_menu_diagnostics)return "camera";
        if(label==R.string.quick_menu_session_logs)return "file";
        if(label==R.string.quick_menu_guest_frame_times)return "clock";
        if(label==R.string.quick_menu_manual_pause)return "pause";
        return "gear";
    }

    public record Drawer(LinearLayout root, Button[] actions, int padding) {}

    /** Content only. The host binds its own session actions and lifecycle. */
    public Drawer drawer(boolean diagnostics,boolean pauseAvailable,String game,int[] labels){
        int pad=dp(portrait()?17:compact()?10:25);
        var box=new LinearLayout(owner);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad,pad,pad,pad);
        String heading=owner.getString(diagnostics?R.string.quick_menu_diagnostics:R.string.quick_menu_title);
        box.setAccessibilityPaneTitle(heading);
        box.addView(heading(heading,game),new LinearLayout.LayoutParams(-1,-2));
        var menu=new LinearLayout(owner);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(6),dp(8),dp(6),dp(6));
        if(!pauseAvailable){
            var warning=new TextView(owner);
            warning.setText(R.string.menu_pause_unavailable);
            warning(warning);
            menu.addView(warning,new LinearLayout.LayoutParams(-1,-2));
        }
        if(diagnostics){
            var detail=copy("Game surface only for screenshots and silent clips. Review exports before choosing a destination.",14,muted(),500);
            detail.setPadding(dp(5),0,dp(5),dp(8));
            menu.addView(detail,new LinearLayout.LayoutParams(-1,-2));
        }
        // Keep touch targets at least 48dp. Give the last row room above the footer.
        boolean tight = compact() || portrait() || !pauseAvailable;
        int rowHeight = dp(tight ? 48 : 57);
        Button[] actions=new Button[labels.length];
        for(int i=0;i<labels.length;i++){
            var button=action(labels[i]);
            button.setMinHeight(rowHeight);
            button.setMinimumHeight(rowHeight);
            var slot=new LinearLayout.LayoutParams(-1,-2);
            slot.bottomMargin=dp(tight?4:8);
            menu.addView(button,slot);
            actions[i]=button;
        }
        var scroll=new android.widget.ScrollView(owner);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setScrollbarFadingEnabled(false);
        scroll.addView(menu,new android.widget.ScrollView.LayoutParams(-1,-2));
        box.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(!compact() && owner.getResources().getConfiguration().screenWidthDp>=320){
            var prompts=new LinearLayout(owner);
            prompts.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            prompts.setPadding(0,dp(8),dp(3),dp(8));
            prompts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            prompt(prompts,"B",owner.getString(R.string.back));
            prompt(prompts,"A",owner.getString(R.string.quick_select_action));
            box.addView(prompts,new LinearLayout.LayoutParams(-1,-2));
        }
        if(actions.length>0)markInitial(actions[0]);
        return new Drawer(box,actions,pad);
    }

    void markInitial(View target){
        target.setFocusedByDefault(true);
        target.setActivated(true);
        target.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            final android.view.ViewTreeObserver.OnGlobalFocusChangeListener moved = (old,next)->{
                if(next!=null && next!=target)target.setActivated(false);
            };
            public void onViewAttachedToWindow(View view){view.getViewTreeObserver().addOnGlobalFocusChangeListener(moved);}
            public void onViewDetachedFromWindow(View view){
                var tree=view.getViewTreeObserver();
                if(tree.isAlive())tree.removeOnGlobalFocusChangeListener(moved);
            }
        });
    }

    Button action(int label){
        var button=button(false);
        button.setText(label);
        button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablePadding(dp(13));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ReviewIcons.icon(owner,iconName(label),muted(),23),null,
                ReviewIcons.icon(owner,"right",muted(),17),null);
        if(label==R.string.quick_menu_exit || label==R.string.quick_menu_restart)
            button.setTextColor(risk());
        return button;
    }

    int risk(){
        if(accessibility.highContrast())return text();
        return android.graphics.Color.luminance(panel())>.4f?0xff952727:0xffffafac;
    }

    void styleTab(Button button) {
        var bg=new StateListDrawable();
        int normal=android.graphics.Color.TRANSPARENT;
        int chosen=color(BrandColors.ACCENT);
        bg.addState(new int[]{android.R.attr.state_focused},shape(chosen,focus(),accessibility.focusDp(3)));
        bg.addState(new int[]{android.R.attr.state_pressed},shape(chosen,focus(),accessibility.focusDp(3)));
        bg.addState(new int[]{android.R.attr.state_selected},shape(chosen,normal,0));
        bg.addState(new int[0],shape(normal,normal,0));
        button.setBackground(bg);
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{android.R.attr.state_selected},{}},
                new int[]{muted(),focus(),muted()}));
        button.setTextSize(sp(14));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(4),dp(5),dp(4),dp(5));
    }

    void styleCell(View view) {
        var states=new StateListDrawable();
        int edge=accessibility.highContrast()?color(BrandColors.CONTROL_OUTLINE):android.graphics.Color.TRANSPARENT;
        states.addState(new int[]{-android.R.attr.state_enabled},shape(panel(),edge,1));
        states.addState(new int[]{android.R.attr.state_focused},shape(color(BrandColors.ACTIVE),focus(),accessibility.focusDp(3)));
        states.addState(new int[]{android.R.attr.state_activated},shape(color(BrandColors.ACTIVE),focus(),accessibility.focusDp(3)));
        states.addState(new int[]{android.R.attr.state_pressed},shape(color(BrandColors.ACTIVE),focus(),accessibility.focusDp(3)));
        states.addState(new int[0],shape(surface(),edge,1));
        view.setBackground(states);
        view.setPadding(dp(16),dp(11),dp(16),dp(11));
        view.setMinimumHeight(dp(53));
    }

    /** The value stays flush to the other edge, wrapping below its label
     * only when a narrow pane or increased type would crowd the two. */
    final class Choice extends LinearLayout {
        private final TextView name, value;
        private final boolean toggle;
        Choice(String label,String selected,String change,boolean toggle) {
            super(owner);
            this.toggle=toggle;
            styleCell(this);
            setFocusable(true);
            setClickable(true);
            setGravity(Gravity.CENTER_VERTICAL);
            name=copy(label,17,text(),600);
            value=copy(selected+(change.isEmpty()?"":"\n"+change),16,focus(),600);
            value.setGravity(Gravity.END);
            if(toggle) {
                value.setCompoundDrawablePadding(dp(8));
                value.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,
                        switchGraphic("On".equals(selected)),null);
            }
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            setContentDescription(label+", "+value.getText());
            addView(name,new LayoutParams(0,-2,1));
            addView(value,new LayoutParams(-2,-2));
        }
        @Override public CharSequence getAccessibilityClassName(){return Button.class.getName();}
        @Override protected void onMeasure(int w,int h){
            int inner=MeasureSpec.getSize(w)-getPaddingLeft()-getPaddingRight();
            float measuredName=name.getPaint().measureText(name.getText().toString());
            float measuredValue=value.getPaint().measureText(value.getText().toString())+(toggle?dp(43):0);
            boolean stacked=value.getText().toString().contains("\n") || measuredValue+measuredName+dp(15)>inner;
            if(stacked!=(getOrientation()==VERTICAL)){
                setOrientation(stacked?VERTICAL:HORIZONTAL);
                name.setLayoutParams(stacked?new LayoutParams(-1,-2):new LayoutParams(0,-2,1));
                value.setGravity(stacked?Gravity.START:Gravity.END);
                value.setPadding(0,stacked?dp(4):0,0,0);
            }
            super.onMeasure(w,h);
        }
    }

    private android.graphics.drawable.Drawable switchGraphic(boolean checked) {
        var rail=new GradientDrawable();
        rail.setColor(checked?focus():color(BrandColors.CONTROL_OUTLINE));
        rail.setCornerRadius(dp(10));
        rail.setSize(dp(34),dp(20));
        var dot=new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(checked?color(BrandColors.ON_PRIMARY):panel());
        var result=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{rail,dot});
        result.setLayerInset(1,dp(checked?17:3),dp(3),dp(checked?3:17),dp(3));
        return result;
    }
}
