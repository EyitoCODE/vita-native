package dev.vitanative.library;

import java.util.regex.Pattern;

/** Shared numeric release ordering and monotonic automatic-prompt acknowledgment. */
record UpdateVersion(int major, int minor, int patch, int stage, int iteration) implements Comparable<UpdateVersion> {
        private static final Pattern VERSION = Pattern.compile(
            "(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})(?:-(alpha|beta|rc)\\.(0|[1-9][0-9]{0,8}))?");
    static UpdateVersion parse(String version) {
            if (version == null) return null;
            // The two-part display name belongs to build 20, immediately after 0.12.0.
            if ("0.2".equals(version)) return new UpdateVersion(0, 12, 1, 3, 0);
            var match = VERSION.matcher(version);
            if (!match.matches()) return null;
            String stage = match.group(4);
            int order = stage == null ? 3 : switch (stage) {
                case "alpha" -> 0;
                case "beta" -> 1;
                default -> 2;
            };
            return new UpdateVersion(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                    Integer.parseInt(match.group(3)), order, stage == null ? 0 : Integer.parseInt(match.group(5)));
        }

        boolean stable() { return stage == 3; }

        @Override public int compareTo(UpdateVersion other) {
            int order = Integer.compare(major, other.major);
            if (order == 0) order = Integer.compare(minor, other.minor);
            if (order == 0) order = Integer.compare(patch, other.patch);
            if (order == 0) order = Integer.compare(stage, other.stage);
            if (order == 0) order = Integer.compare(iteration, other.iteration);
            return order;
        }
    static boolean shouldNotify(String installed, String dismissed, String available) {
        UpdateVersion current=parse(installed), ignored=parse(dismissed), next=parse(available);
        return current!=null&&next!=null&&next.stable()&&next.compareTo(current)>0
                &&(ignored==null||!ignored.stable()||next.compareTo(ignored)>0);
    }
    static boolean shouldPrompt(String installed,String dismissed,String attempted,String available) {
        return shouldNotify(installed,dismissed,available)&&shouldNotify(installed,attempted,available);
    }
    static String acknowledge(String previous,String version) {
        UpdateVersion old=parse(previous), next=parse(version);
        if(next==null||!next.stable())return previous;
        return old==null||!old.stable()||next.compareTo(old)>0?version:previous;
    }
}
