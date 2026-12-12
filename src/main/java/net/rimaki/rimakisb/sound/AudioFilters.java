package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.config.SoundSettings;

/** Small per-playback PCM effects chain. Input is mono signed 16-bit at the voice sample rate. */
public final class AudioFilters {
    private static final int RATE = AudioResampler.getTargetSampleRate();
    private AudioFilters() {}

    public static short[] apply(short[] input, SoundSettings s) {
        if (input == null || s == null) return input;
        short[] data = input.clone();
        if (s.pitch) data = resample(data, 1.18); // intentionally brighter/higher pitch
        if (s.bassBoost) shelf(data, 180, 1.75, false);
        if (s.treble) shelf(data, 2600, 1.65, true);
        if (s.echo) delay(data, (int)(RATE * .23), .42, 1);
        if (s.reverb) {
            delay(data, (int)(RATE * .037), .25, 1);
            delay(data, (int)(RATE * .061), .18, 1);
            delay(data, (int)(RATE * .089), .12, 1);
        }
        if (s.distortion) for (int i=0;i<data.length;i++) {
            double v=data[i]/32768.0;
            data[i]=(short)Math.round(Math.tanh(v*3.2)*32767);
        }
        return data;
    }

    private static void delay(short[] data, int frames, double amount, int repeats) {
        for(int i=frames;i<data.length;i++) {
            double v=data[i];
            for(int r=1;r<=repeats&&i-frames*r>=0;r++) v+=data[i-frames*r]*amount;
            data[i]=(short)Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,Math.round(v)));
        }
    }

    // One-pole low/high shelf blend keeps the effect cheap and stable without native DSP resources.
    private static void shelf(short[] data,int cutoff,double gain,boolean high) {
        double a=Math.exp(-2*Math.PI*cutoff/RATE), low=0;
        for(int i=0;i<data.length;i++) {
            double x=data[i]; low=(1-a)*x+a*low;
            double y=high ? low+(x-low)*gain : low*gain+(x-low);
            data[i]=(short)Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,Math.round(y)));
        }
    }
    public static short[] resampleSpeed(short[] in, double ratio) {
        if (in == null || in.length == 0 || Math.abs(ratio - 1.0) < 0.001) return in;
        return resample(in, Math.max(0.25, Math.min(4.0, ratio)));
    }

    private static short[] resample(short[] in,double ratio) {
        short[] out=new short[Math.max(1,(int)(in.length/ratio))];
        for(int i=0;i<out.length;i++){double p=i*ratio;int a=Math.min(in.length-1,(int)p),b=Math.min(in.length-1,a+1);double f=p-a;out[i]=(short)Math.round(in[a]*(1-f)+in[b]*f);}
        return out;
    }
}
