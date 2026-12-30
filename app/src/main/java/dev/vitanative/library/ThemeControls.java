package dev.vitanative.library;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/** Profile colour draft widgets. No preference writes or implicit apply. */
final class ThemeControls {
    private final LibraryActivity activity;
    private final LinearLayout body;
    private final SettingsSurface ui;
    private final int ink,muted,accent,surface;
    private final boolean narrow;

    ThemeControls(LibraryActivity activity, LinearLayout content) {
        this.activity = activity;
        body = content;
        ui = new SettingsSurface(activity);
        ink = activity.launcherColor(BrandColors.TEXT);
        muted = activity.launcherColor(BrandColors.SUBTLE);
        accent = activity.launcherColor(BrandColors.HIGHLIGHT);
        var cfg = activity.getResources().getConfiguration();
        narrow = cfg.screenWidthDp < 820 || activity.launcherAccessibility().effectiveFontScale(cfg.fontScale) > 1.15f;
        surface = activity.launcherColor(BrandColors.BACKGROUND)==0xff080f1e ? 0xff1e2d47 : activity.launcherPanelColor(BrandColors.SURFACE);
    }

    private int dp(int n) { return ui.dp(n); }
    private TextView text(String value,int size,int color) {
        var v = new TextView(activity);
        v.setText(value);
        v.setIncludeFontPadding(false);
        v.setTextSize(activity.launcherAccessibility().textSp(size));
        v.setTextColor(color);
        v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return v;
    }

    private LinearLayout card(boolean border,boolean stacked) {
        var row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setMinimumHeight(dp(53));
        row.setPadding(dp(16),dp(7),dp(16),dp(7));
        row.setAddStatesFromChildren(true);
        if (border) {
            var states = new StateListDrawable();
            for (int focused=1;focused>=0;focused--) {
                var tile = new GradientDrawable();
                tile.setColor(surface);
                tile.setCornerRadius(dp(11));
                tile.setStroke(dp(focused==1 ? activity.launcherAccessibility().focusDp(3) : 1),
                        focused==1 ? accent : activity.launcherColor(BrandColors.CONTROL_OUTLINE));
                states.addState(focused==1 ? new int[]{android.R.attr.state_focused} : new int[0],tile);
            }
            row.setBackground(states);
        } else row.setBackground(ui.states(surface,false));
        var lp = new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(5);
        body.addView(row,lp);
        return row;
    }

    private void register(View v,int id) {
        for (var entry : SettingsSearchIndex.APPEARANCE) {
            if (entry.label()==id) {
                v.setTag(entry.tag());
                v.setTooltipText(entry.description());
                return;
            }
        }
    }

    Spinner mode(String[] choices,int selected) {
        var box = card(false,narrow);
        var title = text(activity.getString(R.string.library_theme_mode),17,ink);
        box.addView(title,narrow ? new LinearLayout.LayoutParams(-1,-2) : new LinearLayout.LayoutParams(0,-2,0.38f));
        var menu = new Spinner(activity,Spinner.MODE_DROPDOWN);
        menu.setId(View.generateViewId());
        title.setLabelFor(menu.getId());
        var adapter = new ArrayAdapter<String>(activity,android.R.layout.simple_spinner_item,choices) {
            @Override public View getView(int position,View recycled,ViewGroup parent) {
                TextView t=text(getItem(position),16,accent);
                t.setGravity(Gravity.CENTER_VERTICAL | (narrow ? Gravity.START : Gravity.END));
                t.setMinHeight(dp(narrow ? 44 : 39));
                return t;
            }
            @Override public View getDropDownView(int position,View recycled,ViewGroup parent) {
                TextView t=text(getItem(position),16,menu.getSelectedItemPosition()==position ? accent : ink);
                t.setBackground(ui.states(surface,false));
                t.setPadding(dp(16),dp(8),dp(16),dp(8));
                t.setMinHeight(dp(48));
                t.setGravity(Gravity.CENTER_VERTICAL);
                return t;
            }
        };
        menu.setBackground(null);
        menu.setPopupBackgroundDrawable(new ColorDrawable(activity.launcherColor(BrandColors.PANEL)));
        menu.setAdapter(adapter);
        menu.setSelection(selected);
        box.addView(menu,narrow ? new LinearLayout.LayoutParams(-1,-2) : new LinearLayout.LayoutParams(0,-2,0.62f));
        box.setOnClickListener(v -> menu.performClick());
        box.setFocusable(false);
        register(menu,R.string.library_theme_mode);
        return menu;
    }

