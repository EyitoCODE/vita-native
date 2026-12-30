package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.WeakHashMap;

/** A live, read-only view of the same queue the build service owns. */
final class BuildQueueDialog {
    // The library and notification taps can reach the same activity while its dialog is already open.
    private static final WeakHashMap<Activity, WeakReference<BuildQueueDialog>> visible = new WeakHashMap<>();
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LibraryAccessibility accessibility;
    private final TextView name, scope, restriction, noMatch;
    private final QueueProgressCard progress;
    private final Button pause, cancel, blankScreen, minimise;
    private final LinearLayout panes, primary, secondary, idle, waiting, recent, actionCard;
    private final EditText search;
    private String activeToken;
    private boolean showProgress, initial=true, recovery;
    final android.app.Dialog dialog;
    private List<AndroidBuildService.QueueRow> shownWaiting, shownRecent;
    private String activeId = "";

    static void show(Activity activity, Runnable onDismiss) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        var prior = visible.get(activity);
        var existing = prior == null ? null : prior.get();
        if (existing != null && existing.dialog.isShowing()) return;
        var next = new BuildQueueDialog(activity, onDismiss);
        visible.put(activity, new WeakReference<>(next));
        next.open();
    }

    BuildQueueDialog(Activity activity, Runnable onDismiss) {
        this.activity=activity;
        accessibility=activity instanceof LibraryActivity library?library.launcherAccessibility():LibraryAccessibility.DEFAULT;
        dialog=new android.app.Dialog(activity,R.style.VitaNativeDialog);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        var cfg=activity.getResources().getConfiguration();
        int inset=dp(cfg.screenWidthDp<650?13:cfg.screenHeightDp<450?20:30);
        var root=new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setAccessibilityPaneTitle("Build Queue");
        int background=color(BrandColors.BACKGROUND);
        if(background==0xff080f1e){
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                    new int[]{0xff102430,background,0xff14192f}));
        } else root.setBackgroundColor(background);
        var header=new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int vertical=dp(cfg.screenHeightDp<450?4:18);
        header.setPadding(Math.max(0,inset-dp(8)),vertical,Math.max(0,inset-dp(8)),vertical);
        root.addView(header,new LinearLayout.LayoutParams(-1,-2));
        var back=headerButton(header,"back",activity.getString(R.string.back));
        back.setOnClickListener(v->dialog.dismiss());
        var titles=new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        header.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        scope=text(titles);
        scope.setText("Vita Native");
        scope.setTextColor(color(BrandColors.HIGHLIGHT));
        scope.setTextSize(accessibility.textSp(14));
        scope.setPadding(0,0,0,dp(4));
        name=text(titles);
        name.setTextSize(accessibility.textSp(cfg.screenHeightDp<450?23:29));
        name.setTypeface(Typeface.create(Typeface.DEFAULT,800,false));
        name.setLetterSpacing(-.025f);
        name.setAccessibilityHeading(true);
        name.setPadding(0,0,0,0);
        var find=headerButton(header,"search","Search queued builds");
        search=new EditText(activity);
        search.setHint("Search queued builds");
        search.setTextColor(color(BrandColors.TEXT));
        search.setHintTextColor(color(BrandColors.SUBTLE));
        search.setSingleLine(true);
        search.setVisibility(View.GONE);
        search.setPadding(inset,dp(10),inset,dp(10));
        root.addView(search,new LinearLayout.LayoutParams(-1,-2));
        find.setOnClickListener(v->{
            if(search.getVisibility()==View.VISIBLE) {
                search.setText("");
                search.setVisibility(View.GONE);
                find.requestFocus();
            } else {
                search.setVisibility(View.VISIBLE);
                search.requestFocusFromTouch();
            }
        });
        var scroll=new ScrollView(activity);
        scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        var page=new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(inset,dp(10),inset,dp(10));
        scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        panes=section(page);
        primary=section(panes);
        secondary=section(panes);
        panes.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->arrange(r-l));
        progress=new QueueProgressCard(activity,accessibility);
        primary.addView(progress,new LinearLayout.LayoutParams(-1,-2));
        idle=section(primary);
        heading(idle,"In progress");
        message(idle,"No build in progress.");
        actionCard=section(secondary);
        pause = button(actionCard, "Pause build", () -> {
            if (AndroidBuildService.storagePaused(activeId)) {
                AndroidBuildService.reviewStorage(activity, activeId, activeToken);
            } else if (!BuildProgressEstimate.matches(activeToken, AndroidBuildService.currentToken())
                    || !AndroidBuildService.togglePause(activeId))
                android.widget.Toast.makeText(activity, "This build can't pause right now.", android.widget.Toast.LENGTH_SHORT).show();
            render();
        });
        blankScreen = button(actionCard, activity.getString(R.string.build_blank_screen),
                () -> BuildBlankScreenActivity.open(activity, null));
        blankScreen.setVisibility(View.GONE);
        cancel = button(actionCard, "Cancel active build", () -> confirmCancel(activity, activeToken));
        decorate(pause,"queue",false);
        decorate(blankScreen,"monitor",false);
        decorate(cancel,"queue",true);
        var queuedCard=section(secondary);
        heading(queuedCard, "Queued");
        restriction = text(queuedCard);
        waiting = new LinearLayout(activity); waiting.setOrientation(LinearLayout.VERTICAL); queuedCard.addView(waiting);
        noMatch=text(queuedCard);
        noMatch.setText("No queued builds match.");
        noMatch.setVisibility(View.GONE);
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
            @Override public void afterTextChanged(android.text.Editable s){filter();}
        });
        recent=section(page);
        try {
            var pending = AndroidBuildService.pendingReviews(activity);
            if (!pending.isEmpty()) {
                recovery=true;
                heading(page, "Restored for review");
                var summary = new StringBuilder("Confirm each build to queue it again.");
                for (var entry : pending) summary.append("\n").append(entry.title())
                        .append(entry.revision() == null ? "" : " · " + entry.revision())
                        .append(entry.stage() == BuildQueueRecovery.Stage.ACTIVE ? " · interrupted" : " · waiting");
                text(page).setText(summary);
            }
        } catch (java.io.IOException | RuntimeException unavailable) {
            recovery=true;
            text(page).setText("Build recovery history is unavailable.");
        }
        if(recovery)button(page,"Review interrupted builds",this::reviewInterrupted);
        var footer=new LinearLayout(activity);
        footer.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        footer.setPadding(inset,dp(4),inset,dp(10));
        root.addView(footer,new LinearLayout.LayoutParams(-1,-2));
        minimise=button(footer,"Minimise",dialog::dismiss);
        minimise.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        dialog.setContentView(root);
        if(dialog.getWindow()!=null){
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(d -> {
            main.removeCallbacks(tick);
            var shown = visible.get(activity);
            if (shown != null && shown.get() == this) visible.remove(activity);
            if (!activity.isFinishing() && !activity.isDestroyed()) onDismiss.run();
        });
    }

    static void confirmCancel(Activity activity, String token) {
        if (!AndroidBuildService.mayCancel(token)) return;
        var job = AndroidBuildService.queueSnapshot(activity).active();
        if (job == null) return;
        new ReviewSheet.Builder(activity).setTitle("Cancel " + job.title() + "?")
                .setMessage("This discards temporary work. Pause to keep it. The next queued build can then start.")
                .setNegativeButton("Keep building", null)
                .setPositiveButton("Cancel build", (d, w) -> {
                    AndroidBuildService.requestCancel(job.id(), token);
                }).show();
    }

    private void reviewInterrupted() {
        dialog.dismiss();
        AndroidBuildService.showInterrupted(activity);
    }

    private void open() {
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, -1);
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!dialog.isShowing()) return;
            // The Activity owns dismissal during teardown. A second dismissal
            // can race Android's window removal and crash the library.
            if (activity.isFinishing() || activity.isDestroyed()) return;
            render();
            main.postDelayed(this, 500);
        }
    };

    private void render() {
        var snapshot=AndroidBuildService.queueSnapshot(activity);
        var job=snapshot.active();
        String id=job==null?"":job.id();
        activeToken=AndroidBuildService.currentToken();
        render(snapshot,job==null?"":AndroidBuildService.estimate(),
                job==null?"":AndroidBuildService.progressTiming(activity,android.os.SystemClock.elapsedRealtime()),
                job!=null && AndroidBuildService.pauseRequested(id),
                job!=null && AndroidBuildService.storagePaused(id),
                job!=null && AndroidBuildService.canPause(id),
                job!=null && AndroidBuildService.mayCancel(activeToken));
    }

    void render(AndroidBuildService.QueueSnapshot snapshot,String estimate,String timing,
                boolean paused,boolean storagePaused,boolean canPause,boolean canCancel) {
        var job=snapshot.active();
        activeId=job==null?"":job.id();
        boolean busy=job!=null;
        if(initial || busy!=showProgress){
            showProgress=busy;
            progress.setVisibility(busy?View.VISIBLE:View.GONE);
            idle.setVisibility(busy?View.GONE:View.VISIBLE);
            actionCard.setVisibility(busy?View.VISIBLE:View.GONE);
            scope.setVisibility(busy?View.VISIBLE:View.GONE);
            arrange(panes.getWidth());
            styleMinimise(busy);
        }
        changed(name,busy?"Build Queue":recovery?"Restored for review":
                snapshot.waiting().isEmpty()?"Build Queue · idle":"Build Queue");
        progress.bind(snapshot,estimate,timing);
        pause.setVisibility(busy?View.VISIBLE:View.GONE);
        blankScreen.setVisibility(busy?View.VISIBLE:View.GONE);
        pause.setEnabled(canPause);
        changed(pause,storagePaused?"Review space and retry":paused?"Resume build":"Pause build");
        cancel.setVisibility(busy?View.VISIBLE:View.GONE);
        cancel.setEnabled(canCancel);
        recent.setVisibility(busy && snapshot.recent().isEmpty()?View.GONE:View.VISIBLE);
        if(initial){
            initial=false;
            (canPause?pause:minimise).requestFocusFromTouch();
        }
        String reason = snapshot.waitingReason();
        restriction.setVisibility(reason == null ? View.GONE : View.VISIBLE);
        changed(restriction, reason == null ? "" : reason);
        if (!snapshot.waiting().equals(shownWaiting)) {
            shownWaiting = snapshot.waiting();
            waiting.removeAllViews();
            if (shownWaiting.isEmpty()) message(waiting,"No waiting builds.");
            for (int i = 0; i < shownWaiting.size(); i++) {
                var queued = shownWaiting.get(i);
                String displayName=queueName(queued);
                String heading=(i+1)+". "+displayName;
                String caption=queued.kind()+" · Waiting";
                var label=new android.text.SpannableString(heading+"\n"+caption);
                label.setSpan(new android.text.style.ForegroundColorSpan(color(BrandColors.SUBTLE)),heading.length()+1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                label.setSpan(new android.text.style.RelativeSizeSpan(.86f),heading.length()+1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                var item=button(waiting,displayName,()->manage(queued));item.setText(label);
                item.setContentDescription((i+1)+". "+displayName+" · "+queued.id()+" · "+queued.kind()+" · Waiting");
                item.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,
                        ReviewIcons.icon(activity,"right",color(BrandColors.HIGHLIGHT),18),null);
            }
            filter();
        }
        if (!snapshot.recent().equals(shownRecent)) {
            shownRecent = snapshot.recent();
            recent.removeAllViews();
            heading(recent,"Latest result");
            if (shownRecent.isEmpty()) message(recent,"No recent results.");
            for (var result : shownRecent) {
                var history = result.history();
                String title = queueName(result);
                if (history != null && !title.equals(history.id()) && !title.endsWith(" " + history.id())) {
                    title += " (" + history.id() + ")";
                }
                var recentText = text(recent);
                recentText.setText(title + " · " + result.kind() + "\n" + result.detail());
                if (result.history() != null && result.history().status() == BuildQueueHistory.Status.FAILED) {
                    var failure = result.history();
                    var prefs = activity.getSharedPreferences("build_queue_recent", Activity.MODE_PRIVATE);
                    boolean matched = failure.correlated(prefs.getString("log_attempt", null));
                    String summary = matched ? prefs.getString("failure_detail", "") : "";
                    // The worker writes only fixed BuildFeedback text for this attempt token.
                    if (!summary.isEmpty()) recentText.setText(title + " · " + result.kind() + "\n" + summary);
                    String diagnostic = matched ? prefs.getString("compiler_diagnostic", "") : "";
                    if (!diagnostic.isEmpty()) recentText.append("\n\nBuild tool diagnostic:\n" + diagnostic);
                    String log = matched ? prefs.getString("phase_log", "") : "";
                    if (!diagnostic.isEmpty()) log += "\n\nBuild tool diagnostic:\n" + diagnostic;
                    String revision = matched ? prefs.getString("failed_revision", "") : "";
                    if (activity instanceof LibraryActivity library) {
                        BuildFeedback.Fix fix = BuildFeedback.fix(failure.cause());
                        if (fix != BuildFeedback.Fix.NONE) button(recent,
                                fix == BuildFeedback.Fix.STORAGE ? "Review storage" : "Review linked folders", () -> {
                            var latest = AndroidBuildService.queueSnapshot(activity).recent();
                            if (latest.isEmpty() || !failure.equals(latest.get(0).history())) { render(); return; }
                            dialog.dismiss();
                            library.reviewBuildFailureFix(fix);
                        });
                        button(recent, BuildFeedback.retryLabel(failure.kind(), failure.cause()), () -> {
                            var latest = AndroidBuildService.queueSnapshot(activity).recent();
                            if (latest.isEmpty() || !failure.equals(latest.get(0).history())) { render(); return; }
                            dialog.dismiss();
                            library.reviewFailedBuild(failure, revision);
                        });
                    }
                    var expand = button(recent, "Show build diagnostics", () -> {});
                    var output = text(recent);
                    output.setText(failure.diagnosticLog(log));
                    output.setVisibility(View.GONE);
                    expand.setOnClickListener(v -> {
                        boolean open = output.getVisibility() != View.VISIBLE;
                        output.setVisibility(open ? View.VISIBLE : View.GONE);
                        expand.setText(open ? "Hide build diagnostics" : "Show build diagnostics");
                    });
                    var copy = button(recent, activity.getString(R.string.build_copy_failure_report),
                            () -> copyFailure(result.history()));
                    copy.setContentDescription(activity.getString(R.string.build_copy_failure_report_for,
                            result.title(), result.kind()));
                }
            }
        }
    }

    private void copyFailure(BuildQueueHistory.Entry failure) {
        String version = null;
        try {
            version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { /* Still copy the safe report. */ }
        var clipboard = activity.getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        String report = failure.failureReport(version);
        if (report.isEmpty()) return;
        var prefs = activity.getSharedPreferences("build_queue_recent", Activity.MODE_PRIVATE);
        if (failure.correlated(prefs.getString("log_attempt", null))) {
            String summary = prefs.getString("failure_detail", "");
            if (!summary.isEmpty() && !summary.equals(failure.detail())) report += "\nReviewed failure details:\n" + summary;
            String diagnostic = prefs.getString("compiler_diagnostic", "");
            if (!diagnostic.isEmpty()) report += "\nBuild tool diagnostic:\n" + diagnostic;
        }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Vita Native build failure", report));
        if (android.os.Build.VERSION.SDK_INT < 33)
            android.widget.Toast.makeText(activity, R.string.build_failure_report_copied,
                    android.widget.Toast.LENGTH_SHORT).show();
    }

    private String queueName(AndroidBuildService.QueueRow job) {
        return activity instanceof LibraryActivity library?library.queueDisplayName(job.id(),job.title())
                :AndroidBuildService.preparedDisplayName(job.id(),job.title());
    }

    private void manage(AndroidBuildService.QueueRow job) {
        String name=queueName(job);
        new ReviewSheet.Builder(activity).setTitle(name)
                .setItems(new String[]{"Build next", "Move to end", "Remove from queue"}, (d, action) -> {
                    // The selected row might have started while this menu was open.
                    if (!AndroidBuildService.queued(job.id())) return;
                    if (action == 2) {
                        new ReviewSheet.Builder(activity).setTitle("Remove " + name + " from the queue?")
                                .setMessage("Remove only this waiting job. Original files and existing builds stay in place.")
                                .setNegativeButton("Keep queued", null)
                                .setPositiveButton("Remove", (confirm, which) -> {
                                    AndroidBuildService.requestCancel(job.id(), job.waitingHandle());
                                    render();
                                }).show();
                    }
                    else AndroidBuildService.moveWaiting(job, action == 0);
                    render();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void arrange(int width) {
        float font=accessibility.effectiveFontScale(activity.getResources().getConfiguration().fontScale);
        boolean split=showProgress && BuildQueueLayout.split(
                Math.round(width/activity.getResources().getDisplayMetrics().density),font);
        if ((panes.getOrientation()==LinearLayout.HORIZONTAL)==split)return;
        panes.setOrientation(split?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        var wide=new LinearLayout.LayoutParams(split?0:-1,-2,split?1.75f:0f);
        wide.setMarginEnd(split?dp(24):0);
        primary.setLayoutParams(wide);
        secondary.setLayoutParams(new LinearLayout.LayoutParams(split?0:-1,-2,split?1f:0f));
    }

    private void filter(){
        String term=search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        boolean found=false;
        for(int i=0;i<waiting.getChildCount();i++){
            View row=waiting.getChildAt(i);
            boolean match=term.isEmpty() || String.valueOf(row.getContentDescription())
                    .toLowerCase(java.util.Locale.ROOT).contains(term);
            row.setVisibility(match?View.VISIBLE:View.GONE);
            found|=match;
        }
        noMatch.setVisibility(!found && !term.isEmpty()?View.VISIBLE:View.GONE);
    }

    private void styleMinimise(boolean busy){
        var footer=(LinearLayout)minimise.getParent();
        footer.setGravity((busy?Gravity.START:Gravity.END)|Gravity.CENTER_VERTICAL);
        minimise.setTextColor(color(busy?BrandColors.HIGHLIGHT:BrandColors.ON_PRIMARY));
        minimise.setBackground(state(busy?0:color(BrandColors.PRIMARY),busy?BrandColors.HIGHLIGHT:BrandColors.ON_PRIMARY));
        minimise.setCompoundDrawablesRelativeWithIntrinsicBounds(
                busy?ReviewIcons.icon(activity,"back",color(BrandColors.HIGHLIGHT),22):null,null,null,null);
        minimise.setCompoundDrawablePadding(dp(8));
        minimise.setPadding(dp(busy?3:18),dp(8),dp(18),dp(8));
    }

    private LinearLayout section(LinearLayout page) {
        var view=new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        page.addView(view,new LinearLayout.LayoutParams(-1,-2));
        return view;
    }

    private void heading(LinearLayout parent,String value){
        TextView view=text(parent);
        view.setPadding(dp(4),dp(13),0,dp(10));
        view.setTextSize(accessibility.textSp(16));
        view.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
        view.setTextColor(color(BrandColors.SUBTLE));
        view.setAccessibilityHeading(true);
        view.setText(value);
    }

    private TextView text(LinearLayout parent){
        var view=new TextView(activity);
        view.setTextSize(accessibility.textSp(16));
        view.setTextColor(color(BrandColors.TEXT));
        view.setIncludeFontPadding(false);
        view.setPadding(0,dp(4),0,dp(4));
        parent.addView(view,new LinearLayout.LayoutParams(-1,-2));
        return view;
    }

    private void message(LinearLayout parent,String value){
        var row=text(parent);
        row.setText(value);
        row.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
        row.setTextSize(accessibility.textSp(17));
        row.setBackground(shape(color(BrandColors.SURFACE),0));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16),dp(11),dp(16),dp(11));
        row.setMinHeight(dp(53));
    }

    private GradientDrawable shape(int fill,int stroke){
        var bg=new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(11));
        if(stroke!=0)bg.setStroke(dp(accessibility.focusDp(3)),color(stroke));
        return bg;
    }

    private StateListDrawable state(int fill,int border){
        var out=new StateListDrawable();
        int selected=border==BrandColors.ON_PRIMARY?fill:color(BrandColors.ACTIVE);
        out.addState(new int[]{android.R.attr.state_focused},shape(selected,border));
        out.addState(new int[]{android.R.attr.state_pressed},shape(selected,border));
        out.addState(new int[]{},shape(fill,0));
        return out;
    }

    private android.widget.ImageButton headerButton(LinearLayout parent,String icon,String label){
        var view=new android.widget.ImageButton(activity);
        view.setImageDrawable(ReviewIcons.icon(activity,icon,color(BrandColors.TEXT),24));
        view.setContentDescription(label);
        view.setBackgroundTintList(null);
        view.setBackground(state(0,BrandColors.HIGHLIGHT));
        parent.addView(view,new LinearLayout.LayoutParams(dp(48),dp(48)));
        return view;
    }

    private void decorate(Button view,String icon,boolean danger){
        if(danger && !accessibility.highContrast())
            view.setTextColor(android.graphics.Color.luminance(color(BrandColors.SURFACE))>.4f?0xff952727:0xffffafac);
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ReviewIcons.icon(activity,icon,color(BrandColors.SUBTLE),23),null,
                ReviewIcons.icon(activity,"right",color(BrandColors.SUBTLE),17),null);
        view.setCompoundDrawablePadding(dp(13));
    }

    private Button button(LinearLayout parent,String label,Runnable action){
        var view=activity instanceof LibraryActivity library?library.queueActionButton(label):new Button(activity);
        view.setAllCaps(false);
        view.setSingleLine(false);
        view.setStateListAnimator(null);
        view.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        view.setBackgroundTintList(null);
        view.setBackground(state(color(BrandColors.SURFACE),BrandColors.HIGHLIGHT));
        view.setMinHeight(dp(53));
        view.setMinimumHeight(dp(53));
        view.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{-android.R.attr.state_enabled},{}},
                new int[]{color(BrandColors.SUBTLE),color(BrandColors.TEXT)}));
        view.setLetterSpacing(0);
        view.setTextSize(accessibility.textSp(17));
        view.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
        view.setPadding(dp(16),dp(11),dp(16),dp(11));
        view.setText(label);
        view.setOnClickListener(v->action.run());
        var slot=new LinearLayout.LayoutParams(-1,-2);
        slot.bottomMargin=dp(5);
        parent.addView(view,slot);
        return view;
    }

    private static void changed(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private int color(int role) {
        return activity instanceof LibraryActivity library ? library.launcherColor(role) : LibraryTheme.DEFAULT.color(role,true);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
