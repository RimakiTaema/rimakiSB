package net.rimaki.rimakisb.sound;

import javax.sound.sampled.*;
import com.radiomod.mp3.Mp3Decoder;
import com.radiomod.mp3.Mp3FrameInfo;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AudioDecoder {
    private AudioDecoder() {}

    public static DecodedAudio decode(Path file) throws IOException, UnsupportedAudioFileException {
        String name = file.getFileName().toString().toLowerCase();
        if (name.endsWith(".ogg")) {
            return decodeOgg(file);
        } else if (name.endsWith(".wav")) {
            return decodeWav(file);
        } else if (name.endsWith(".mp3")) {
            return decodeMp3(file);
        }
        throw new UnsupportedAudioFileException("Unsupported format: " + file);
    }

    private static DecodedAudio decodeOgg(Path file) throws IOException, UnsupportedAudioFileException {
        byte[] encoded = Files.readAllBytes(file);
        java.nio.ByteBuffer input = MemoryUtil.memAlloc(encoded.length);
        long decoder = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            input.put(encoded).flip();
            java.nio.IntBuffer error = stack.mallocInt(1);
            decoder = STBVorbis.stb_vorbis_open_memory(input, error, null);
            if (decoder == 0) {
                throw new UnsupportedAudioFileException("Invalid or unsupported OGG Vorbis stream");
            }
            org.lwjgl.stb.STBVorbisInfo info=org.lwjgl.stb.STBVorbisInfo.malloc(stack);
            STBVorbis.stb_vorbis_get_info(decoder,info);
            int channels=info.channels(),sampleRate=info.sample_rate();
            if(channels<1||channels>2||sampleRate<1)throw new UnsupportedAudioFileException("Unsupported OGG channel layout");
            java.nio.ShortBuffer frame=MemoryUtil.memAllocShort(4096*channels);
            ByteArrayOutputStream pcm=new ByteArrayOutputStream();
            try{
                int samples;
                while((samples=STBVorbis.stb_vorbis_get_samples_short_interleaved(decoder,channels,frame))>0){
                    int values=samples*channels;
                    for(int i=0;i<values;i++){short sample=frame.get(i);pcm.write(sample&0xff);pcm.write((sample>>>8)&0xff);}
                    frame.clear();
                }
            }finally{
                MemoryUtil.memFree(frame);
            }
            if(pcm.size()==0)throw new UnsupportedAudioFileException("OGG Vorbis stream contains no samples");
            return new DecodedAudio(pcm.toByteArray(),sampleRate,channels,16);
        } finally {
            if(decoder!=0)STBVorbis.stb_vorbis_close(decoder);
            MemoryUtil.memFree(input);
        }
    }

    private static DecodedAudio decodeWav(Path file) throws IOException, UnsupportedAudioFileException {
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(file.toFile())) {
            AudioInputStream ais = raw;
            AudioFormat format = ais.getFormat();
            if (format.getEncoding() != AudioFormat.Encoding.PCM_SIGNED) {
                ais = AudioSystem.getAudioInputStream(AudioFormat.Encoding.PCM_SIGNED, raw);
                format = ais.getFormat();
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = ais.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            if (ais != raw) ais.close();
            return new DecodedAudio(baos.toByteArray(), (int) format.getSampleRate(), format.getChannels(), format.getSampleSizeInBits());
        }
    }

    private static DecodedAudio decodeMp3(Path file) throws IOException, UnsupportedAudioFileException {
        byte[] encoded = Files.readAllBytes(file);
        Mp3Decoder decoder = new Mp3Decoder();
        Mp3FrameInfo info = new Mp3FrameInfo();
        float[] frame = new float[Mp3Decoder.MAX_SAMPLES_PER_FRAME];
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        int offset = 0, sampleRate = 0, channels = 0;
        while (offset < encoded.length) {
            int samples = decoder.decodeFrame(encoded, offset, encoded.length - offset, frame, info);
            if (info.frameBytes <= 0) break;
            offset += info.frameBytes;
            if (samples <= 0) continue; // ID3/tag data or a frame without a valid bit reservoir.
            if (sampleRate != 0 && (sampleRate != info.hz || channels != info.channels)) {
                throw new UnsupportedAudioFileException("MP3 stream changes format mid-file");
            }
            sampleRate = info.hz;
            channels = info.channels;
            short[] decoded = new short[samples * channels];
            Mp3Decoder.toPcm16(frame, decoded, decoded.length);
            for (short value : decoded) {
                pcm.write(value & 0xff);
                pcm.write((value >>> 8) & 0xff);
            }
        }
        if (sampleRate == 0 || channels == 0 || pcm.size() == 0) {
            throw new UnsupportedAudioFileException("No decodable MP3 frames in " + file.getFileName());
        }
        return new DecodedAudio(pcm.toByteArray(), sampleRate, channels, 16);
    }

    public static final class DecodedAudio {
        public final byte[] pcmData;
        public final int sampleRate;
        public final int channels;
        public final int bitsPerSample;

        public DecodedAudio(byte[] pcmData, int sampleRate, int channels, int bitsPerSample) {
            this.pcmData = pcmData;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.bitsPerSample = bitsPerSample;
        }

        public short[] toShortArray() {
            if (bitsPerSample == 16) {
                ByteBuffer bb = ByteBuffer.wrap(pcmData).order(ByteOrder.LITTLE_ENDIAN);
                short[] shorts = new short[pcmData.length / 2];
                bb.asShortBuffer().get(shorts);
                return shorts;
            } else if (bitsPerSample == 8) {
                short[] shorts = new short[pcmData.length];
                for (int i = 0; i < pcmData.length; i++) {
                    shorts[i] = (short) ((pcmData[i] ^ 0x80) << 8);
                }
                return shorts;
            }
            throw new IllegalStateException("Unsupported bit depth: " + bitsPerSample);
        }

        public int getFrameCount() {
            return pcmData.length / (channels * (bitsPerSample / 8));
        }

        public double getDurationSeconds() {
            return (double) getFrameCount() / sampleRate;
        }
    }
}