    EditText rgb(int label,int rgb,boolean accents) {
        var tile = card(true,true);
        var readout = new LinearLayout(activity);
        readout.setOrientation(LinearLayout.VERTICAL);
        readout.setAddStatesFromChildren(true);
        var title = text(activity.getString(label).replace(" (#RRGGBB)",""),14,muted);
        readout.addView(title);
        var field = activity.launcherField();
        field.setId(View.generateViewId());
        title.setLabelFor(field.getId());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        field.setHint("#RRGGBB");
        field.setText(LibraryTheme.hex(rgb));
        field.setTextColor(accent);
        field.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        field.setTextSize(activity.launcherAccessibility().textSp(16));
        field.setBackground(null);
        field.setMinimumHeight(0);
        field.setMinHeight(dp(32));
        field.setPadding(0,0,0,0);
        readout.addView(field,new LinearLayout.LayoutParams(-1,-2));
        title.setOnClickListener(v -> field.requestFocusFromTouch());
        title.setFocusable(false);
        var header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(readout,new LinearLayout.LayoutParams(0,-2,1));tile.addView(header,-1,-2);
        var scroll = new LauncherRail(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setSmoothScrollingEnabled(activity.launcherSmoothScrolling());
        tile.addView(scroll,new LinearLayout.LayoutParams(-1,-2));
        {
            scroll.setVisibility(View.GONE);
            var expand=new ImageButton(activity);expand.setImageDrawable(ReviewIcons.icon(activity,"more",accent,22));
            expand.setBackground(ui.states(Color.TRANSPARENT,false));
            expand.setContentDescription(activity.getString(label).replace(" (#RRGGBB)","")+", show colour presets");
            expand.setStateDescription("Collapsed");
            expand.setOnClickListener(v->{boolean open=scroll.getVisibility()!=View.VISIBLE;
                scroll.setVisibility(open?View.VISIBLE:View.GONE);expand.setStateDescription(open?"Expanded":"Collapsed");
                expand.setContentDescription(activity.getString(label).replace(" (#RRGGBB)","")+(open?", hide colour presets":", show colour presets"));});
            header.addView(expand,new LinearLayout.LayoutParams(dp(48),dp(48)));
        }
        var strip = new LinearLayout(activity);
        scroll.addView(strip);
        var palette = LibraryTheme.swatches(accents);
        var buttons = new ArrayList<ImageButton>();
        for (var color : palette) {
            var button = new ImageButton(activity);
            button.setBackgroundTintList(null);
            button.setBackground(ui.states(Color.TRANSPARENT,false));
            button.setStateListAnimator(null);
            button.setPadding(dp(8),dp(8),dp(8),dp(8));
            button.setTooltipText(color.name()+" "+LibraryTheme.hex(color.rgb()));
            button.setOnClickListener(v -> field.setText(LibraryTheme.hex(color.rgb())));
            strip.addView(button,new LinearLayout.LayoutParams(dp(48),dp(48)));
            buttons.add(button);
        }
        Runnable mark = () -> {
            int chosen;
            try { chosen=LibraryTheme.parseHex(field.getText().toString()); }
            catch (IllegalArgumentException invalid) { chosen=0; }
            for (int i=0;i<palette.size();i++) {
                var swatch = palette.get(i);
                var button = buttons.get(i);
                boolean on = chosen==swatch.rgb();
                var circle = new GradientDrawable();
                circle.setShape(GradientDrawable.OVAL);
                circle.setSize(dp(32),dp(32));
                circle.setColor(swatch.rgb());
                circle.setStroke(dp(on ? 3 : 1),on ? accent : activity.launcherColor(BrandColors.CONTROL_OUTLINE));
                if (on) {
                    int color = swatch.rgb();
                    int contrast = Color.luminance(color) > 0.28f ? 0xff080f1e : Color.WHITE;
                    var checked = new LayerDrawable(new Drawable[]{circle,ReviewIcons.icon(activity,"check",contrast,20)});
                    checked.setLayerInset(1,dp(6),dp(6),dp(6),dp(6));
                    button.setImageDrawable(checked);
                } else button.setImageDrawable(circle);
                button.setSelected(on);
                button.setContentDescription(button.getTooltipText() + (on ? ", selected" : ""));
            }
        };
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int at,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int at,int before,int count) { mark.run(); }
            @Override public void afterTextChanged(Editable e) {}
        });
        mark.run();
        register(field,label);
        return field;
    }

    SeekBar opacity(int opacity) {
        var row = card(false,true);
        var header = new LinearLayout(activity);
        var name = text(activity.getString(R.string.library_theme_opacity),17,ink);
        var value = text(opacity+"%",16,accent);
        header.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(value);
        row.addView(header);
        var bar = new SeekBar(activity);
        bar.setId(View.generateViewId());
        name.setLabelFor(bar.getId());
        bar.setMax(2);
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(muted));
        bar.setProgress((opacity-80)/10);
        bar.setStateDescription(value.getText());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seek,int p,boolean user) {
                value.setText((80+10*p)+"%");
                seek.setStateDescription(value.getText());
            }
            @Override public void onStartTrackingTouch(SeekBar seek) {}
            @Override public void onStopTrackingTouch(SeekBar seek) {}
        });
        row.addView(bar,new LinearLayout.LayoutParams(-1,dp(36)));
        register(bar,R.string.library_theme_opacity);
        return bar;
    }

    void style(Button action) {
        ui.actionStyle(action,action.getText().toString(),true);
        action.setBackground(ui.states(surface,false));
        if (action.getLayoutParams() instanceof LinearLayout.LayoutParams p) {
            p.topMargin=0; p.bottomMargin=dp(5);
        }
    }
}
