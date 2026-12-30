package dev.vitanative.library;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;

/** Observes Android's accessibility events without consuming them or changing system settings. */
final class LibraryReaderRoot extends LinearLayout {
    private final java.util.function.IntConsumer interaction;
    LibraryReaderRoot(Context context, java.util.function.IntConsumer interaction) {
        super(context);
        this.interaction = interaction;
    }

    @Override public boolean requestSendAccessibilityEvent(View child, AccessibilityEvent event) {
        int type = event.getEventType();
        boolean sent = super.requestSendAccessibilityEvent(child, event);
        if (sent && isAttachedToWindow()) {
            if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                    || type == AccessibilityEvent.TYPE_VIEW_CLICKED
                    || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                    || type == AccessibilityEvent.TYPE_VIEW_SCROLLED) interaction.accept(type);
        }
        return sent;
    }

    static View focused(View root) {
        if (root == null) return null;
        var pending = new java.util.ArrayDeque<View>();
        pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeLast();
            if (view.isAccessibilityFocused()) return view;
            if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++)
                pending.add(group.getChildAt(i));
        }
        return null;
    }

    static View uniqueTagged(View root, String tag) {
        if (root == null || tag == null) return null;
        var pending = new java.util.ArrayDeque<View>();
        pending.add(root);
        View found = null;
        while (!pending.isEmpty()) {
            View view = pending.removeLast();
            if (tag.equals(view.getTag()) && view.isShown()) {
                if (found != null) return null;
                found = view;
            }
            if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++)
                pending.add(group.getChildAt(i));
        }
        return found;
    }

    static String focusedTag(View root) {
        View view = focused(root);
        return view != null && view.getTag() instanceof String tag && uniqueTagged(root, tag) == view ? tag : null;
    }
}
