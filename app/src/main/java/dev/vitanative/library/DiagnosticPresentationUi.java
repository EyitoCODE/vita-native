package dev.vitanative.library;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ScrollView;
import android.widget.TextView;

/** Report presentation only. Strings stay exact, including the separate copy/export source. */
final class DiagnosticPresentationUi {
    private DiagnosticPresentationUi() {}
    static int dp(Activity a,int value){return Math.round(value*a.getResources().getDisplayMetrics().density);}
    static int color(Activity a,int semantic){return a instanceof LibraryActivity shell?shell.launcherColor(semantic):semantic;}
    static float textSp(Activity a,int size){return a instanceof LibraryActivity shell?shell.launcherAccessibility().textSp(size):size;}
    static LinearLayout body(Activity a){
        var view=new LinearLayout(a);view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(a,16),dp(a,6),dp(a,16),dp(a,12));return view;
    }
    static LinearLayout card(LinearLayout parent,String title){
        Activity a=(Activity)parent.getContext();
        var view=new LinearLayout(a);view.setOrientation(LinearLayout.VERTICAL);
        var bg=new GradientDrawable();
        bg.setColor(a instanceof LibraryActivity shell?shell.launcherPanelColor(BrandColors.PANEL):BrandColors.PANEL);
        bg.setCornerRadius(dp(a,LauncherVisualStyle.PANEL_RADIUS_DP));
        view.setBackground(bg);
        view.setPadding(dp(a,14),dp(a,10),dp(a,14),dp(a,12));
        var slot=new LinearLayout.LayoutParams(-1,-2);
        slot.topMargin=dp(a,6);slot.bottomMargin=dp(a,6);
        parent.addView(view,slot);
        label(view,title,18,BrandColors.TEXT,true,false);
        return view;
    }
    static TextView label(LinearLayout parent,String text,int size,int role,boolean heading,boolean selectable){
        Activity a=(Activity)parent.getContext();
        var view=new TextView(a);view.setText(text);
        view.setTextSize(textSp(a,size));view.setTextColor(color(a,role));
        view.setLineSpacing(0,1.08f);
        if(heading){view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));view.setAccessibilityHeading(true);}
        if(selectable)view.setTextIsSelectable(true);
        view.setPadding(0,dp(a,3),0,dp(a,3));
        parent.addView(view,new LinearLayout.LayoutParams(-1,-2));return view;
    }
    static EditText field(Activity a){
        if(a instanceof LibraryActivity shell)return shell.launcherField();
        EditText input=new EditText(a);input.setTextSize(textSp(a,16));input.setMinHeight(dp(a,48));return input;
    }
    static ScrollView scroll(LinearLayout body){
        var scroll=new ScrollView(body.getContext());scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));return scroll;
    }
    static ScrollView notice(Activity a,String title,String message){
        var body=body(a);var card=card(body,title);label(card,message,15,BrandColors.TEXT,false,false);return scroll(body);
    }
    static void listText(Activity a,TextView text){text.setTextSize(textSp(a,16));text.setTextColor(color(a,BrandColors.TEXT));
        text.setSingleLine(false);text.setEllipsize(null);text.setMinHeight(dp(a,53));
        text.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        text.setPadding(dp(a,16),dp(a,10),dp(a,16),dp(a,10));
        if(text instanceof CheckedTextView checked)
            checked.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(color(a,BrandColors.HIGHLIGHT)));
    }
    static ListAdapter choices(Activity a,String[] labels,boolean checked){
        return new ArrayAdapter<String>(a,checked?android.R.layout.simple_list_item_single_choice:android.R.layout.simple_list_item_1,labels){
            @Override public View getView(int position,View recycled,ViewGroup parent){
                View row=super.getView(position,recycled,parent);
                if(row instanceof TextView text){
                    // Adapter rows can be wrapped in a platform themed Context, so use owner explicitly.
                    text.setTextSize(textSp(a,16));text.setTextColor(color(a,BrandColors.TEXT));
                    text.setSingleLine(false);text.setEllipsize(null);text.setMinHeight(dp(a,53));
                    text.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);text.setPadding(dp(a,16),dp(a,10),dp(a,16),dp(a,10));
                    if(text instanceof CheckedTextView choice)choice.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(color(a,BrandColors.HIGHLIGHT)));
                }
                return row;
            }
        };
    }
}
