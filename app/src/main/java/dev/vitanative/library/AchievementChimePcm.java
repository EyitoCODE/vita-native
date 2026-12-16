package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Bounded local WAV decoding and the private launcher/native wire format. */
final class AchievementChimePcm {
    static final int RATE = 48000, MAX_FRAMES = RATE, PEAK = 5500;
    static final int CONFIG_MAX = 8 + MAX_FRAMES * 2;
    static final int WAV_MAX = 512 * 1024;
    private static final int MAGIC = 0x31435456; // "VTC1", followed by little-endian frame count
    private AchievementChimePcm() {}

    /** Zero frames means mute. Null (missing or invalid file) is handled as built-in by the caller. */
    static byte[] encode(short[] pcm) {
        if (pcm.length > MAX_FRAMES) throw new IllegalArgumentException("Too many sound samples");
        ByteBuffer b = ByteBuffer.allocate(8 + 2 * pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC).putInt(pcm.length);
        for (short s : pcm) b.putShort(s);
        return b.array();
    }

    static short[] decode(InputStream input) throws IOException {
        byte[] raw = StreamReads.read(input, CONFIG_MAX + 1);
        if (raw.length < 8 || raw.length > CONFIG_MAX) throw format();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != MAGIC) throw format();
        int count = b.getInt();
        if (count < 0 || count > MAX_FRAMES || raw.length != 8 + 2 * count) throw format();
        short[] pcm = new short[count];
        for (int i = 0; i < count; i++) {
            pcm[i] = b.getShort();
            if (Math.abs((int) pcm[i]) > PEAK) throw format();
        }
        return pcm;
    }

    static short[] wav(InputStream input) throws IOException {
        byte[] raw = StreamReads.read(input, WAV_MAX + 1);
        if (raw.length < 44 || raw.length > WAV_MAX) throw unsupported();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != 0x46464952 || b.getInt(8) != 0x45564157
                || Integer.toUnsignedLong(b.getInt(4)) + 8 != raw.length) throw unsupported();
        int rate = 0, channels = 0, offset = -1, size = 0;
        int pos = 12;
        while (pos < raw.length) {
            if (raw.length - pos < 8) throw unsupported();
            int id = b.getInt(pos);
            long length = Integer.toUnsignedLong(b.getInt(pos + 4));
            pos += 8;
            long end = pos + length + (length & 1);
            if (end > raw.length) throw unsupported();
            if (id == 0x20746d66) { // fmt
                if (rate != 0 || length < 16 || b.getShort(pos) != 1) throw unsupported();
                channels = b.getShort(pos + 2);
                rate = b.getInt(pos + 4);
                if (channels < 1 || channels > 2 || rate < 8000 || rate > 96000 || b.getShort(pos + 14) != 16
                        || b.getShort(pos + 12) != 2 * channels || b.getInt(pos + 8) != 2 * channels * rate)
                    throw unsupported();
            } else if (id == 0x61746164) { // data
                if (offset >= 0) throw unsupported();
                offset = pos;
                size = (int) length;
            }
            pos = (int) end;
        }
        if (rate == 0 || offset < 0 || size % (2 * channels) != 0) throw unsupported();
        int frames = size / (2 * channels);
        if (frames < rate / 50 || frames > rate) throw unsupported();
        int[] mono = new int[frames];
        long total = 0;
        for (int i = 0; i < frames; i++) {
            int idx = offset + 2 * channels * i;
            mono[i] = channels == 1 ? b.getShort(idx) : (b.getShort(idx) + b.getShort(idx + 2)) / 2;
            total += mono[i];
        }
        int dc = (int) (total / frames), peak = 0;
        for (int s : mono) peak = Math.max(peak, Math.abs(s - dc));
        if (peak < 4) throw new IOException("This WAV has no audible signal after conversion to mono.");
        double gain = Math.min(1.0, (double) PEAK / peak);
        int target = (int) ((long) frames * RATE / rate);
        short[] pcm = new short[target];
        int fade = Math.min(240, target / 4);
        for (int i = 0; i < target; i++) {
            long source = (long) i * rate;
            int index = (int) (source / RATE);
            double blend = (double) (source % RATE) / RATE;
            double sample = mono[index] * (1 - blend)
                    + mono[Math.min(frames - 1, index + 1)] * blend - dc;
            double edge = Math.min(1.0, ((double) Math.min(i, target - i - 1)) / fade);
            pcm[i] = (short) Math.round(sample * gain * edge);
        }
        return pcm;
    }

    /** Match the original stock synthesized cue without opening native gameplay for a preview. */
    static short[] builtIn() {
        short[] out = new short[10800];
        int[] onset = {0, 2304, 4608};
        double[] frequency = {659.255, 880, 1174.659};
        for (int i = 0; i < out.length; i++) {
            double mix = 0;
            for (int note = 0; note < onset.length; note++) {
                int age = i - onset[note], length = note == 2 ? 6192 : 4320;
                if (age < 0 || age >= length) continue;
                double decay = 1.0 - (double) age / length;
                double phase = 2 * Math.PI * frequency[note] * age / RATE;
                mix += (Math.sin(phase) + .14 * Math.sin(2 * phase)) * Math.min(1, age / 288.0) * decay * decay;
            }
            out[i] = (short) (mix * 4200);
        }
        return out;
    }

    private static IOException unsupported() {
        return new IOException("Choose a 16-bit PCM WAV (mono or stereo, 8–96 kHz, 0.02 to 1 second).");
    }

    private static IOException format() {
        return new IOException("Invalid achievement sound file.");
    }
}
