package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static dev.vitanative.library.PlainStartupSelection.*;

/** Review a disposable snapshot. Only immutable names, sizes and checksums return to the UI. */
final class PlainStartupDialog {
    private PlainStartupDialog() {}

    static Thread inspect(Activity activity, PreparedBuildRequest request,
                          Consumer<Inventory> complete, Runnable cancel) {
        var progress = new ReviewSheet.Builder(activity).setTitle("Checking startup modules")
                .setMessage("Reading this edition and verifying installed firmware. Large games can take several minutes.")
                .setCancelable(false).setNegativeButton("Cancel", (d, w) -> cancel.run()).show();
        var context = activity.getApplicationContext();
        var task = new Thread(() -> {
            Inventory result = null;
            String message = "Install verified firmware from your own files before choosing startup modules.";
            try {
                var firmware = new FirmwareStore(context).read();
                message = "Check the game edition, free space and source access. Use one plain entry and only "
                        + "already-unprotected .suprx.elf files directly inside sce_module.";
                var work = Files.createTempDirectory(context.getCacheDir().toPath(), "plain-review-");
                try {
                    result = PlainGameInput.inspect(context, request, work, firmware, () -> {
                        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    });
                } finally {
                    BuildWorkspaceFiles.remove(work);
                }
            } catch (IOException | RuntimeException invalid) {
                result = null;
                if (request.sourceKind() == PlainGameInput.LINKED)
                    message = "Check folder access, the linked edition, supported executable formats and verified firmware.";
                else if (invalid instanceof PlainGameInput.UnsupportedModule
                        || invalid instanceof LibraryFiles.ZipReviewFailure) message = invalid.getMessage();
                if (invalid instanceof BuildWorkspaceFiles.Full) message = "Free more internal storage, then review again.";
            }
            Inventory checked = result;
            String failure = message;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing() || !progress.isShowing()) return;
                progress.dismiss();
                if (checked != null) complete.accept(checked);
                else {
                    cancel.run();
                    new ReviewSheet.Builder(activity).setTitle("Cannot review modules")
                            .setMessage(failure).setPositiveButton("Close", null).show();
                }
            });
        }, "plain-startup-review");
        progress.setOnDismissListener(d -> task.interrupt());
        task.start();
        return task;
    }

    static void choose(Activity activity, Inventory inventory, Selection previous, boolean linked,
                       Consumer<Selection> accept, Runnable cancel) {
        var fields = AddGameReviewUi.body(activity);
        AddGameReviewUi.heading(activity, fields, "Startup strategy");
        int inset = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        fields.setPadding(inset, inset / 2, inset, 0);
        var note = new TextView(activity);
        note.setText("Choose where to load libc and libfios2. Both module options also use libgxm_es4 and "
                + "libgpu_es4 from verified firmware. Availability does not guarantee compatibility.");
        fields.addView(note);
        var group = new RadioGroup(activity);
        fields.addView(group);
        var main = option(activity, group, "Main only · no startup modules");
        if (linked) main.setVisibility(android.view.View.GONE);
        var game = option(activity, group, "Game pair · libc and libfios2");
        var firmware = option(activity, group, "Firmware pair · libc and libfios2");
        game.setEnabled(inventory.available().keySet().containsAll(List.of(
                new Pick("libc", Origin.GAME), new Pick("libfios2", Origin.GAME))));
        AddGameReviewUi.heading(activity, fields, "Optional modules");
        var optional = new java.util.LinkedHashMap<Pick, CheckBox>();
        for (String name : ORDER.subList(4, ORDER.size())) {
            var pick = new Pick(name, name.equals("libult") ? Origin.GAME : Origin.FIRMWARE);
            var box = new CheckBox(activity);
            boolean present = inventory.available().containsKey(pick);
            box.setText(name + " · " + origin(pick) + (present ? " (optional)" : " (unavailable)"));
            box.setChecked(previous != null && previous.picks().contains(pick));
            AddGameReviewUi.control(activity, box);
            fields.addView(box);
            optional.put(pick, box);
        }
        group.setOnCheckedChangeListener((g, id) -> optional.forEach((pick, box) ->
                box.setEnabled(id != main.getId() && inventory.available().containsKey(pick))));
        group.check(previous == null ? linked ? firmware.getId() : main.getId()
                : previous.picks().get(0).origin() == Origin.GAME ? game.getId() : firmware.getId());
        var error = new TextView(activity);
        fields.addView(error);
        var scroll = new ScrollView(activity);
        scroll.addView(fields);
        var dialog = new ReviewSheet.Builder(activity).setTitle("Startup modules").setView(scroll)
                .setNegativeButton("Cancel build", (d, w) -> cancel.run()).setOnCancelListener(d -> cancel.run())
                .setPositiveButton("Review build", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Selection chosen = null;
            if (linked || !main.isChecked()) {
                var pair = game.isChecked() ? Origin.GAME : Origin.FIRMWARE;
                var picks = new ArrayList<>(List.of(new Pick("libc", pair), new Pick("libgxm_es4", Origin.FIRMWARE),
                        new Pick("libgpu_es4", Origin.FIRMWARE), new Pick("libfios2", pair)));
                optional.forEach((pick, box) -> { if (box.isChecked()) picks.add(pick); });
                try { chosen = inventory.select(picks); }
                catch (IOException | IllegalArgumentException invalid) {
                    error.setText("Choose distinct, available executables totalling at most 128 MiB.");
                    return;
                }
            }
            dialog.dismiss();
            accept.accept(chosen);
        });
    }

    private static RadioButton option(Activity activity, RadioGroup group, String title) {
        var button = new RadioButton(activity);
        button.setId(android.view.View.generateViewId());
        button.setText(title);
        AddGameReviewUi.control(activity, button);
        group.addView(button);
        return button;
    }

    private static String origin(Pick pick) { return pick.origin() == Origin.GAME ? "game" : "verified firmware"; }

    static void summary(Activity activity, LinearLayout fields, Inventory inventory, Selection selection) {
        AddGameReviewUi.heading(activity, fields, "Startup module review");
        var label = new TextView(activity);
        label.setTextSize(activity instanceof LibraryActivity a?a.launcherAccessibility().textSp(16):16);
        label.setTextColor(ControlPresentationUi.color(activity,BrandColors.TEXT));
        label.setLineSpacing(0,1.15f);
        fields.addView(label);
        if (selection == null) {
            label.setText("\nMain only · no startup modules. Choose modules if this game needs them.");
            if (inventory != null && !inventory.gameFiles().isEmpty())
                label.append("\n\nKept as game data only\n" + String.join("\n", inventory.gameFiles()));
            return;
        }
        var text = new StringBuilder("\nCompile at startup");
        for (Row row : selection.rows()) {
            String title = row.pick().name() + " · " + origin(row.pick());
            text.append("\n").append(title);
        }
        var retained = inventory.retained(selection);
        if (!retained.isEmpty()) text.append("\n\nKept as game data only. These files will not be compiled.\n")
                .append(String.join("\n", retained));
        label.setText(text);
        var button = new android.widget.Button(activity);
        button.setText("Show SHA-256 checksums");
        button.setOnClickListener(v -> {
            var review=AddGameReviewUi.body(activity);
            var startup=ControlPresentationUi.card(review,"Compile at startup");
            digest(activity,startup,"Main",selection.mainSha256());
            for(Row row:selection.rows())digest(activity,startup,row.pick().name()+" · "+origin(row.pick()),row.sha256());
            var data=ControlPresentationUi.card(review,"Game data and entry path");digest(activity,data,"Reviewed source digest",selection.sourceDigest());
            var firmware=ControlPresentationUi.card(review,"Verified firmware set");digest(activity,firmware,"Reviewed firmware identity",selection.firmwareIdentity());
            var kept=ControlPresentationUi.card(review,"Kept as game data only");
            AddGameReviewUi.note(activity,kept,retained.isEmpty()?"None":String.join("\n",retained));
            new ReviewSheet.Builder(activity).setTitle("Reviewed checksums").setView(AddGameReviewUi.scroll(activity,review))
                    .setPositiveButton("Close",null).show();
        });
        AddGameReviewUi.control(activity, button);
        fields.addView(button);
    }
    private static void digest(Activity activity,LinearLayout parent,String name,String digest){
        AddGameReviewUi.heading(activity,parent,name);
        var value=new TextView(activity);value.setText(digest);value.setTextIsSelectable(true);
        value.setTypeface(android.graphics.Typeface.MONOSPACE);value.setTextColor(ControlPresentationUi.color(activity,BrandColors.HIGHLIGHT));
        value.setTextSize(activity instanceof LibraryActivity a?a.launcherAccessibility().textSp(14):14);
        value.setContentDescription(name+", SHA-256, "+digest);
        value.setPadding(0,0,0,Math.round(10*activity.getResources().getDisplayMetrics().density));parent.addView(value);
    }

}
