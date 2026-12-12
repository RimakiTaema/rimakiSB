package net.rimaki.rimakisb.voice;

import net.rimaki.rimakisb.RimakiSB;
import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;
import su.plo.voice.api.client.event.socket.UdpClientClosedEvent;
import su.plo.voice.api.client.event.socket.UdpClientConnectedEvent;
import su.plo.voice.api.client.event.socket.UdpClientTimedOutEvent;
import su.plo.voice.api.event.EventSubscribe;

import java.util.concurrent.atomic.AtomicBoolean;

@Addon(
    id = "pv-addon-rimakisb",
    name = "RimakiSB Plasmo Voice Integration",
    version = "1.0.0",
    authors = {"Rimaki"}
)
public final class PlasmoVoiceAddon implements AddonInitializer {
    private static final PlasmoVoiceAddon INSTANCE = new PlasmoVoiceAddon();
    private static volatile boolean loaded;
    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean();

    /** Injected by Plasmo Voice when the addon loads. May stay null if injection
     *  does not run for manually loaded addons, in which case connection state
     *  falls back to the UDP events alone — all uses are null-safe. */
    @InjectPlasmoVoice
    public PlasmoVoiceClient voiceClient;

    @Override
    public void onAddonInitialize() {
        PlasmoVoiceBridge bridge = bridge();
        if (bridge != null && voiceClient != null) bridge.setClient(voiceClient);
        VoiceManager.onPlasmoVoiceAddonLoaded();
        RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice addon initialized");
    }

    @Override
    public void onAddonShutdown() {
        loaded = false;
        VoiceManager.onPlasmoVoiceAddonUnloaded();
    }

    @EventSubscribe
    public void onAudioCapture(AudioCaptureEvent event) {
        PlasmoVoiceBridge bridge = bridge();
        if (bridge != null) bridge.onAudioCapture(event);
    }

    @EventSubscribe
    public void onUdpConnected(UdpClientConnectedEvent event) {
        PlasmoVoiceBridge bridge = bridge();
        if (bridge != null) bridge.onUdpConnected(event);
    }

    @EventSubscribe
    public void onUdpClosed(UdpClientClosedEvent event) {
        PlasmoVoiceBridge bridge = bridge();
        if (bridge != null) bridge.onUdpClosed(event);
    }

    @EventSubscribe
    public void onUdpTimedOut(UdpClientTimedOutEvent event) {
        PlasmoVoiceBridge bridge = bridge();
        if (bridge != null) bridge.onUdpTimedOut(event);
    }

    private PlasmoVoiceBridge bridge() {
        try {
            VoiceBridge bridge = VoiceManager.getPlasmoVoiceBridge();
            if (bridge instanceof PlasmoVoiceBridge pv) {
                if (voiceClient != null) pv.setClient(voiceClient);
                return pv;
            }
        } catch (Throwable t) {
            logFailureOnce(t);
        }
        return null;
    }

    public static boolean isLoaded() {
        return loaded;
    }

    /**
     * Loads the addon if not loaded yet. Returns false (and stays retryable) when
     * Plasmo's addon loader is not ready yet — previously a single failed attempt
     * during client init permanently disabled the Plasmo hook for the whole
     * session in whichever instance happened to initialise RimakiSB before Plasmo.
     * VoiceManager.tick() retries until this succeeds.
     */
    public static boolean load() {
        if (loaded) return true;
        // Guard first, load second: when Plasmo's addon manager is already ready it
        // fires onAddonInitialize synchronously inside load(), which re-enters
        // VoiceManager detection and calls load() again — without the guard being
        // up first that recurses once per level ("addon initialized" spam).
        loaded = true;
        try {
            PlasmoVoiceClient.getAddonsLoader().load(INSTANCE);
            FAILURE_LOGGED.set(false);
            RimakiSB.LOGGER.info("[RimakiSB] Plasmo Voice addon load requested");
            return true;
        } catch (Throwable t) {
            loaded = false;
            logFailureOnce(t);
            return false;
        }
    }

    private static void logFailureOnce(Throwable t) {
        if (FAILURE_LOGGED.compareAndSet(false, true)) {
            RimakiSB.LOGGER.warn("[RimakiSB] Plasmo Voice bridge unavailable (will retry): {}", t.toString());
        }
    }
}
