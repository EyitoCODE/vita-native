package dev.vitanative.library;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class ShaderCacheIdentityTest {
    private static void check(boolean result) {
        if (!result) throw new AssertionError();
    }
    public static void main(String[] args) {
        String a = "a".repeat(64), b = "b".repeat(64);
        check(a.equals(ShaderCacheIdentity.parse((a + "\n").getBytes(StandardCharsets.US_ASCII))));
        for (String bad : new String[]{a, a+"\r\n", a+"\nextra", "A".repeat(64)+"\n", "../"+a+"\n", a+" "})
            check(ShaderCacheIdentity.parse(bad.getBytes(StandardCharsets.US_ASCII)) == null);
        check(ShaderCacheIdentity.parse(new byte[65]) == null);
        byte[] data = new byte[32];
        String scope = ShaderCacheIdentity.scope("01.00", data);
        check(scope.matches("[a-f0-9]{64}"));
        check(!scope.equals(ShaderCacheIdentity.scope("01.01", data)));
        check(!scope.equals(ShaderCacheIdentity.scope("1.0", data)));
        data[31] = 1;
        String other = ShaderCacheIdentity.scope("01.00", data);
        check(!scope.equals(other));
        check(ShaderCacheIdentity.scope("bad", data) == null);
        check(ShaderCacheIdentity.scope("01.00", new byte[31]) == null);
        String current = ShaderCacheIdentity.archiveName(a, scope);
        check(!ShaderCacheIdentity.prior(current, a, scope));
        check(ShaderCacheIdentity.prior(ShaderCacheIdentity.archiveName(b, scope), a, scope));
        check(!ShaderCacheIdentity.prior(ShaderCacheIdentity.archiveName(b, other), a, scope));
        check(!ShaderCacheIdentity.prior(ShaderCacheIdentity.archiveName(b, null), a, scope));
        check(ShaderCacheIdentity.prior("spirv-1234567890.bin", a, scope));
        check(!ShaderCacheIdentity.prior("spirv-1234567890.bin.tmp", a, scope));
        check(!ShaderCacheIdentity.prior("../spirv-123.bin", a, scope));
        check(!ShaderCacheIdentity.prior("spirv-123.bin", a, null));
        check(!ShaderCacheIdentity.offerIdentity(a,scope).equals(ShaderCacheIdentity.offerIdentity(b,scope)));
        check(!ShaderCacheIdentity.offerIdentity(a,scope).equals(ShaderCacheIdentity.offerIdentity(a,other)));
        check(ShaderCacheIdentity.offerIdentity(a,scope).matches("[a-f0-9]{64}"));
        System.out.println("Shader identity, scope, prior archive classification and strict marker PASS");
    }
}
