package dev.vitanative.library;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

/** Android-hosted menu surface, independent of rendering and guest settings. */
public record QuickMenuAppearance(int side, int width, int opacity, int blur) {
    public static final String SIDE="menu_side", WIDTH="menu_width", OPACITY="menu_opacity", BLUR="menu_blur";

    public static String[] keys(){return new String[]{SIDE,WIDTH,OPACITY,BLUR};}
    public static int defaultChoice(String key){
        return switch(key){case SIDE,BLUR->1;case WIDTH,OPACITY->2;default->0;};
    }
    public static int normalize(String key,int value){
        int max=switch(key){case SIDE,BLUR->2;case WIDTH,OPACITY->3;default->0;};
        return value>=1&&value<=max?value:defaultChoice(key);
    }
    public static QuickMenuAppearance read(Activity a){
        Intent i=a.getIntent();
        return new QuickMenuAppearance(value(i,SIDE),value(i,WIDTH),value(i,OPACITY),value(i,BLUR));
    }
    private static int value(Intent i,String key){return normalize(key,i.getIntExtra("vita_"+key,0));}
    private static int dp(Activity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}

    public int panelWidth(Activity a){
        int available=Math.max(1,a.getWindowManager().getCurrentWindowMetrics().getBounds().width());
        int height=a.getWindowManager().getCurrentWindowMetrics().getBounds().height();
        boolean compact=available<dp(a,600);
        // Standard uses the review proportions. Explicit compact/wide choices
        // continue to use their original size and screen-side behaviour.
        if(width==2){
            if(height>available)return available;
            float fraction=height<dp(a,450)?.61f:.45f;
            return Math.min(available,Math.min(dp(a,592),Math.max(dp(a,384),Math.round(available*fraction))));
        }
        float fraction=switch(width){case 1->compact?.72f:.38f;case 3->compact?.92f:.72f;default->compact?.83f:.54f;};
        int cap=dp(a,width==1?320:width==3?680:480);
        int max=Math.max(1,Math.round(available*.92f));
        return Math.max(1,Math.min(max,Math.min(cap,Math.max(dp(a,240),Math.round(available*fraction)))));
    }

    // The in-game Settings drawer has a separate width policy; every other
    // quick menu surface keeps its original width preference.
    int settingsPanelWidth(Activity a) {
        int available = Math.max(1, a.getWindowManager().getCurrentWindowMetrics().getBounds().width());
        float density = a.getResources().getDisplayMetrics().density;
        int availableDp = Math.max(1, (int)(available / density));
        int ordinary = panelWidth(a);
        if (availableDp < 520) return ordinary;
        // Standard follows the approved settings/game split. Explicit wide
        // retains the larger two-column navigation option.
        if(width==2 && a.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            return Math.min(available,Math.max(dp(a,Math.min(availableDp,480)),Math.round(available*.56f)));
        int planned = GameSettingsPanePolicy.panelWidthDp(availableDp, Math.round(ordinary / density), width);
        return Math.max(1, Math.min(available, Math.round(planned * density)));
    }

    private int panelColor(int color){
        int alpha=opacity==1?166:opacity==3?255:217;
        return (color&0x00ffffff)|(alpha<<24);
    }

    /** Insets are local to the dialog window, not whole-screen padding.
     * Keep text/buttons opaque; only the panel background is translucent. */
    public void configure(Activity a,Window window,View panel,int color,int horizontalPad,int verticalPad){
        var surface=new android.graphics.drawable.GradientDrawable();
        surface.setColor(panelColor(color));
        panel.setBackground(surface);
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(Gravity.TOP | (side==2?Gravity.RIGHT:Gravity.LEFT));
        window.setWindowAnimations(side==2?R.style.VitaDrawerAnimation:R.style.VitaDrawerAnimationLeft);
        window.setDecorFitsSystemWindows(false);
        var attrs=window.getAttributes();
        attrs.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        window.setAttributes(attrs);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.28f);
        // Android controls whether cross-window blur is supported/active.
        // No screenshot, pixel readback, or forced system setting as fallback.
        if(Build.VERSION.SDK_INT>=31) {
            if(blur==2){
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                attrs=window.getAttributes();
                attrs.setBlurBehindRadius(dp(a,14));
                window.setAttributes(attrs);
            } else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
        }
        panel.setOnApplyWindowInsetsListener((view,insets)->{
            var safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            view.setPadding(horizontalPad+safe.left,verticalPad+safe.top,
                    horizontalPad+safe.right,verticalPad+safe.bottom);
            return insets;
        });
        resize(a,window,panel);
    }

    public void resize(Activity a,Window window,View panel){
        fit(a,window,panel,panelWidth(a));
    }

    void resizeSettings(Activity a, Window window, View panel) {
        fit(a,window,panel,settingsPanelWidth(a));
    }

    private void fit(Activity a,Window window,View panel,int targetWidth){
        var bounds=a.getWindowManager().getCurrentWindowMetrics().getBounds();
        boolean sheet=width==2 && bounds.height()>bounds.width();
        window.setGravity(sheet?Gravity.BOTTOM:Gravity.TOP|(side==2?Gravity.RIGHT:Gravity.LEFT));
        window.setLayout(sheet?bounds.width():targetWidth,sheet?Math.round(bounds.height()*.86f):WindowManager.LayoutParams.MATCH_PARENT);
        if(panel.getBackground() instanceof android.graphics.drawable.GradientDrawable shape){
            float radius=sheet?dp(a,23):0;
            shape.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0});
            panel.setClipToOutline(sheet);
        }
        panel.requestApplyInsets();
    }
}
