package net.rimaki.rimakisb.voice;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.MergeClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.util.AudioUtil;

import java.util.concurrent.ConcurrentLinkedQueue;

public final class SimpleVoiceChatBridge implements VoiceBridge, VoicechatPlugin {
    private static final int FRAME_SIZE = 960;
    private final ConcurrentLinkedQueue<short[]> frameQueue = new ConcurrentLinkedQueue<>();
    private volatile boolean connected = false;
    private volatile boolean muted = false;

    @Override
    public String getPluginId() {
        return "rimakisb";
    }

    @Override
    public void registerEvents(de.maxhenkel.voicechat.api.events.EventRegistration registration) {
        registration.registerEvent(MergeClientSoundEvent.class, this::onMergeClientSound);
        registration.registerEvent(ClientVoicechatConnectionEvent.class,
                event -> connected = event.isConnected());
    }

    /**
     * Mixes soundboard frames into the outgoing microphone stream. Simple Voice
     * Chat fires this event even when the player is muted or not talking; its
     * normal voice activation and server state still decide whether audio sends.
     */
    private void onMergeClientSound(MergeClientSoundEvent event) {
        connected = !event.getVoicechat().isDisconnected();
        muted = event.getVoicechat().isMuted();
        if (!ConfigManager.get().pushToVoiceChat || muted || !connected) return;
        short[] frame = frameQueue.poll();
        if (frame == null) return;
        event.mergeAudio(frame);
    }

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("de.maxhenkel.voicechat.api.VoicechatApi");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @Override
    public boolean isMuted() {
        return muted;
    }

    @Override
    public void submitPcm(short[] frame, float soundVolume) {
        if (!ConfigManager.get().pushToVoiceChat) return;
        if (frame.length != FRAME_SIZE) {
            short[] adjusted = new short[FRAME_SIZE];
            System.arraycopy(frame, 0, adjusted, 0, Math.min(frame.length, FRAME_SIZE));
            frame = adjusted;
        }
        float vol = ConfigManager.get().masterVolume * ConfigManager.get().voiceVolume * soundVolume;
        AudioUtil.applyVolume(frame, vol);
        frameQueue.offer(frame);
        if (frameQueue.size() > 10) frameQueue.poll();
    }

    @Override
    public void stop() {
        frameQueue.clear();
    }

    @Override
    public String getBackendName() {
        return "Simple Voice Chat";
    }

}
