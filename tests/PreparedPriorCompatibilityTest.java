package dev.vitanative.library;
import java.nio.charset.StandardCharsets;
public final class PreparedPriorCompatibilityTest {
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),D="d".repeat(64),E="e".repeat(64),F="f".repeat(64),G="0".repeat(64),H="1".repeat(64);
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static void check(boolean v){if(!v)throw new AssertionError();}
    private static PreparedLaunchCompatibility parse(String current,String text){return PreparedLaunchCompatibility.parse(current,bytes(text));}
    public static void main(String[]args)throws Exception{
        String prefix="prepared-launch-prior-v1\ncurrent "+C+"\npair "+D+"\nnative "+E+"\n";
        String two=prefix+"prior "+A+"\nprior "+B+"\n";
        var accepted=parse(C,two);check(accepted.permitsPrior(A)&&accepted.permitsPrior(B)&&!accepted.permitsPrior(C)&&!accepted.permitsPrior(D)&&!accepted.permitsPrior(null));
        check(parse(C,prefix+"prior "+A+"\n").permitsPrior(A));
        String three=two+"prior "+D+"\n";
        check(bytes(three).length==453);
        check(parse(C,three).permitsPrior(A)&&parse(C,three).permitsPrior(B)&&parse(C,three).permitsPrior(D));
        check(!parse(C,three).permitsPrior(C)&&!parse(C,three).permitsPrior(E));
        String four=three+"prior "+E+"\n";
        check(bytes(four).length==524);
        var max=parse(C,four);
        check(max.permitsPrior(A)&&max.permitsPrior(B)&&max.permitsPrior(D)&&max.permitsPrior(E));
        check(!max.permitsPrior(C)&&!max.permitsPrior(F));
        String five=four+"prior "+F+"\n";
        check(bytes(five).length==595);
        var full=parse(C,five);
        check(full.permitsPrior(A)&&full.permitsPrior(B)&&full.permitsPrior(D)&&full.permitsPrior(E)&&full.permitsPrior(F));
        check(!full.permitsPrior(C)&&!full.permitsPrior(G));
        String six=prefix+"prior "+G+"\n"+five.substring(prefix.length());
        check(bytes(six).length==666);
        var all=parse(C,six);
        check(all.permitsPrior(G)&&all.permitsPrior(A)&&all.permitsPrior(B)&&all.permitsPrior(D)&&all.permitsPrior(E)&&all.permitsPrior(F));
        check(!all.permitsPrior(C)&&!all.permitsPrior(H));
        String seven=prefix+"prior "+G+"\nprior "+H+"\n"+five.substring(prefix.length());
        check(!parse(C,seven).permitsPrior(A));
        check(!parse(C,six+"x").permitsPrior(A));
        for(String bad:new String[]{two+"\n",two.replace("current "+C,"current "+B),two.replace("pair "+D,"pair x"),two.replace("native "+E,"native x"),
                prefix+"prior "+B+"\nprior "+A+"\n",prefix+"prior "+A+"\nprior "+A+"\n",prefix+"prior "+C+"\n",prefix,
                seven,six.replace("prior "+G+"\n","prior "+A+"\n"),five+"prior "+F+"\n",three+"prior "+D+"\n",three+"prior "+C+"\n",two.replace("\n","\r\n"),two.substring(0,two.length()-1),"a".repeat(667)}){
            check(!parse(C,bad).permitsPrior(A)&&!parse(C,bad).permitsPrior(B));
        }
        check(!parse(null,two).permitsPrior(A)&&!parse(B,two).permitsPrior(A));
        var old=new PreparedPlay.Edition("PCSE99996","01.00",1,A);
        check(!PreparedPlay.matchesInstall(old,2,C)&&PreparedPlay.matchesInstall(old,2,A));
        var root=java.nio.file.Files.createTempDirectory("prior-warning-store-");
        try {
            check(!PreparedWarningAcknowledgements.contains(root,A));
            check(!PreparedWarningAcknowledgements.record(root,"../file"));
            check(PreparedWarningAcknowledgements.record(root,A)&&PreparedWarningAcknowledgements.contains(root,A));
            check(!PreparedWarningAcknowledgements.contains(root,B));
            check(PreparedWarningAcknowledgements.record(root,A)); // exact same acknowledgement, no new record
            var path=root.resolve("older-prepared-acknowledgements-v1").resolve(A);
            java.nio.file.Files.writeString(path,"1\n"+B+"\n");
            check(!PreparedWarningAcknowledgements.contains(root,A)&&!PreparedWarningAcknowledgements.record(root,A));
            check(java.nio.file.Files.readString(path).equals("1\n"+B+"\n"));
            check(PreparedWarningAcknowledgements.record(root,C));
            check(PreparedWarningAcknowledgements.contains(root,C));
        } finally {
            try(var paths=java.nio.file.Files.walk(root)){
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))
                    java.nio.file.Files.delete(path);
            }
        }
        System.out.println("PreparedPriorCompatibilityTest PASS");
    }
}
