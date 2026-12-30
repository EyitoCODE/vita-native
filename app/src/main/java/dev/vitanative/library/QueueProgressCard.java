package dev.vitanative.library;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Presentation of a single live service snapshot. There is no local progress clock. */
final class QueueProgressCard extends LinearLayout {
    private final Activity owner;
    private final LibraryAccessibility accessibility;
    private final TextView position, title, edition, percent, stage, estimate, phase, detail;
    private final LinearLayout times;
    private final TextView[] clocks=new TextView[3];
    private final TextView fallback;
    private final ImageView image;
    private String imageId;
    private boolean missingArtwork;
    private final ProgressBar meter;
    private final boolean compact;
    private String previousTiming;

    QueueProgressCard(Activity owner,LibraryAccessibility accessibility) {
        super(owner);
        this.owner=owner;
        this.accessibility=accessibility;
        var cfg=getResources().getConfiguration();
        compact=cfg.screenWidthDp<850 || cfg.screenHeightDp<450 || accessibility.effectiveFontScale(cfg.fontScale)>1.15f;
        int pad=dp(compact?14:26), v=dp(compact?14:24);
        setOrientation(VERTICAL);
        setPadding(pad,v,pad,v);
        int fill=color(BrandColors.SURFACE);
        var card=rounded(fill==0xff16223a?0xff15243b:fill,20);
        card.setStroke(dp(1),color(BrandColors.OUTLINE));
        setBackground(card);
        var head=band();
        image=new ImageView(owner);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setBackground(rounded(color(BrandColors.PANEL),11));
        image.setClipToOutline(true);
        var box=new LayoutParams(dp(compact?48:65),dp(compact?60:81));
        box.setMarginEnd(dp(compact?9:17));
        head.addView(image,box);
        var names=new LinearLayout(owner);
        names.setOrientation(VERTICAL);
        head.addView(names,new LayoutParams(0,-2,1));
        position=label(15,BrandColors.SUBTLE,600);
        title=label(compact?19:26,BrandColors.TEXT,800);
        title.setLetterSpacing(-.02f);
        title.setAccessibilityHeading(true);
        title.setPadding(0,dp(3),0,dp(3));
        edition=label(compact?15:17,BrandColors.TEXT,600);
        names.addView(position);
        names.addView(title);
        names.addView(edition);
        percent=label(compact?28:44,BrandColors.HIGHLIGHT,800);
        percent.setLetterSpacing(-.025f);
        percent.setPadding(dp(6),0,0,0);
        head.addView(percent,new LayoutParams(-2,-2));
        meter=new ProgressBar(owner,null,android.R.attr.progressBarStyleHorizontal);
        meter.setMax(1000);
        meter.setContentDescription("Build progress");
        var track=rounded(fill==0xff16223a?0xff40506a:color(BrandColors.CONTROL_OUTLINE),10);
        var bar=new ClipDrawable(rounded(color(BrandColors.HIGHLIGHT),10),Gravity.START,ClipDrawable.HORIZONTAL);
        var layers=new LayerDrawable(new android.graphics.drawable.Drawable[]{track,bar});
        layers.setId(0,android.R.id.background);
        layers.setId(1,android.R.id.progress);
        meter.setProgressTintList(null);
        meter.setProgressDrawable(layers);
        meter.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(color(BrandColors.HIGHLIGHT)));
        var meterSlot=new LayoutParams(-1,dp(10));
        meterSlot.topMargin=dp(compact?12:25);
        meterSlot.bottomMargin=dp(12);
        addView(meter,meterSlot);
        var status=band();
        stage=label(16,BrandColors.HIGHLIGHT,800);
        estimate=label(16,BrandColors.SUBTLE,600);
        estimate.setGravity(Gravity.END);
        status.addView(stage,new LayoutParams(0,-2,1));
        status.addView(estimate,new LayoutParams(0,-2,1.3f));
        phase=label(23,BrandColors.TEXT,800);
        phase.setLetterSpacing(-.02f);
        phase.setPadding(0,dp(compact?12:23),0,dp(5));
        addView(phase,new LayoutParams(-1,-2));
        detail=label(17,BrandColors.TEXT,600);
        addView(detail,new LayoutParams(-1,-2));
        var line=new View(owner);
        line.setBackgroundColor(color(BrandColors.OUTLINE));
        var rule=new LayoutParams(-1,dp(1));
        rule.topMargin=dp(compact?12:24);
        rule.bottomMargin=dp(compact?10:17);
        addView(line,rule);
        times=band();
        times.setGravity(Gravity.TOP);
        if(cfg.screenWidthDp<340 || accessibility.effectiveFontScale(cfg.fontScale)>1.3f)
            times.setOrientation(VERTICAL);
        for(int i=0;i<3;i++) {
            var clock=label(compact?12:15,BrandColors.SUBTLE,600);
            clock.setFontFeatureSettings("tnum");
            var slot=times.getOrientation()==VERTICAL?new LayoutParams(-1,-2):new LayoutParams(0,-2,i==2?1.35f:1);
            times.addView(clock,slot);
            clocks[i]=clock;
        }
        fallback=label(15,BrandColors.SUBTLE,600);
        addView(fallback,new LayoutParams(-1,-2));
    }

    void bind(AndroidBuildService.QueueSnapshot snapshot,String eta,String time) {
        var job=snapshot.active();
        if(job==null){
            imageId=null;
            image.setImageDrawable(null);
            return;
        }
        if(missingArtwork || !job.id().equals(imageId)){
            var art=owner instanceof LibraryActivity library?library.queueArtwork(job.id()):null;
            if(art!=null || !job.id().equals(imageId)){
                image.setScaleType(art!=null && art.crop()?ImageView.ScaleType.CENTER_CROP:ImageView.ScaleType.FIT_CENTER);
                image.setImageDrawable(art==null?owner.getDrawable(R.drawable.vn_brand_logo):art.drawable());
            }
            // Recheck if artwork was still loading on the first pass.
            imageId=job.id();
            missingArtwork=art==null;
        }
        String[] prediction=eta.split(" · ",3);
        changed(position,"In progress   ·   1 of "+(1+snapshot.waiting().size()));
        changed(title,owner instanceof LibraryActivity library?library.queueDisplayName(job.id(),job.title())
                :AndroidBuildService.preparedDisplayName(job.id(),job.title()));
        changed(edition,job.kind()+" · "+job.id());
        boolean known=snapshot.progress()>=0 && snapshot.progress()<=1000;
        meter.setIndeterminate(!known);
        if(known)meter.setProgress(snapshot.progress());
        changed(percent,known?BuildQueueLayout.progressText(snapshot.progress()):"—");
        percent.setContentDescription(BuildQueueLayout.progressText(snapshot.progress()));
        String remaining=prediction.length==3?prediction[2]:prediction.length==1?eta:"";
        changed(estimate,remaining.isEmpty()?"":Character.toUpperCase(remaining.charAt(0))+remaining.substring(1));
        var message=BuildFeedback.screenStatus(job.detail(),true);
        int cut=message.headline().startsWith("Step ")?message.headline().indexOf(" - "):-1;
        changed(stage,cut<0?"":message.headline().substring(0,cut));
        changed(phase,cut<0?message.headline():message.headline().substring(cut+3));
        changed(detail,message.detail());
        detail.setVisibility(message.detail().isEmpty()?GONE:VISIBLE);
        if(!time.equals(previousTiming)){
            previousTiming=time;
            showClocks(time);
        }
    }

    private void showClocks(String time){
        // Keep the localized service text verbatim when it is not three timed fields.
        // The first update may still be pending, and no zero time is inferred.
        String[] parts=time.split(" · |\n",3);
        boolean separated=parts.length==3;
        for(int i=0;i<parts.length && separated;i++){
            int split=0;
            while(split<parts[i].length() && !Character.isDigit(parts[i].charAt(split)))split++;
            if(split==0 || split==parts[i].length()){separated=false;break;}
            String heading=parts[i].substring(0,split).trim().replaceFirst(":$","");
            String value=parts[i].substring(split);
            var styled=new android.text.SpannableString(heading+"\n"+value);
            int start=heading.length()+1;
            styled.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),start,styled.length(),0);
            styled.setSpan(new android.text.style.ForegroundColorSpan(color(BrandColors.TEXT)),start,styled.length(),0);
            styled.setSpan(new android.text.style.RelativeSizeSpan(compact?1.3f:1.2f),start,styled.length(),0);
            clocks[i].setText(styled);
        }
        times.setVisibility(separated?VISIBLE:GONE);
        fallback.setVisibility(separated?GONE:VISIBLE);
        if(!separated)changed(fallback,time);
    }

    private LinearLayout band(){
        var row=new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row,new LayoutParams(-1,-2));
        return row;
    }
    private TextView label(int size,int ink,int weight){
        var view=new TextView(owner);
        view.setTextSize(accessibility.textSp(size));
        view.setTextColor(color(ink));
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(Typeface.DEFAULT,weight,false));
        return view;
    }
    private GradientDrawable rounded(int fill,int radius){
        var shape=new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private void changed(TextView view,String text){if(!text.contentEquals(view.getText()))view.setText(text);}
    private int color(int role){return owner instanceof LibraryActivity library?library.launcherColor(role):LibraryTheme.DEFAULT.color(role,true);}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
}
