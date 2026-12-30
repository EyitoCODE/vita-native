package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;

/** Shared width/height editor. Only explicit Apply can write the reviewed pair. */
final class RenderTargetDialog {
    private RenderTargetDialog() {}
    static void show(Activity owner, RenderResolution.Size before,
                     java.util.function.Consumer<RenderResolution.Size> apply) {
        var body = DiagnosticPresentationUi.body(owner);
        var width = number(owner, body, "Width (pixels)", before.width());
        var lock = new CheckBox(owner);
        lock.setText("Keep Vita aspect ratio (30:17)");
        lock.setTextColor(DiagnosticPresentationUi.color(owner,BrandColors.TEXT));
        lock.setTextSize(DiagnosticPresentationUi.textSp(owner,16));
        lock.setMinHeight(DiagnosticPresentationUi.dp(owner,48));
        lock.setChecked(true);
        body.addView(lock,new LinearLayout.LayoutParams(-1,-2));
        var height = number(owner, body, "Height (pixels)", before.height());
        Runnable update = () -> {
            height.setEnabled(!lock.isChecked());
            if (lock.isChecked()) {
                int h = RenderResolution.lockedHeight(number(width));
                height.setText(h == 0 ? "" : Integer.toString(h));
            }
        };
        width.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) { if(lock.isChecked()) update.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        lock.setOnCheckedChangeListener((button,checked)->update.run());
        update.run();
        DiagnosticPresentationUi.label(body,"Width 960–5760; height 544–3264. Uncheck aspect lock to enter independent dimensions.",
                14,BrandColors.SUBTLE,false,false);
        DiagnosticPresentationUi.label(body,RenderResolution.EXACT_HELP,14,BrandColors.SUBTLE,false,false);
        var dialog=new ReviewSheet.Builder(owner).setTitle("Custom render target")
                .setView(DiagnosticPresentationUi.scroll(body)).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Apply",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            int w=number(width),h=number(height);
            if(w<RenderResolution.MIN_TRIAL_W||w>RenderResolution.MAX_TARGET_W){width.setError("Width must be 960–5760.");return;}
            if(h<RenderResolution.MIN_TRIAL_H||h>RenderResolution.MAX_TARGET_H){height.setError("Height must be 544–3264.");return;}
            if(!RenderResolution.validTrialTarget(w,h))return;
            dialog.dismiss();
            apply.accept(new RenderResolution.Size(w,h));
        });
    }
    private static int number(EditText field) {
        try { String s=field.getText().toString(); return s.matches("[1-9][0-9]{2,3}")?Integer.parseInt(s):0; }
        catch(NumberFormatException bad){return 0;}
    }
    private static EditText number(Activity a,LinearLayout body,String label,int value) {
        var caption=DiagnosticPresentationUi.label(body,label,16,BrandColors.TEXT,false,false);
        var field=DiagnosticPresentationUi.field(a);
        field.setId(View.generateViewId());caption.setLabelFor(field.getId());
        field.setSingleLine(true);field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        field.setText(Integer.toString(value));body.addView(field,new LinearLayout.LayoutParams(-1,-2));
        return field;
    }
}
