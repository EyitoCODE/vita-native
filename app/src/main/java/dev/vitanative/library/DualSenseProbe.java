package dev.vitanative.library;

import android.app.Activity;
import android.app.Dialog;
import android.content.pm.ApplicationInfo;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Debug-only foreground probe. No raw reports, coordinates, identifiers, or history are retained. */
final class DualSenseProbe extends Dialog implements InputManager.InputDeviceListener {
    private final InputManager inputs;
    private TextView result;
    private boolean active;
    private boolean controllerButton, contactDown, contactMove, contactUp, contactCancel, twoContacts;
    private boolean ranges, pointer, unidentified;

    static boolean available(Activity activity) {
        return (activity.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    static void show(Activity activity) {
        if (available(activity)) new DualSenseProbe(activity).show();
    }

    private DualSenseProbe(Activity activity) {
        super(activity);
        inputs = activity.getSystemService(InputManager.class);
        setTitle("DualSense touchpad check");
        var page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(16 * activity.getResources().getDisplayMetrics().density);
        page.setPadding(padding, padding, padding, padding);
        var instructions=DiagnosticPresentationUi.card(page,"Input check");
        DiagnosticPresentationUi.label(instructions,"Connect one DualSense. Press a face button, slide a finger on the touchpad, "
                +"lift it, then try two fingers. Reopen this check to compare Bluetooth and USB. Results stay on this screen.",15,BrandColors.TEXT,false,false);
        var observations=DiagnosticPresentationUi.card(page,"Android observations");
        result=DiagnosticPresentationUi.label(observations,"",15,BrandColors.TEXT,false,false);
        result.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var close = new Button(activity);
        close.setText("Close");
        close.setMinHeight(DiagnosticPresentationUi.dp(activity,48));
        close.setOnClickListener(v -> dismiss());
        page.addView(close);
        var scroll = new ScrollView(activity);
        scroll.addView(page);
        setContentView(scroll);
    }

    @Override protected void onStart() {
        super.onStart();
        active = true;
        if (inputs != null) inputs.registerInputDeviceListener(this, null);
        render();
    }

    @Override protected void onStop() {
        active = false;
        if (inputs != null) inputs.unregisterInputDeviceListener(this);
        super.onStop();
    }

    @Override public void onInputDeviceAdded(int id) { render(); }
    @Override public void onInputDeviceRemoved(int id) { render(); }
    @Override public void onInputDeviceChanged(int id) { render(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        InputDevice device = event.getDevice();
        if (active && !controllerButton && event.getAction() == KeyEvent.ACTION_DOWN
                && event.isFromSource(InputDevice.SOURCE_GAMEPAD) && device != null
                && DualSenseSignals.recognized(device.getVendorId(), device.getProductId())) {
            controllerButton = true;
            render();
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        observe(event);
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        observe(event);
        return super.dispatchGenericMotionEvent(event);
    }

    private void observe(MotionEvent event) {
        if (!active) return;
        InputDevice device = event.getDevice();
        var source = DualSenseSignals.classify(device == null ? 0 : device.getVendorId(),
                device == null ? 0 : device.getProductId(), event.getSource());
        switch (source) {
            case CONTACT -> {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> contactDown = true;
                    case MotionEvent.ACTION_MOVE -> contactMove = true;
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> contactUp = true;
                    case MotionEvent.ACTION_CANCEL -> contactCancel = true;
                    default -> { }
                }
                twoContacts |= event.getPointerCount() >= 2;
                ranges |= device != null && hasRange(device, MotionEvent.AXIS_X, event.getSource())
                        && hasRange(device, MotionEvent.AXIS_Y, event.getSource());
            }
            case POINTER_ONLY -> pointer = true;
            case UNIDENTIFIED_POINTER -> unidentified = true;
            case OTHER -> { return; }
        }
        render();
    }

    private static boolean hasRange(InputDevice device, int axis, int source) {
        InputDevice.MotionRange range = device.getMotionRange(axis, source);
        return range != null && Float.isFinite(range.getRange()) && range.getRange() > 0;
    }

    private static String seen(boolean value) { return value ? "seen" : "not seen"; }

    private void render() {
        if (!active || result == null) return;
        boolean recognized = false, advertised = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device == null || !DualSenseSignals.recognized(device.getVendorId(), device.getProductId())) continue;
            recognized = true;
            advertised |= DualSenseSignals.hasSource(device.getSources(), InputDevice.SOURCE_TOUCHPAD);
        }
        String summary = "Recognized DualSense input: " + (recognized ? "present" : "not visible")
                + "\nAndroid advertises a touchpad: " + (advertised ? "yes" : "no")
                + "\nController button: " + seen(controllerButton)
                + "\nTouchpad press / move / lift: " + seen(contactDown) + " / " + seen(contactMove) + " / " + seen(contactUp)
                + "\nTouch cancelled: " + seen(contactCancel)
                + "\nTwo contacts: " + seen(twoContacts)
                + "\nTouchpad X/Y ranges: " + seen(ranges)
                + "\nPointer-only from recognized device: " + seen(pointer)
                + "\nPointer with unverified device identity: " + seen(unidentified)
                + "\n\nThis checks Android input; it does not map Vita touch.";
        if (!summary.contentEquals(result.getText())) result.setText(summary);
    }
}
