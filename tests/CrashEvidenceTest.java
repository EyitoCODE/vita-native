package dev.vitanative.library;

/** Synthetic privacy regression fixture for final Android candidate review. */
public final class CrashEvidenceTest {
    public static void main(String[] args) throws Exception {
        String raw = "fatal /storage/emulated/0/private/secret-token\n"
                + "Vulkan error user@example.test password=private-credential\n"
                + "unsupported-instruction pc=0x12345678 profile=PrivateName\n";
        String safe = CrashEvidence.classify(raw);
        require(safe.contains("fatal/abort: 1") && safe.contains("Vulkan/device loss: 1")
                && safe.contains("unsupported instruction: 1"), "Expected only fixed category counts");
        for (String privateValue : new String[]{"private", "secret-token", "user@example.test",
                "password", "PrivateName", "0x12345678", "/storage"})
            require(!safe.contains(privateValue), "Sensitive content must not be copied");
        require(safe.equals("Redacted event counts (keyword matches, not diagnoses):\nfatal/abort: 1"
                + "\nerror/failure: 1\nunsupported instruction: 1\nVulkan/device loss: 1"),
                "Existing summaries remain byte-identical without known fractional records");
        String init = "gpu: experimental fractional COLOR-only request 1440x816 "
                + "(guest-visible DS and collapsed axes remain native)";
        String sample = "gpu-fractional-v1 actual=720x408 color_scenes=12 native_scenes=34 "
                + "allocation_fallbacks=2 f16_admitted=3 f16_native=4 f16_direct_hits=5 f16_view_fallbacks=6 "
                + "migrated_first=7 migrated_mid=8 rational_draws=9";
        String latest = sample.replace("720x408","1080x612").replace("rational_draws=9","rational_draws=123");
        String frac = CrashEvidence.classify(init+"\r\n"+sample+"\n"+latest+"\n"
                + "gpu: fractional native migration failed (fractional sampled axes unsupported)\n"
                + "gpu: experimental fractional exact guest sync failed; stopping guest\n");
        require(frac.contains("Initialization: accepted, requested 1440 x 816")
                && frac.contains("Latest reported internal display: 1080 x 612")
                && frac.contains("Admitted color scenes: 12") && frac.contains("Native scenes: 34")
                && frac.contains("Allocation fallbacks: 2") && frac.contains("F16 admitted: 3")
                && frac.contains("F16 native: 4") && frac.contains("F16 direct hits: 5")
                && frac.contains("F16 view fallbacks: 6") && frac.contains("First-draw migrations: 7")
                && frac.contains("Mid-scene migrations: 8") && frac.contains("Recorded fractional draws: 123")
                && frac.contains("Fractional error records (not crash count): 2"),
                "Known schema reconstructs latest cumulative values, not raw lines");
        require(!frac.contains("actual=") && !frac.contains("fractional sampled axes")
                && !frac.contains("guest-visible DS"), "No raw runtime messages are exported");
        String malformed = sample.replace("native_scenes=34", "native_scenes=99999999999999");
        for (String forged : new String[]{sample+" secret-token", "prefix "+sample,
                sample.replace("actual=720x408","actual=99999x408"),
                sample.replace("actual=720x408","actual=0x408"),
                sample.replace("native_scenes=34","native_scenes=-34"), malformed,
                sample.replace("native_scenes=34","native_scenes=٣٤"),
                sample.replace("f16_native=4", "f16_native=4 account=personal"),
                init.replace("1440x816","480x272"), init+" user@example.test",
                "gpu: fractional native retry still unsupported (private user@example.test)"}) {
            String rejected = CrashEvidence.classify(forged);
            require(!rejected.contains("Fractional trial") && !rejected.contains("secret-token")
                    && !rejected.contains("user@example.test") && !rejected.contains("99999999999999")
                    && !rejected.contains("account="), "Malformed or non-ASCII fractional record must not export");
        }
        require(CrashEvidence.classify(sample+"\n"+malformed).contains("Recorded fractional draws: 9"),
                "Malformed later record does not replace latest valid record");
        require(CrashEvidence.classify(sample).contains("Initialization: not in retained tail"),
                "Bounded tail does not imply init acceptance");
        require(CrashEvidence.classify(init+"\n"
                + "gpu: experimental fractional request unsupported; legacy integer rendering retained")
                .contains("Initialization: rejected; legacy integer rendering retained"),
                "Latest exact known rejection recorded without dimensions");
        // Exact Stage A schema from the independent native Vulkan fixture.
        String reasons = "gpu-fractional-reasons-v1 frame=60 scenes=21 color=3 private=1 guest=1 no_color=1 watch=1 fsr_debug=1 "
                + "guest_disabled=1 guest_unsupported=1 private_disabled=1 private_unsupported=1 ssao=2 msaa=1 layout=1 format=1 "
                + "bounds=1 alias=1 alloc=1 preload=1 other=0 migrate_private_write=0 migrate_visibility=1 migrate_axes=0 "
                + "migrate_program=0 migrate_pipeline=0 migrate_storage=0 migrate_ldst=0 migrate_other=0 migrate_ok=1 migrate_fail=0 retry_fail=0 fatal=0";
        String reasonReport=CrashEvidence.classify(reasons+"\r\n");
        require(reasonReport.contains("Reason sample frame: 60") && reasonReport.contains("Reason-counted scenes: 21")
                && reasonReport.contains("Admitted color-only scenes: 3") && reasonReport.contains("Admitted private-depth scenes: 1")
                && reasonReport.contains("Admitted guest-depth scenes: 1") && reasonReport.contains("Native: watched target: 1")
                && reasonReport.contains("Native: SSAO: 2") && reasonReport.contains("Native: preload: 1")
                && reasonReport.contains("Migration reason: visibility: 1") && reasonReport.contains("Completed migrations: 1")
                && reasonReport.contains("Fatal synchronization records: 0")
                && reasonReport.contains("no recognized events") && !reasonReport.contains("fatal/abort: 1")
                && !reasonReport.contains("gpu-fractional-reasons-v1") && !reasonReport.contains("migrate_visibility="),
                "Stage A reason schema reconstructed; numeric zeroes do not masquerade as generic errors");
        String terminal=reasons.replace("frame=60","frame=61").replace("migrate_ok=1","migrate_ok=0").replace("fatal=0","fatal=1");
        require(CrashEvidence.classify(terminal).contains("Reason sample frame: 61")
                && CrashEvidence.classify(terminal).contains("Fatal synchronization records: 1"),
                "Nested fatal permits a migration attempt without outcome");
        String failed=terminal.replace("migrate_fail=0","migrate_fail=1");
        require(CrashEvidence.classify(failed).contains("Failed migrations: 1"),"Completed fatal migration failure");
        String retry=reasons.replace("retry_fail=0","retry_fail=1").replace("fatal=0","fatal=1");
        require(CrashEvidence.classify(retry).contains("Failed native retries: 1"),"Retry failure after completed migration");
        String bigger=reasons.replace("frame=60","frame=100000000000").replace("scenes=21","scenes=190000000000");
        String[] keys={"color","private","guest","no_color","watch","fsr_debug","guest_disabled","guest_unsupported",
                "private_disabled","private_unsupported","ssao","msaa","layout","format","bounds","alias","alloc","preload","other"};
        for(String key:keys)bigger=bigger.replaceAll(" "+key+"=[0-9]+(?= )"," "+key+"=10000000000");
        require(bigger.length()>512&&bigger.length()<=1536&&CrashEvidence.classify(bigger).contains("Reason-counted scenes: 190000000000"),
                "Separate larger reason record bound, exact 64-bit arithmetic within cap");
        for(String forged:new String[]{reasons+" password=private-token",reasons+" ","prefix "+reasons,
                reasons.replace("frame=60","frame=060"),reasons.replace("frame=60","frame=1000000000000"),
                reasons.replace("frame=60","frame=-60"),reasons.replace("frame=60","frame=\u0666\u0660"),
                reasons.replace("frame=60 scenes=21","scenes=21 frame=60"),reasons.replace(" color=3"," guest=3"),
                reasons.replace(" color=3","  color=3"),reasons.replace(" color=3","\tcolor=3"),
                reasons.replace(" scenes=21"," scenes=20"),reasons.replace("migrate_ok=1","migrate_ok=2"),
                reasons.replace("migrate_ok=1","migrate_ok=0"),reasons.replace("migrate_fail=0","migrate_fail=1"),
                reasons.replace("retry_fail=0","retry_fail=1"),terminal.replace("migrate_visibility=1","migrate_visibility=2"),
                terminal.replace("retry_fail=0","retry_fail=1"),reasons.replace("fatal=0","fatal="+"1".repeat(1536)),
                reasons.substring(0,reasons.length()-2)}) {
            String rejected=CrashEvidence.classify(forged);
            require(!rejected.contains("Fractional admission and migration reasons")&&!rejected.contains("private-token"),"Reject malformed/oversize/inconsistent reason record");
        }
        String combined=CrashEvidence.classify(sample+"\n"+reasons+"\n"+terminal+"\n"+terminal+" secret-token");
        require(combined.contains("Recorded fractional draws: 9")&&combined.contains("Reason sample frame: 61")
                &&!combined.contains("Reason sample frame: 60")&&!combined.contains("secret-token"),"Old v1 and latest valid new sample retained independently");
        if(args.length==1){
            String actual=java.nio.file.Files.readString(java.nio.file.Path.of(args[0]));
            String found=actual.lines().filter(line->line.startsWith("gpu-fractional-reasons-v1 ")).findFirst().orElseThrow();
            require(found.equals(reasons)&&CrashEvidence.classify(found).equals(reasonReport),"Actual frozen native fixture row matches exact parser schema");
        }
        // Exercise the real bounded-tail file route used by Session logs,
        // including the one prior session kept by the runtime.
        var folder = java.nio.file.Files.createTempDirectory("vn-fractional-parser-");
        var current = folder.resolve("session.log");
        var previous = folder.resolve("session.prev.log");
        try {
            java.nio.file.Files.writeString(current, init+"\n"+"ignored-private-line\n".repeat(4000)+latest+"\n"+reasons+"\n"+terminal+"\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.writeString(previous, init+"\n"+sample+"\n"+reasons+"\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            String report = CrashEvidence.logSummary(folder.toFile(), 0);
            int earlier = report.indexOf("Previous runtime log");
            require(earlier > 0 && report.substring(0,earlier).contains("Initialization: not in retained tail")
                    && report.substring(0,earlier).contains("Recorded fractional draws: 123")
                    && report.substring(0,earlier).contains("Reason sample frame: 61")
                    && report.substring(earlier).contains("Initialization: accepted, requested 1440 x 816")
                    && report.substring(earlier).contains("Recorded fractional draws: 9")
                    && report.substring(earlier).contains("Reason sample frame: 60")
                    && !report.contains("ignored-private-line") && !report.contains(folder.toString()),
                    "Actual file route reports bounded current and previous, never raw tail/path");
        } finally {
            java.nio.file.Files.deleteIfExists(current);
            java.nio.file.Files.deleteIfExists(previous);
            java.nio.file.Files.deleteIfExists(folder);
        }
        require(CrashEvidence.exceptionKind(new IllegalStateException("private")).equals("invalid-state"),
                "Exception detail must be fixed category only");
        require(CrashEvidence.compact(-1).equals("--") && CrashEvidence.compact(0).equals("00")
                && CrashEvidence.compact(240).length() == 2 && CrashEvidence.compact(1296).equals("--"),
                "Compact settings fit and omit unknown values");
        String state = "PCSE00240|" + Long.MAX_VALUE + "|99|99|loading|" + "a".repeat(32)
                + "|" + "b".repeat(32) + "|" + CrashEvidence.compact(1295).repeat(8);
        require(state.getBytes(java.nio.charset.StandardCharsets.US_ASCII).length <= 128,
                "Process summary must fit with both recovery tokens");
        String marker="PCSE00240|56|2|3|loaded|"+"a".repeat(32)+"|"+"b".repeat(32)+"|"+"010203040u050601";
        String stop="PCSE00240 pid=123 time=1700000000 missing-call pc=0x12345678 thumb_bit=1 lr=0xabcdabcd";
        String kind=CrashEvidence.correlatedStopKind(stop,"PCSE00240",123,1700000001000L);
        require(kind.equals("missing-call")&&CrashEvidence.correlatedStopKind(stop,"PCSE00240",124,1700000001000L).isEmpty()
                &&CrashEvidence.correlatedStopKind(stop,"PCSE00240",123,1700000061000L).isEmpty(),"Exact process/time correlation");
        String crash=CrashEvidence.compatibilityExit(marker,"Native crash",11,512*1024,"private email",kind);
        require(crash.contains("Runtime libraries at exit: loaded")&&crash.contains("OS native exit status: 11")
                &&crash.contains("PSS: 512 MiB")&&crash.contains("frame cap FPS: 30")&&crash.contains("missing-call"),"Useful bounded crash context");
        for(String secret:new String[]{"a".repeat(32),"b".repeat(32),"0x12345678","pid=123","private email","1700000000"})
            require(!crash.contains(secret),"No private marker fields or raw output");
        require(CrashEvidence.compatibilityExit(marker+"|invalid","Native crash",11,0,"",kind).equals("No matching evidence"),"Invalid marker rejected");
        String java=CrashEvidence.compatibilityExit("PCSE00240|56|0|0|loading","Java crash",0,0,"\nJava failure category: invalid-state","");
        require(java.contains("loading")&&java.contains("invalid-state"),"Allowlisted java category only");
        require(!CrashEvidence.compatibilityExit(marker,"Java crash",0,0,"\nJava failure category: secret-token","").contains("secret-token"),"Reject arbitrary Java detail");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
