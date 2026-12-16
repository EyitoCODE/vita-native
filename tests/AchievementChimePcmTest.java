package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

public final class AchievementChimePcmTest {
    static byte[] wave(int rate, int channels, int frames, int type, boolean phaseCancel) {
        ByteBuffer b = ByteBuffer.allocate(44 + frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(b.capacity() - 8).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) type).putShort((short) channels)
                .putInt(rate).putInt(rate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
        b.putInt(0x61746164).putInt(frames * channels * 2);
        for (int i = 0; i < frames; i++) {
            short sample = (short) (6000 + 20000 * Math.sin(2 * Math.PI * 600 * i / rate));
            b.putShort(sample);
            if (channels == 2) b.putShort(phaseCancel ? (short) -sample : sample);
        }
        return b.array();
    }

    static ByteArrayInputStream stream(byte[] bytes) { return new ByteArrayInputStream(bytes); }

    static void rejected(byte[] raw, boolean stored) throws IOException {
        try {
            if (stored) AchievementChimePcm.decode(stream(raw));
            else AchievementChimePcm.wav(stream(raw));
            throw new AssertionError("Malformed or unsupported audio accepted");
        } catch (IOException expected) {}
    }

    public static void main(String[] args) throws IOException {
        for (int rate : new int[]{8000, 44100, 48000, 96000})
            for (int channels : new int[]{1, 2}) {
                short[] pcm = AchievementChimePcm.wav(stream(wave(rate, channels, rate, 1, false)));
                assert pcm.length == 48000 && pcm[0] == 0 && pcm[pcm.length - 1] == 0;
                int peak = 0;
                for (short v : pcm) peak = Math.max(peak, Math.abs((int) v));
                assert peak <= AchievementChimePcm.PEAK && peak >= 5000;
                assert Arrays.equals(pcm, AchievementChimePcm.decode(stream(AchievementChimePcm.encode(pcm))));
            }
        byte[] good = wave(44100, 2, 4410, 1, false);
        var shortReads = new ByteArrayInputStream(good) {
            @Override public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 7));
            }
        };
        assert AchievementChimePcm.wav(shortReads).length == 4800;
        rejected(wave(48000, 2, 48001, 1, false), false); // duration
        rejected(wave(48000, 2, 4800, 3, false), false); // not PCM
        rejected(wave(48000, 2, 4800, 1, true), false); // silent mono while sides cancel
        rejected(Arrays.copyOf(good, good.length - 3), false); // truncation
        rejected(new byte[AchievementChimePcm.WAV_MAX + 1], false);
        good[40] = -1; good[41] = -1; good[42] = -1; good[43] = -1; // overflowing chunk size
        rejected(good, false);
        rejected(AchievementChimePcm.encode(new short[]{6000}), true);
        rejected(new byte[]{1,2,3}, true);
        assert AchievementChimePcm.decode(stream(AchievementChimePcm.encode(new short[0]))).length == 0;
        var stock = AchievementChimePcm.builtIn();
        assert stock.length == 10800 && stock[0] == 0 && stock[stock.length - 1] == 0;
        System.out.println("WAV conversion, provider short reads, malformed/oversize refusal, mute and stock preview: PASS");
    }
}
