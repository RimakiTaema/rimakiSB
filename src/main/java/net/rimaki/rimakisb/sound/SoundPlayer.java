package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.config.ConfigManager;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** One asynchronous PCM mixer and output line. Minecraft's registered-sound engine is not used. */
public final class SoundPlayer {
    private static final int MIX_FRAMES = 480; // 10 ms at 48 kHz
    private static final int MAX_VOICES = 32;
    private static final int FADE_SAMPLES = 4800; // 100 ms fade-out at 48 kHz
    private static volatile SoundPlayer instance;

    private final Object lock = new Object();
    private final List<Voice> voices = new ArrayList<>();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicBoolean outputErrorReported = new AtomicBoolean(false);
    private final Thread mixerThread;
    private volatile String lastError;
    private volatile boolean muted;
    private long nextId;

    private SoundPlayer() {
        mixerThread = new Thread(this::mixLoop, "RimakiSB-PCM-Mixer");
        mixerThread.setDaemon(true);
        mixerThread.start();
    }

    public static SoundPlayer getInstance() {
        if (instance == null) synchronized (SoundPlayer.class) {
            if (instance == null) instance = new SoundPlayer();
        }
        return instance;
    }

    public void play(SoundEntry entry, RingBuffer audio) {
        if (!ConfigManager.get().playLocally) return;
        synchronized (lock) {
            if (voices.size() >= MAX_VOICES) voices.remove(0);
            float perSound = ConfigManager.get().getOrCreateSoundSettings(entry.id).localVolume;
            voices.add(new Voice(++nextId, entry.id, audio, perSound));
        }
    }

    /** Plays a preview and returns a handle that stops only this playback instance. */
    public Runnable playPreview(RingBuffer audio) {
        final long id;
        synchronized (lock) {
            if (voices.size() >= MAX_VOICES) voices.remove(0);
            id = ++nextId;
            voices.add(new Voice(id, null, audio, 1f));
        }
        return () -> stopVoice(id);
    }

    private void mixLoop() {
        SourceDataLine line = null;
        short[] mix = new short[MIX_FRAMES];
        byte[] bytes = new byte[MIX_FRAMES * 2];
        try {
            AudioFormat format = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 48000, 16, 1, 2, 48000, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            line = (SourceDataLine) AudioSystem.getLine(info);
            line.open(format, MIX_FRAMES * 8);
            line.start();
            while (running.get()) {
                java.util.Arrays.fill(mix, (short) 0);
                synchronized (lock) {
                    Iterator<Voice> it = voices.iterator();
                    while (it.hasNext()) {
                        Voice voice = it.next();
                        int count;
                        if (voice.paused) { count = 0; }
                        else {
                            try { count = voice.audio.read(voice.frame, 0, MIX_FRAMES); }
                            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                            voice.framesPlayed += count;
                        }
                        if (count == 0 && !voice.paused && voice.audio.isEndOfStream()) { it.remove(); continue; }
                        float gain = muted ? 0f : ConfigManager.get().masterVolume * ConfigManager.get().localVolume * voice.volume;
                        for (int i = 0; i < count; i++) {
                            float sampleGain = gain;
                            if (voice.fadingOut) {
                                if (voice.fadeRemainingSamples <= 0) { count = i; break; }
                                sampleGain *= voice.fadeRemainingSamples / (float) FADE_SAMPLES;
                                voice.fadeRemainingSamples--;
                            }
                            int sample = mix[i] + Math.round(voice.frame[i] * sampleGain);
                            mix[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample));
                        }
                        if (voice.fadingOut && voice.fadeRemainingSamples <= 0) { it.remove(); }
                    }
                }
                for (int i = 0, p = 0; i < mix.length; i++) {
                    short sample = mix[i]; bytes[p++] = (byte) sample; bytes[p++] = (byte) (sample >>> 8);
                }
                line.write(bytes, 0, bytes.length);
            }
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            net.rimaki.rimakisb.RimakiSB.LOGGER.error("Could not open RimakiSB audio output", e);
            if (outputErrorReported.compareAndSet(false, true)) net.minecraft.client.Minecraft.getInstance().execute(
                () -> net.rimaki.rimakisb.gui.ToastManager.showError("Local audio output is unavailable: " + lastError));
        } finally {
            if (line != null) { line.stop(); line.flush(); line.close(); }
        }
    }

    public boolean isPlaying(String soundId) {
        synchronized (lock) { return voices.stream().anyMatch(v -> soundId.equals(v.soundId) && !v.fadingOut); }
    }

    public void setPaused(String soundId, boolean paused) {
        synchronized (lock) { for (Voice v : voices) if (soundId.equals(v.soundId) && !v.fadingOut) v.paused = paused; }
    }

    public boolean isPaused(String soundId) {
        synchronized (lock) { return voices.stream().anyMatch(v -> soundId.equals(v.soundId) && !v.fadingOut && v.paused); }
    }

    public double getPositionSeconds(String soundId) {
        synchronized (lock) {
            for (Voice v : voices) if (soundId.equals(v.soundId) && !v.fadingOut) return v.framesPlayed / 48000.0;
            return 0;
        }
    }

    public void stop(String soundId) {
        synchronized (lock) { voices.removeIf(v -> soundId.equals(v.soundId)); }
    }

    public void stopWithFade(String soundId) {
        synchronized (lock) {
            for (Voice v : voices) {
                if (soundId.equals(v.soundId) && !v.fadingOut) {
                    v.paused = false;
                    v.fadingOut = true;
                    v.fadeRemainingSamples = FADE_SAMPLES;
                }
            }
        }
    }

    public String getLastError() { return lastError; }

    public boolean isMuted() { return muted; }
    public void setMuted(boolean muted) { this.muted = muted; }
    public boolean toggleMuted() { this.muted = !this.muted; return this.muted; }

    private void stopVoice(long id) { synchronized (lock) { voices.removeIf(v -> v.id == id); } }
    public void stopAll() { synchronized (lock) { voices.clear(); } }
    public void stopAllWithFade() {
        synchronized (lock) {
            for (Voice v : voices) {
                if (!v.fadingOut) {
                    v.paused = false;
                    v.fadingOut = true;
                    v.fadeRemainingSamples = FADE_SAMPLES;
                }
            }
        }
    }
    public void setMasterVolume(float volume) { /* Read live from validated config in the mixer. */ }
    public void setSoundVolume(String soundId, float volume) {
        synchronized (lock) { for (Voice voice : voices) if (soundId.equals(voice.soundId)) voice.volume = Math.max(0f, Math.min(2f, volume)); }
    }
    public void shutdown() { running.set(false); mixerThread.interrupt(); }
    public static void shutdownInstance() {
        SoundPlayer player=instance;
        if(player!=null){player.shutdown();instance=null;}
    }

    private static final class Voice {
        final long id;
        final String soundId;
        final RingBuffer audio;
        final short[] frame = new short[MIX_FRAMES];
        volatile float volume;
        volatile boolean paused;
        volatile long framesPlayed;
        volatile boolean fadingOut;
        volatile int fadeRemainingSamples;
        Voice(long id, String soundId, RingBuffer audio, float volume) {
            this.id = id; this.soundId = soundId; this.audio = audio; this.volume = volume;
        }
    }
}
