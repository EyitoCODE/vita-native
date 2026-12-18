package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** A live, read-only view of the same queue the build service owns. */
final class BuildQueueDialog {
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView active;
    private final ProgressBar progress;
    private final Button pause, cancel;
    private final TextView restriction;
    private final LinearLayout waiting, recent;
    private final AlertDialog dialog;
    private List<AndroidBuildService.QueueRow> shownWaiting, shownRecent;
    private String activeId = "";

    static void show(Activity activity, Runnable onDismiss) {
        if (!activity.isFinishing() && !activity.isDestroyed())
            new BuildQueueDialog(activity, onDismiss).open();
    }

    private BuildQueueDialog(Activity activity, Runnable onDismiss) {
        this.activity = activity;
        var page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(8), dp(20), dp(8));
        heading(page, "In progress");
        active = text(page);
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        page.addView(progress, new LinearLayout.LayoutParams(-1, dp(12)));
        pause = button(page, "Pause build", () -> {
            if (!AndroidBuildService.togglePause(activeId))
                android.widget.Toast.makeText(activity, "This build can't pause right now.", android.widget.Toast.LENGTH_SHORT).show();
            render();
        });
        cancel = button(page, "Cancel active build", () -> {
            String id = activeId;
            String title = active.getText().toString().split("\n", 2)[0];
            new AlertDialog.Builder(activity).setTitle("Cancel " + title + "?")
                    .setMessage("The next queued build can start after this build stops.")
                    .setNegativeButton("Keep building", null)
                    .setPositiveButton("Cancel build", (d, w) -> {
                        if (AndroidBuildService.building(id)) AndroidBuildService.requestCancel(id);
                        render();
                    }).show();
        });
        heading(page, "Queued");
        restriction = text(page);
        waiting = section(page);
        heading(page, "Recent results");
        recent = section(page);
        var scroll = new ScrollView(activity);
        scroll.addView(page);
        dialog = new AlertDialog.Builder(activity).setTitle("Build Queue").setView(scroll)
                .setPositiveButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            main.removeCallbacks(tick);
            onDismiss.run();
        });
    }

    private void open() {
        dialog.show();
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!dialog.isShowing()) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                dialog.dismiss();
                return;
            }
            render();
            main.postDelayed(this, 500);
        }
    };

    private void render() {
        var snapshot = AndroidBuildService.queueSnapshot();
        var job = snapshot.active();
        activeId = job == null ? "" : job.id();
        String detail = job == null ? "No build in progress."
                : job.title() + "\n" + job.kind() + (snapshot.progress() < 0 ? ""
                        : " · " + snapshot.progress() / 10 + "%") + "\n" + job.detail();
        changed(active, detail);
        progress.setVisibility(job == null ? View.GONE : View.VISIBLE);
        progress.setIndeterminate(snapshot.progress() < 0);
        if (snapshot.progress() >= 0) progress.setProgress(snapshot.progress());
        pause.setVisibility(job == null ? View.GONE : View.VISIBLE);
        pause.setEnabled(job != null && AndroidBuildService.canPause(activeId));
        changed(pause, AndroidBuildService.pauseRequested(activeId) ? "Resume build" : "Pause build");
        cancel.setVisibility(job == null ? View.GONE : View.VISIBLE);
        cancel.setEnabled(job != null && !snapshot.cancelling());
        String reason = snapshot.waitingReason();
        restriction.setVisibility(reason == null ? View.GONE : View.VISIBLE);
        changed(restriction, reason == null ? "" : reason);
        if (!snapshot.waiting().equals(shownWaiting)) {
            shownWaiting = snapshot.waiting();
            waiting.removeAllViews();
            if (shownWaiting.isEmpty()) text(waiting).setText("No waiting builds.");
            for (int i = 0; i < shownWaiting.size(); i++) {
                var queued = shownWaiting.get(i);
                button(waiting, (i + 1) + ". " + queued.title() + " · " + queued.kind(), () -> manage(queued));
            }
        }
        if (!snapshot.recent().equals(shownRecent)) {
            shownRecent = snapshot.recent();
            recent.removeAllViews();
            if (shownRecent.isEmpty()) text(recent).setText("No recent results.");
            for (var result : shownRecent) text(recent).setText(result.title() + " · " + result.kind()
                    + "\n" + result.detail());
        }
    }

    private void manage(AndroidBuildService.QueueRow job) {
        new AlertDialog.Builder(activity).setTitle(job.title())
                .setItems(new String[]{"Build next", "Move to end", "Remove from queue"}, (d, action) -> {
                    // The selected row might have started while this menu was open.
                    if (!AndroidBuildService.queued(job.id())) return;
                    if (action == 2) AndroidBuildService.requestCancel(job.id());
                    else AndroidBuildService.moveWaiting(job.id(), action == 0);
                    render();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private LinearLayout section(LinearLayout page) {
        var view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        page.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private void heading(LinearLayout parent, String value) {
        TextView view = text(parent);
        view.setPadding(0, dp(12), 0, dp(4));
        view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        view.setAccessibilityHeading(true);
        view.setText(value);
    }

    private TextView text(LinearLayout parent) {
        var view = new TextView(activity);
        view.setTextSize(15);
        view.setPadding(0, dp(4), 0, dp(4));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private Button button(LinearLayout parent, String label, Runnable action) {
        var view = new Button(activity);
        view.setAllCaps(false);
        view.setText(label);
        view.setOnClickListener(v -> action.run());
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private static void changed(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
