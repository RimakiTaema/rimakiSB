package net.rimaki.rimakisb.voice;

import net.rimaki.rimakisb.RimakiSB;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.RimakiConfig;
import net.rimaki.rimakisb.util.AudioUtil;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;
import su.plo.voice.api.client.event.socket.UdpClientClosedEvent;
import su.plo.voice.api.client.event.socket.UdpClientConnectedEvent;
import su.plo.voice.api.client.event.socket.UdpClientTimedOutEvent;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PlasmoVoiceBridge implements VoiceBridge {
    private static final int FRAME_SIZE = 960;
    private static final int MAX_QUEUED_FRAMES = 10;
    // Once-flag for one-time diagnostics/errors. Deliberately reused (no extra
    // field) so changes to this class stay method-only and hot-swappable.
    private static final AtomicBoolean ERROR_LOGGED = new AtomicBoolean();

    private final ConcurrentLinkedQueue<short[]> frameQueue = new ConcurrentLinkedQueue<>();
    private volatile boolean connected;
    private volatile boolean muted;
    private volatile PlasmoVoiceClient client;
    private short[] currentFrame;
    private int currentFrameOffset;
    // Last capture event mixed into. Guards against the same event being delivered
    // twice (e.g. addon subscribed both manually and via Plasmo auto-discovery),
    // which would otherwise mix two soundboard frames into one microphone frame.
    private AudioCaptureEvent lastProcessedEvent;

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("su.plo.voice.api.client.PlasmoVoiceClient");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override public boolean isConnected() { return connected; }
    @Override public boolean isMuted() { return muted; }

    /** Called by PlasmoVoiceAddon once Plasmo injects its client instance. */
    public void setClient(PlasmoVoiceClient client) {
        if (this.client == client) return;
        this.client = client;
        refreshConnectionState();
    }

    public PlasmoVoiceClient client() { return client; }

    /**
     * Re-reads the live UDP state instead of trusting events alone: if the addon was
     * loaded (or hot-reloaded) after Plasmo already connected, the connected event
     * fired into nobody and connected would stay false for the whole session.
     * Upgrade-only on purpose: a poll must never stomp an event-driven "connected"
     * back to false; real disconnects arrive via the UDP closed/timed-out events.
     */
    public void refreshConnectionState() {
        PlasmoVoiceClient current = client;
        if (current == null) {
            if (ERROR_LOGGED.compareAndSet(false, true)) {
                RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice client not injected (yet); relying on UDP events");
            }
            return;
        }
        try {
            var manager = current.getUdpClientManager();
            boolean up = manager != null && manager.isConnected();
            if (ERROR_LOGGED.compareAndSet(false, true)) {
                RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice client injected; UDP connected={}", up);
            }
            if (up && !connected) {
                connected = true;
                RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice UDP connected (polled)");
            }
        } catch (Throwable t) {
            logErrorOnce(t);
        }
    }

    public void initialize() {
        if (connected) RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice UDP disconnected (initialize)");
        connected = false;
        muted = false;
        clearQueue();
        refreshConnectionState();
    }

    @Override
    public void submitPcm(short[] frame, float soundVolume) {
        RimakiConfig config = configOrNull();
        // No hard "connected" gate here: the queue is bounded, frames are only
        // consumed by the capture callback, and Plasmo discards captured audio
        // while offline. Gating on the event-driven connected flag made a single
        // missed UDP event disable the hook permanently.
        if (config == null || !config.pushToVoiceChat || muted) return;
        frame = toFrame(frame);
        float vol = config.masterVolume * config.voiceVolume * soundVolume;
        AudioUtil.applyVolume(frame, vol);
        frameQueue.offer(frame);
        while (frameQueue.size() > MAX_QUEUED_FRAMES) frameQueue.poll();
    }

    /** Mixes into the normal capture stream so Plasmo Voice keeps its PTT,
     *  voice activation, mute, and server permission behavior. The capture's
     *  server-mute flag is authoritative for whether mixing happens. */
    public synchronized void onAudioCapture(AudioCaptureEvent event) {
        try {
            if (event == null || event == lastProcessedEvent) return;
            lastProcessedEvent = event;
            var capture = event.getCapture();
            muted = capture != null && capture.isServerMuted();
            refreshConnectionState();
            if (muted || !pushToVoiceChat()) return;
            short[] mic = event.getSamples();
            if (mic == null) return;
            for (int i = 0; i < mic.length; i++) {
                while (currentFrame == null || currentFrameOffset >= currentFrame.length) {
                    currentFrame = frameQueue.poll();
                    currentFrameOffset = 0;
                    if (currentFrame == null) return;
                }
                int mixed = mic[i] + currentFrame[currentFrameOffset++];
                mic[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, mixed));
            }
        } catch (Throwable t) {
            logErrorOnce(t);
        }
    }

    public void onUdpConnected(UdpClientConnectedEvent event) {
        if (!connected) RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice UDP connected (event)");
        connected = true;
    }

    public void onUdpClosed(UdpClientClosedEvent event) {
        if (connected) RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice UDP disconnected (event)");
        connected = false;
        clearQueue();
    }

    public void onUdpTimedOut(UdpClientTimedOutEvent event) {
        if (event.isTimedOut() && connected) RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice UDP disconnected (event)");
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
        // Stopping playback must not fake a disconnect; real disconnects arrive
        // via the UDP events and refreshConnectionState().
        clearQueue();
    }

    @Override public String getBackendName() { return "Plasmo Voice"; }

    private static boolean pushToVoiceChat() {
        RimakiConfig config = configOrNull();
        return config != null && config.pushToVoiceChat;
    }

    private static RimakiConfig configOrNull() {
        try {
            return ConfigManager.get();
        } catch (Throwable t) {
            return null;
        }
    }

    private static short[] toFrame(short[] frame) {
        if (frame.length == FRAME_SIZE) return frame.clone();
        short[] adjusted = new short[FRAME_SIZE];
        System.arraycopy(frame, 0, adjusted, 0, Math.min(frame.length, FRAME_SIZE));
        return adjusted;
    }

    private static void logErrorOnce(Throwable t) {
        if (ERROR_LOGGED.compareAndSet(false, true)) {
            RimakiSB.LOGGER.warn("[RimakiSB] Plasmo Voice bridge error (further occurrences suppressed): {}", t.toString());
        }
    }
}
