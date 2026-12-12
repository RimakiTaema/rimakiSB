package net.rimaki.rimakisb.voice;

import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.util.AudioUtil;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;
import su.plo.voice.api.client.event.socket.UdpClientClosedEvent;
import su.plo.voice.api.client.event.socket.UdpClientConnectedEvent;
import su.plo.voice.api.client.event.socket.UdpClientTimedOutEvent;

import java.util.concurrent.ConcurrentLinkedQueue;

public final class PlasmoVoiceBridge implements VoiceBridge {
    private static final int FRAME_SIZE = 960;
    private final ConcurrentLinkedQueue<short[]> frameQueue = new ConcurrentLinkedQueue<>();
    private volatile boolean connected;
    private volatile boolean muted;
    private short[] currentFrame;
    private int currentFrameOffset;

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("su.plo.voice.api.client.PlasmoVoiceClient");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override public boolean isConnected() { return connected; }
    @Override public boolean isMuted() { return muted; }

    public void initialize() {
        connected = false;
        muted = false;
        clearQueue();
    }

    @Override
    public void submitPcm(short[] frame, float soundVolume) {
        if (!connected || !ConfigManager.get().pushToVoiceChat) return;
        if (frame.length != FRAME_SIZE) {
            short[] adjusted = new short[FRAME_SIZE];
            System.arraycopy(frame, 0, adjusted, 0, Math.min(frame.length, FRAME_SIZE));
            frame = adjusted;
        } else {
            frame = frame.clone();
        }
        float vol = ConfigManager.get().masterVolume * ConfigManager.get().voiceVolume * soundVolume;
        AudioUtil.applyVolume(frame, vol);
        frameQueue.offer(frame);
        if (frameQueue.size() > 10) frameQueue.poll();
    }

    /** Mixes into the normal capture stream so Plasmo Voice keeps its PTT,
     * voice activation, mute, and server permission behavior. */
    public synchronized void onAudioCapture(AudioCaptureEvent event) {
        muted = event.getCapture().isServerMuted();
        if (!connected || !ConfigManager.get().pushToVoiceChat) return;
        short[] mic = event.getSamples();
        for (int i = 0; i < mic.length; i++) {
            while (currentFrame == null || currentFrameOffset >= currentFrame.length) {
                currentFrame = frameQueue.poll();
                currentFrameOffset = 0;
                if (currentFrame == null) return;
            }
            int mixed = mic[i] + currentFrame[currentFrameOffset++];
            mic[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, mixed));
        }
    }

    public void onUdpConnected(UdpClientConnectedEvent event) { connected = true; }

    public void onUdpClosed(UdpClientClosedEvent event) {
        connected = false;
        clearQueue();
    }

    public void onUdpTimedOut(UdpClientTimedOutEvent event) {
        connected = !event.isTimedOut();
        if (event.isTimedOut()) clearQueue();
    }

    private synchronized void clearQueue() {
        frameQueue.clear();
        currentFrame = null;
        currentFrameOffset = 0;
    }

    @Override
    public void stop() {
        clearQueue();
        connected = false;
    }

    @Override public String getBackendName() { return "Plasmo Voice"; }
}
