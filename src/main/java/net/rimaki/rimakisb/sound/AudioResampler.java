package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.util.AudioUtil;

public final class AudioResampler {
    private static final int TARGET_SAMPLE_RATE = 48000;
    private static final int TARGET_CHANNELS = 1;
    private static final int FRAME_SIZE = 960; // 20ms at 48kHz

    private AudioResampler() {}

    public static short[] resampleToVoiceFormat(short[] input, int sampleRate, int channels) {
        short[] mono = AudioUtil.toMono(input, channels);
        short[] resampled = AudioUtil.resample(mono, sampleRate, TARGET_SAMPLE_RATE);
        return resampled;
    }

    public static short[][] splitIntoFrames(short[] pcm) {
        int frameCount = (pcm.length + FRAME_SIZE - 1) / FRAME_SIZE;
        short[][] frames = new short[frameCount][];
        for (int i = 0; i < frameCount; i++) {
            int start = i * FRAME_SIZE;
            int end = Math.min(start + FRAME_SIZE, pcm.length);
            short[] frame = new short[FRAME_SIZE];
            System.arraycopy(pcm, start, frame, 0, end - start);
            frames[i] = frame;
        }
        return frames;
    }

    public static short[] ensureFrame(short[] frame) {
        return AudioUtil.ensureFrameSize(frame, FRAME_SIZE);
    }

    public static int getFrameSize() {
        return FRAME_SIZE;
    }

    public static int getTargetSampleRate() {
        return TARGET_SAMPLE_RATE;
    }
}