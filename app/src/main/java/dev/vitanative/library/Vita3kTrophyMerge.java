package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;

/** Bounded read-only parser for the documented Vita3K writer; Vita Native is the only output format. */
final class Vita3kTrophyMerge {
    static final String SET = "[A-Za-z0-9]{9}_[0-9]{2}";
    static final int SOURCE_BYTES = 1648, NATIVE_BYTES = 1044, IDS = 128;
    static final long RTC_EPOCH = 62135596800000000L, MIN_SECONDS = 1324080000L; // Vita launch day
    record Definition(int grade, boolean hidden) {}
    record Merge(byte[] nativeBytes, int added, int duplicates, int withoutDates, int earlierDates) {
        boolean changed() { return added != 0 || earlierDates != 0; }
    }

    static Merge preview(byte[] source, byte[] nativeData, Map<Integer, Definition> definitions, long now)
            throws IOException {
        if (source.length != SOURCE_BYTES || definitions.isEmpty()) throw invalid();
        var dat = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
        if (dat.getInt() != 0x12d5819a) throw invalid();
        BitSet earned = BitSet.valueOf(Arrays.copyOfRange(source, 4, 20));
        BitSet hidden = BitSet.valueOf(Arrays.copyOfRange(source, 20, 36));
        int groups = dat.getInt(36), count = dat.getInt(40), platinum = dat.getInt(44);
        if (groups < 0 || groups >= 16 || count != definitions.size()) throw invalid();
        int sum = 0;
        for (int group = 0; group < 16; group++) {
            int n = dat.getInt(48 + group * 4);
            if (n < 0 || n > count) throw invalid();
            sum += n;
        }
        if (sum != count) throw invalid();
        boolean hasPlatinum = false;
        for (int id = 0; id < IDS; id++) {
            Definition definition = definitions.get(id);
            int grade = dat.getInt(1136 + id * 4);
            if (definition == null) {
                if (grade != 0 || hidden.get(id) || earned.get(id)) throw invalid();
            } else {
                if (grade < 1 || grade > 4 || grade != definition.grade() || hidden.get(id) != definition.hidden()) throw invalid();
                if (grade == 1) {
                    if (hasPlatinum || platinum != id) throw invalid();
                    hasPlatinum = true;
                }
            }
        }
        if (!hasPlatinum && platinum != -1) throw invalid();
        if (nativeData != null && (nativeData.length != NATIVE_BYTES || nativeData[0] != 'N' ||
                nativeData[1] != 'T' || nativeData[2] != 'R' || nativeData[3] != '1'))
            throw new IOException("Existing Vita Native trophy data is unreadable and was preserved.");
        byte[] output = nativeData == null ? new byte[NATIVE_BYTES] : nativeData.clone();
        output[0] = 'N'; output[1] = 'T'; output[2] = 'R'; output[3] = '1';
        var ticks = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN);
        int added = 0, duplicates = 0, withoutDates = 0, earlierDates = 0;
        for (int id = earned.nextSetBit(0); id >= 0; id = earned.nextSetBit(id + 1)) {
            int flag = 4 + id / 8, offset = 20 + id * 8;
            long seconds = dat.getLong(112 + id * 8);
            long imported = seconds >= MIN_SECONDS && seconds <= now ? RTC_EPOCH + seconds * 1000000 : 0;
            if ((output[flag] & 1 << (id % 8)) != 0) {
                duplicates++;
                long previous = ticks.getLong(offset);
                if (imported != 0 && (!validTicks(previous,now)||imported + 999999 < previous)) {
                    // The source only stores seconds. Do not replace a native value from the same second.
                    earlierDates++;
                    ticks.putLong(offset, imported);
                }
            } else {
                added++;
                if (imported == 0) withoutDates++;
                output[flag] |= (byte)(1 << (id % 8));
                ticks.putLong(offset, imported);
            }
        }
        return new Merge(output, added, duplicates, withoutDates, earlierDates);
    }

    private static boolean validTicks(long ticks,long now){
        return ticks>=RTC_EPOCH+MIN_SECONDS*1_000_000L&&ticks<=RTC_EPOCH+now*1_000_000L+999999;
    }
    static Merge previewNative(byte[] source,byte[] nativeData,Map<Integer,Definition> definitions,long now) throws IOException{
        if(!validNative(source)||definitions.isEmpty()||nativeData!=null&&!validNative(nativeData))throw invalid();
        var earned=BitSet.valueOf(Arrays.copyOfRange(source,4,20));
        for(int id=earned.nextSetBit(0);id>=0;id=earned.nextSetBit(id+1))if(!definitions.containsKey(id))throw invalid();
        byte[] output=nativeData==null?new byte[NATIVE_BYTES]:nativeData.clone();
        output[0]='N';output[1]='T';output[2]='R';output[3]='1';
        var in=ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
        var out=ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN);
        int added=0,duplicates=0,unknown=0,earlier=0;
        for(int id=earned.nextSetBit(0);id>=0;id=earned.nextSetBit(id+1)){
            int flag=4+id/8,offset=20+id*8;
            long imported=in.getLong(offset);if(!validTicks(imported,now))imported=0;
            if((output[flag]&(1<<(id%8)))!=0){
                duplicates++;long previous=out.getLong(offset);
                if(imported!=0&&(!validTicks(previous,now)||imported<previous)){out.putLong(offset,imported);earlier++;}
            }else{
                added++;if(imported==0)unknown++;
                output[flag]|=(byte)(1<<(id%8));out.putLong(offset,imported);
            }
        }
        return new Merge(output,added,duplicates,unknown,earlier);
    }
    private static boolean validNative(byte[] data){
        return data!=null&&data.length==NATIVE_BYTES&&data[0]=='N'&&data[1]=='T'&&data[2]=='R'&&data[3]=='1';
    }

    private static IOException invalid() {
        return new IOException("Unsupported trophy data or the source does not match the installed trophy set.");
    }
}
