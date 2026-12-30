package dev.vitanative.library;

public final class CompilerWorkerCountTest {
    private static int count;
    private static final long GIB=1L<<30, MIB=1L<<20;
    private static void eq(int actual,int expected) {
        if(actual!=expected) throw new AssertionError(actual+" != "+expected); count++;
    }
    private static void check(boolean ok) {if(!ok) throw new AssertionError("failed invariant"); count++;}
    private static void rejected(Runnable call) {
        try {call.run(); throw new AssertionError("invalid value accepted");}
        catch(IllegalArgumentException expected){count++;}
    }
    public static void main(String[] args) {
        for(int n=1;n<=8;n++) {
            check(PreparedBuildRequest.validWorkerCount(n));
            eq(PreparedBuildRequest.workerLimit(n,8,12*GIB,false),n);
            eq(PreparedBuildRequest.workerLimit(n,32,0,false),1);
            eq(PreparedBuildRequest.workerLimit(n,32,12*GIB,true),1);
        }
        for(int n: new int[]{Integer.MIN_VALUE,-1,0,9,Integer.MAX_VALUE}) {
            check(!PreparedBuildRequest.validWorkerCount(n));
            eq(PreparedBuildRequest.workerLimit(n,8,12*GIB,false),1);
        }
        eq(PreparedBuildRequest.workerCeiling(0),1);
        eq(PreparedBuildRequest.workerCeiling(1),1);
        eq(PreparedBuildRequest.workerCeiling(4),4);
        eq(PreparedBuildRequest.workerCeiling(8),8);
        eq(PreparedBuildRequest.workerCeiling(64),8);
        eq(PreparedBuildRequest.workerLimit(2,8,3*GIB-1,false),1);
        eq(PreparedBuildRequest.workerLimit(2,8,3*GIB,false),2);
        eq(PreparedBuildRequest.workerLimit(8,8,3*GIB,false),2);
        for(int n=3;n<=8;n++) {
            long threshold=3*GIB+(n-2)*1536*MIB;
            eq(PreparedBuildRequest.workerLimit(8,8,threshold-1,false),n-1);
            eq(PreparedBuildRequest.workerLimit(8,8,threshold,false),n);
        }
        eq(PreparedBuildRequest.workerLimit(8,4,Long.MAX_VALUE,false),4);
        eq(PreparedBuildRequest.workerLimit(8,32,Long.MAX_VALUE,false),8);
        eq(PreparedBuildRequest.workerLimit(8,0,Long.MAX_VALUE,false),1);
        eq(PreparedBuildRequest.workerLimit(8,8,Long.MIN_VALUE,false),1);
        String token="aaaaaaaa-1111-2222-3333-444444444444", digest="b".repeat(64);
        for(int n=1;n<=8;n++) {
            var plan=new BuildQueueRecovery.Plan(token,digest,n,2,true,false);
            String oldFormat=token+"/"+digest+"/"+n+"210";
            check(plan.encode().equals(oldFormat));
            check(BuildQueueRecovery.Plan.parse(oldFormat).equals(plan));
            var entry=new BuildQueueRecovery.Entry("PCSA00011",BuildQueueRecovery.Kind.PREPARED,
                    BuildQueueRecovery.Stage.WAITING,null,"01.00",plan);
            check(BuildQueueRecovery.Entry.parse(entry.encode()).equals(entry));
        }
        for(int n:new int[]{-1,0,9,10}) rejected(()->new BuildQueueRecovery.Plan(token,digest,n,2,true,false));
        for(String field:new String[]{"0210","9210","10210","-1210","8212","8410"})
            rejected(()->BuildQueueRecovery.Plan.parse(token+"/"+digest+"/"+field));
        System.out.println("PASS "+count+" worker count, memory/device caps, invalid ranges and canonical recovery journal cases");
    }
}
