package dev.vitanative.library;

public final class HudTapCycleTest {
    private static void check(boolean pass) { if (!pass) throw new AssertionError(); }
    public static void main(String[] args) {
        HudPresentation.Mode mode=HudPresentation.Mode.FPS_ONLY;
        for (int i=0;i<100;i++) {
            mode=HudPresentation.next(mode,false); check(mode==HudPresentation.Mode.BASIC);
            mode=HudPresentation.next(mode,false); check(mode==HudPresentation.Mode.FULL);
            mode=HudPresentation.next(mode,false); check(mode==HudPresentation.Mode.FPS_ONLY);
        }
        check(HudPresentation.next(HudPresentation.Mode.FULL,true)==HudPresentation.Mode.OFF);
        check(HudPresentation.fromSetting(1)==HudPresentation.Mode.OFF);
        check(HudPresentation.fromSetting(4)==HudPresentation.Mode.FPS_ONLY);
        check(HudPresentation.fromSetting(2)==HudPresentation.Mode.BASIC);
        check(HudPresentation.fromSetting(3)==HudPresentation.Mode.FULL);
        for(float scale:new float[]{.15f,.4f,.8f,1.5f,3f}) {
            for(float[] size:new float[][]{{258,92},{366,416},{366,524},{444,1290},{888,650}}) {
                float w=size[0],h=size[1];
                check(HudPresentation.insideCard(w*scale/2,h*scale/2,w,h,scale));
                check(HudPresentation.insideCard(w*scale/2,2*scale,w,h,scale));
                check(!HudPresentation.insideCard(2*scale,2*scale,w,h,scale));
                check(!HudPresentation.insideCard((w-2)*scale,(h-2)*scale,w,h,scale));
                check(!HudPresentation.insideCard(-1,h*scale/2,w,h,scale));
                check(!HudPresentation.insideCard(w*scale,h*scale/2,w,h,scale));
                check(!HudPresentation.insideCard(w*scale/2,h*scale,w,h,scale));
            }
        }
        check(!HudPresentation.insideCard(1,1,258,92,0));
        check(!HudPresentation.insideCard(Float.NaN,1,258,92,1));
        check(!HudPresentation.insideCard(1,1,Float.NaN,92,1));
        check(HudPresentation.withinTapSlop(3,4,5));
        check(!HudPresentation.withinTapSlop(3,4,4));
        check(!HudPresentation.withinTapSlop(Float.NaN,0,5));
        check(!HudPresentation.withinTapSlop(0,0,-1));
        System.out.println("HUD three-mode cycle and rounded bounds/tap slop PASS (25 size-scale pairs)");
    }
}
