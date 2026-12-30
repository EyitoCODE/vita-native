package dev.vitanative.library;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import static dev.vitanative.library.BrandColors.*;

/** Presentation for the three existing package selection, license and review stages. */
final class PackageSteps {
    private PackageSteps() {}
    private static int dp(Activity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private static LinearLayout column(Activity a){
        LinearLayout v=new LinearLayout(a);v.setOrientation(LinearLayout.VERTICAL);return v;
    }
    static void choose(Activity a,Runnable open,Runnable cancel){
        LinearLayout fields=column(a);
        line(a,fields,"Choose one complete local base-game .pkg file.",false);
        line(a,fields,"Up to 8 GiB. Updates and DLC use a separate flow.",true);
        new ReviewSheet.Builder(a).packageStep(1).setTitle("Choose a PKG").setView(fields)
                .setPositiveButton("Choose PKG",(d,i)->open.run())
                .setNegativeButton(android.R.string.cancel,(d,i)->cancel.run())
                .setOnCancelListener(d->cancel.run()).show();
    }
    static ReviewSheet reading(Activity a,Runnable cancel){
        LinearLayout fields=column(a);
        line(a,fields,"Detecting the game and revision from the package.",false);
        var progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        if(a instanceof LibraryActivity host)progress.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(host.launcherColor(HIGHLIGHT)));
        fields.addView(progress,-1,dp(a,12));
        return new ReviewSheet.Builder(a).packageStep(1).setTitle("Reading Vita PKG").setView(fields)
                .setCancelable(false).setNegativeButton(android.R.string.cancel,(d,i)->cancel.run()).show();
    }
    static void license(Activity a,String identity,Runnable open,Runnable cancel){
        LinearLayout fields=column(a);
        if(a instanceof LibraryActivity host){
            var game=CatalogUi.text(host,identity,16,SUBTLE,600);
            game.setPadding(dp(a,4),0,dp(a,4),dp(a,9));
            fields.addView(game,-1,-2);
        }else AddGameReviewUi.heading(a,fields,identity);
        line(a,fields,"Choose this game’s matching .rif or work.bin license. The original files stay unchanged.",false);
        new ReviewSheet.Builder(a).packageStep(2).setTitle("Select matching license").setView(fields)
                .setPositiveButton("Choose license",(d,i)->open.run())
                .setNegativeButton(android.R.string.cancel,(d,i)->cancel.run())
                .setOnCancelListener(d->cancel.run()).show();
    }
    static void licenseMismatch(Activity a,String identity,String selectedFile,String detail,Runnable choose,Runnable cancel){
        LinearLayout fields=column(a);
        line(a,fields,"Package: "+identity,false);
        line(a,fields,"Selected file: "+selectedFile,false);
        line(a,fields,detail,true);
        new ReviewSheet.Builder(a).packageStep(2).setTitle("Review matching license").setView(fields)
                .setPositiveButton("Choose another license",(d,i)->choose.run())
                .setNegativeButton("Cancel",(d,i)->cancel.run())
                .setOnCancelListener(d->cancel.run()).show();
    }
    private static void line(Activity a,LinearLayout parent,String value,boolean warning){
        if(!(a instanceof LibraryActivity host)){AddGameReviewUi.note(a,parent,value);return;}
        var label=CatalogUi.text(host,value,warning?15:17,TEXT,warning?450:600);
        label.setPadding(dp(a,13),dp(a,12),dp(a,13),dp(a,12));
        label.setMinimumHeight(dp(a,43));label.setGravity(Gravity.CENTER_VERTICAL);
        boolean amber=warning && host.launcherColor(BACKGROUND)==0xff080f1e;
        label.setBackground(CatalogUi.shape(host,amber?0xff423529:host.launcherColor(SURFACE),11));
        if(warning){
            if(amber)label.setTextColor(0xffffe0ac);
            label.setCompoundDrawablesRelative(ReviewIcons.icon(a,"warn",amber?0xffffbf62:host.launcherColor(HIGHLIGHT),23),null,null,null);
            label.setCompoundDrawablePadding(dp(a,12));
        }
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(a,8);parent.addView(label,slot);
    }
    static View surface(LibraryActivity a,int step,CharSequence title,View body,Runnable back,View actions){
        var cfg=a.getResources().getConfiguration();
        boolean narrow=cfg.screenWidthDp<650 || a.largeLauncherText();
        boolean compact=cfg.screenHeightDp<450;
        var root=column(a);root.setBackground(CatalogUi.backdrop(a));
        var header=new LinearLayout(a);header.setGravity(Gravity.CENTER_VERTICAL);
        int edge=dp(a,narrow?6:16);
        header.setPadding(edge,dp(a,compact?5:14),edge,dp(a,compact?5:14));
        var arrow=new ImageButton(a);arrow.setBackground(CatalogUi.states(a,0,12,false));
        arrow.setImageDrawable(ReviewIcons.icon(a,"back",a.launcherColor(TEXT),23));
        arrow.setContentDescription(a.getString(android.R.string.cancel));
        if(back==null)arrow.setVisibility(View.INVISIBLE);else arrow.setOnClickListener(v->back.run());
        header.addView(arrow,dp(a,48),dp(a,48));
        var headings=column(a);
        headings.addView(CatalogUi.text(a,a.getString(R.string.catalog_add_title),14,HIGHLIGHT,600));
        var heading=CatalogUi.text(a,"Install Vita PKG",compact?22:29,TEXT,750);
        heading.setAccessibilityHeading(true);headings.addView(heading);
        header.addView(headings,new LinearLayout.LayoutParams(0,-2,1));root.addView(header,-1,-2);
        var steps=new LinearLayout(a);steps.setGravity(Gravity.CENTER);
        String[] names={"Package","License","Review"};
        for(int i=1;i<=3;i++){
            int color=i<=step?HIGHLIGHT:SUBTLE;
            var number=CatalogUi.text(a,i<step?"✓":Integer.toString(i),14,i<=step?ON_PRIMARY:TEXT,700);
            var circle=CatalogUi.shape(a,i<=step?a.launcherColor(PRIMARY):0,14);
            if(i>step)circle.setStroke(dp(a,1),a.launcherColor(CONTROL_OUTLINE));
            number.setBackground(circle);number.setGravity(Gravity.CENTER);
            steps.addView(number,dp(a,24),dp(a,24));
            var name=CatalogUi.text(a,names[i-1],narrow?13:16,color,600);
            name.setPadding(dp(a,7),0,dp(a,i==3?0:narrow?11:24),0);steps.addView(name);
        }
        var flow=column(a);flow.addView(steps,-1,-2);
        LinearLayout card=new LinearLayout(a);
        card.setOrientation(narrow?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        card.setBackground(CatalogUi.shape(a,a.launcherPanelColor(PANEL),19));
        int pad=dp(a,narrow?16:compact?14:26);
        card.setPadding(pad,pad,pad,dp(a,compact?10:18));
        var intro=column(a);
        var symbol=new ImageView(a);
        symbol.setImageDrawable(ReviewIcons.icon(a,step==1?"box":step==2?"key":"list",a.launcherColor(HIGHLIGHT),28));
        symbol.setBackground(CatalogUi.shape(a,a.launcherColor(ACCENT),15));
        int p=dp(a,11);symbol.setPadding(p,p,p,p);
        intro.addView(symbol,dp(a,54),dp(a,54));
        var label=CatalogUi.text(a,title.toString(),compact?22:28,TEXT,750);
        label.setPadding(0,dp(a,13),dp(a,16),dp(a,9));label.setAccessibilityHeading(true);
        intro.addView(label,-1,-2);
        card.addView(intro,narrow?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,31f));
        if(body instanceof ScrollView scroll&&scroll.getChildCount()==1){
            body=scroll.getChildAt(0);scroll.removeView(body);body.setPadding(0,0,0,0);
        }
        card.addView(body,narrow?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,69f));
        int margin=dp(a,narrow?16:cfg.screenWidthDp>1050?70:35);
        var params=new LinearLayout.LayoutParams(-1,-2);params.setMargins(margin,dp(a,compact?10:21),margin,dp(a,12));
        flow.addView(card,params);
        ScrollView scroll=new ScrollView(a);scroll.addView(flow,-1,-2);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1f));
        var divider=new View(a);divider.setBackgroundColor(a.launcherColor(OUTLINE));root.addView(divider,-1,dp(a,1));
        actions.setBackgroundColor(a.launcherColor(BACKGROUND));root.addView(actions,-1,-2);
        root.setAccessibilityPaneTitle(title);
        return root;
    }
}
