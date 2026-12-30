package dev.vitanative.library;

/** Pure visual policy only. Slot indices are the existing virtual control indices. */
final class ControlPresentationPolicy {
    private ControlPresentationPolicy(){}
    enum Face { NONE, TRIANGLE, CIRCLE, CROSS, SQUARE }
    static Face face(int slot) {
        return switch(slot){case 1->Face.TRIANGLE;case 2->Face.CIRCLE;case 3->Face.CROSS;case 4->Face.SQUARE;default->Face.NONE;};
    }
    enum Glyph { DPAD, STICK, LABEL }
    static Glyph glyph(int slot) {
        return switch(slot){case 0->Glyph.DPAD;case 9,10->Glyph.STICK;default->Glyph.LABEL;};
    }
    static float labelHalfWidth(int slot,int widthPx,float radius) {
        // The Select/Menu/Start centers are 14% of the default preview width apart.
        // A slightly wider decorative pill leaves a gap; drag positions are untouched.
        return slot==7||slot==8||slot==11?Math.max(radius,Math.min(radius*1.65f,widthPx*.055f)):radius;
    }
    static float labelSize(float preferred,float measured,float available) {
        if(preferred<=0 || measured<=0 || available<=0)return 0;
        return preferred*Math.min(1f,available/measured);
    }
    static int settingsTabColumns(int screenWidthDp,boolean largeText) {
        if(screenWidthDp<280)return 1;
        return !largeText&&screenWidthDp>=1000?5:!largeText&&screenWidthDp>=650?3:2;
    }
    // Existing default diamond center deltas are .06 of width / .11 of height.
    // Limit only decorative face radius so these remain visually separate on narrow previews.
    static float faceRadius(int widthPx,int heightPx,float preferred){return Math.max(0,Math.min(preferred,Math.min(widthPx*.026f,heightPx*.048f)));}
    static int previewHeight(int screenHeightDp){return Math.max(144,Math.min(230,Math.round(Math.max(1,screenHeightDp)*.55f)));}
}
