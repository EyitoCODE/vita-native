package dev.vitanative.library;
import java.util.List;
public final class TrophyDisplayNamesTest {
    private static int cases;
    private static void eq(Object got,Object expected) {
        if (!got.equals(expected)) throw new AssertionError(got+" != "+expected);
        cases++;
    }
    public static void main(String[] args) {
        var a=new Game("PCSA00011","Gravity Rush","01.00");
        var b=new Game("PCSF00024","Gravity Rush","01.00");
        var c=new Game("PCSE00240","Muramasa Rebirth","01.00");
        var version=new Game(a.titleId(),a.name(),"02.00");
        var lower=new Game("PCSG99999"," gravity rush ","01.00");
        var other=new Game("PCSB99999","Other Name","01.00");
        var sameRegion=new Game("PCSA99999","Gravity Rush","01.00");
        var collisions=TrophyDisplayNames.collisions(List.of(a,b,c));
        eq(TrophyDisplayNames.label(a,collisions),"Gravity Rush (PCSA00011)");
        eq(TrophyDisplayNames.label(b,collisions),"Gravity Rush (PCSF00024)");
        eq(TrophyDisplayNames.label(c,collisions),c.name());
        eq(TrophyDisplayNames.label(a,TrophyDisplayNames.collisions(List.of(a,version,c))),a.name());
        eq(TrophyDisplayNames.label(version,collisions),"Gravity Rush (PCSA00011)");
        eq(TrophyDisplayNames.label(a,TrophyDisplayNames.collisions(List.of(a,lower))),"Gravity Rush (PCSA00011)");
        eq(TrophyDisplayNames.label(lower,TrophyDisplayNames.collisions(List.of(a,lower)))," gravity rush  (PCSG99999)");
        eq(TrophyDisplayNames.label(other,TrophyDisplayNames.collisions(List.of(a,b,c,other))),other.name());
        // Exact title IDs also distinguish collisions in same region, not just across regions.
        eq(TrophyDisplayNames.label(sameRegion,TrophyDisplayNames.collisions(List.of(a,sameRegion))),"Gravity Rush (PCSA99999)");
        eq(TrophyDisplayNames.label(a,TrophyDisplayNames.collisions(List.of())),a.name());
        // All UI routes reuse full snapshot collisions, unaffected by search/filter limiting to one row.
        eq(TrophyDisplayNames.label(List.of(b).get(0),collisions),"Gravity Rush (PCSF00024)");
        eq(a.titleId(),"PCSA00011"); eq(b.titleId(),"PCSF00024");
        try { collisions.clear(); throw new AssertionError("mutable collision data"); }
        catch (UnsupportedOperationException expected) { cases++; }
        System.out.println("PASS "+cases+" trophy display-name cases");
    }
}
