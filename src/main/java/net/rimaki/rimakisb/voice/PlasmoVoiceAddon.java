package net.rimaki.rimakisb.voice;

import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;
import su.plo.voice.api.client.event.socket.UdpClientClosedEvent;
import su.plo.voice.api.client.event.socket.UdpClientConnectedEvent;
import su.plo.voice.api.client.event.socket.UdpClientTimedOutEvent;
import su.plo.voice.api.event.EventSubscribe;

@Addon(
    id = "pv-addon-rimakisb",
    name = "RimakiSB Plasmo Voice Integration",
    version = "1.0.0",
    authors = {"Rimaki"}
)
public final class PlasmoVoiceAddon implements AddonInitializer {
    @Override
    public void onAddonInitialize() {
        VoiceManager.onPlasmoVoiceAddonLoaded();
    }

    @Override
    public void onAddonShutdown() {
        VoiceManager.onPlasmoVoiceAddonUnloaded();
    }

    @EventSubscribe
    public void onAudioCapture(AudioCaptureEvent event) {
        bridge().onAudioCapture(event);
    }

    @EventSubscribe
    public void onUdpConnected(UdpClientConnectedEvent event) {
        bridge().onUdpConnected(event);
    }

    @EventSubscribe
    public void onUdpClosed(UdpClientClosedEvent event) {
        bridge().onUdpClosed(event);
    }

    @EventSubscribe
    public void onUdpTimedOut(UdpClientTimedOutEvent event) {
        bridge().onUdpTimedOut(event);
    }

    private PlasmoVoiceBridge bridge() {
        return (PlasmoVoiceBridge) VoiceManager.getPlasmoVoiceBridge();
    }

    public static void load() {
        try {
            PlasmoVoiceClient.getAddonsLoader().load(new PlasmoVoiceAddon());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
