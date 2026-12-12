package net.rimaki.rimakisb.util;

public final class AudioUtil {
    private AudioUtil() {}

    public static void applyVolume(short[] buffer, float volume) {
        if (volume == 1.0f) return;
        float gain = Math.max(0.0f, Math.min(2.0f, volume));
        for (int i = 0; i < buffer.length; i++) {
            int sample = (int) (buffer[i] * gain);
            buffer[i] = (short) Math.max(-32768, Math.min(32767, sample));
        }
    }

    public static void mixInto(short[] dest, short[] src, float srcVolume) {
        float gain = Math.max(0.0f, Math.min(2.0f, srcVolume));
        for (int i = 0; i < dest.length && i < src.length; i++) {
            int mixed = dest[i] + (int) (src[i] * gain);
            dest[i] = (short) Math.max(-32768, Math.min(32767, mixed));
        }
    }

    public static void softLimiter(short[] buffer) {
        for (int i = 0; i < buffer.length; i++) {
            float f = buffer[i] / 32768.0f;
            f = (float) Math.tanh(f * 1.5);
            buffer[i] = (short) (f * 32767.0f);
        }
    }

    public static float computeRms(short[] buffer) {
        long sum = 0;
        for (short s : buffer) {
            sum += (long) s * s;
        }
        return (float) Math.sqrt(sum / (double) buffer.length) / 32768.0f;
    }

    public static short[] resample(short[] input, int inRate, int outRate) {
        if (inRate == outRate) return input;
        int outLen = (int) Math.round(input.length * (double) outRate / inRate);
        short[] output = new short[outLen];
        double ratio = (double) inRate / outRate;
        for (int i = 0; i < outLen; i++) {
            double srcPos = i * ratio;
            int idx = (int) srcPos;
            double frac = srcPos - idx;
            if (idx + 1 < input.length) {
                int val = (int) (input[idx] * (1 - frac) + input[idx + 1] * frac);
                output[i] = (short) Math.max(-32768, Math.min(32767, val));
            } else if (idx < input.length) {
                output[i] = input[idx];
            }
        }
        return output;
    }

    public static short[] toMono(short[] input, int channels) {
        if (channels == 1) return input;
        int frameCount = input.length / channels;
        short[] output = new short[frameCount];
        for (int i = 0; i < frameCount; i++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += input[i * channels + c];
            }
            output[i] = (short) Math.max(-32768, Math.min(32767, sum / channels));
        }
        return output;
    }

    public static short[] ensureFrameSize(short[] buffer, int frameSize) {
        if (buffer.length == frameSize) return buffer;
        short[] result = new short[frameSize];
        System.arraycopy(buffer, 0, result, 0, Math.min(buffer.length, frameSize));
        return result;
    }
}