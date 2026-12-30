package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Early metadata-only hint for the existing licensed base-package flow.
 * Reads neither the key field nor the remaining license bytes. The installer
 * remains responsible for parsing/validating the actual local license and input. */
final class PkgLicenseIdentity {
    private PkgLicenseIdentity() {}
    // Existing packaged vitadecrypt.rif.licence_bytes accepts the first
    // 512-byte record of either binary size, and a short zRIF text form.
    private static final int RIF_BYTES=512, CONTENT_OFFSET=16, CONTENT_BYTES=48;
    private static final long MAX_BYTES=8192; // Existing LicensedPkgInput staging cap.

    enum Result {
        MATCH(true, "The package and license metadata match. The installer still checks the actual license and files."),
        TITLE_ONLY(true, "The title matches, but this package does not expose an exact content ID. The installer will check it."),
        DEFERRED_TEXT(true, "This short document may be an accepted text license. Its identity has not been checked; the installer will validate it."),
        DEFERRED_SIZE(true, "The document provider did not report its size. Its license identity has not been checked; the installer will validate it."),
        WRONG_TITLE(false, "The selected license is for a different game. Choose the original license for this package."),
        WRONG_EDITION(false, "The selected license metadata differs from the selected package. Choose the matching base-game license, not another edition or DLC license."),
        MALFORMED(false, "The selected document has an invalid binary license size or metadata. Choose the original .rif or work.bin."),
        OVERSIZE(false, "This document exceeds the existing license size limit. Choose the original .rif or work.bin."),
        UNREADABLE(false, "Android could not read the selected license metadata. Reconnect its storage or choose the file again.");
        final boolean canReview;
        final String detail;
        Result(boolean canReview,String detail){this.canReview=canReview;this.detail=detail;}
    }

    // Opaque URI/snapshot identities are compared in memory; never logged or persisted as part of a review.
    record Selection<T>(T pkg,T license,String profile,String title,String revision,String contentId,
                        Object previous,Object upgrade,Object recovery) {}
    record Review<T>(Selection<T> selection,String filename,Result result) {}
    static boolean current(Selection<?> reviewed,Selection<?> now) { return reviewed!=null && reviewed.equals(now); }

    static Result metadata(long length, InputStream input, String expectedTitle, String expectedContent) throws IOException {
        if (length < 0) return Result.DEFERRED_SIZE;
        if (length > MAX_BYTES) return Result.OVERSIZE;
        if (length == 0 || length > RIF_BYTES && length != 2L*RIF_BYTES) return Result.MALFORMED;
        // The existing worker accepts an encoded text form below 512 bytes.
        // Do not decode it or claim that it is valid; leave all parsing to the installer.
        if (length < RIF_BYTES) return Result.DEFERRED_TEXT;
        if (input==null) return Result.UNREADABLE;
        long remaining=CONTENT_OFFSET;
        while (remaining>0) {
            long skipped=input.skip(remaining);
            if (skipped<=0 || skipped>remaining) return Result.UNREADABLE;
            remaining-=skipped;
        }
        byte[] field=StreamReads.read(input,CONTENT_BYTES);
        if (field.length!=CONTENT_BYTES) return Result.MALFORMED;
        int end=field.length;
        while(end>0 && field[end-1]==0)end--;
        if(end<16)return Result.MALFORMED;
        for(int i=0;i<end;i++)if(field[i]<0x21 || field[i]>0x7e)return Result.MALFORMED;
        String content=new String(field,0,end,StandardCharsets.US_ASCII);
        String title=content.substring(7,16);
        if(!title.matches("PCS[A-I][0-9]{5}"))return Result.MALFORMED;
        if(!title.equals(expectedTitle))return Result.WRONG_TITLE;
        // Use the same exact-content comparison as the actual installer when present;
        // do not infer revision or DLC type from a filename or guessed suffix.
        if(expectedContent==null || expectedContent.isEmpty())return Result.TITLE_ONLY;
        return content.equals(expectedContent)?Result.MATCH:Result.WRONG_EDITION;
    }
    static boolean needsBinaryMetadata(long length) { return length==RIF_BYTES || length==2L*RIF_BYTES; }
}
