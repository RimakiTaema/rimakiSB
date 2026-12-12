package net.rimaki.rimakisb.voice;

import net.fabricmc.loader.api.FabricLoader;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.RimakiConfig;

public final class VoiceManager {
    private static VoiceBridge activeBridge;
    // Keep the optional Simple Voice Chat API out of class loading unless the
    // companion mod is present. The API is compile-only, so eager construction
    // crashes otherwise even for players who do not use voice chat.
    private static VoiceBridge svcBridge;
    // Plasmo Voice is optional and its API is compile-only; create the bridge
    // only after Fabric confirms the client mod is installed.
    private static VoiceBridge pvBridge;
    private static volatile boolean initialized = false;
    private static boolean pvAddonRequested;

    private VoiceManager() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        detectAndInitialize();
    }

    private static void detectAndInitialize() {
        RimakiConfig.VoiceBackend backend = ConfigManager.get().voiceBackend;
        boolean svcLoaded = FabricLoader.getInstance().isModLoaded("voicechat");
        boolean pvLoaded = FabricLoader.getInstance().isModLoaded("plasmovoice");
        activeBridge = null;

        if (pvLoaded && !pvAddonRequested) {
            pvAddonRequested = true;
            pvBridge = new PlasmoVoiceBridge();
            PlasmoVoiceAddon.load();
        }

        if (backend == RimakiConfig.VoiceBackend.AUTO) {
            if (svcLoaded && simpleVoiceChatBridge().isAvailable()) {
                activeBridge = svcBridge;
            } else if (pvLoaded && pvBridge != null && pvBridge.isAvailable()) {
                activeBridge = pvBridge;
            }
        } else if (backend == RimakiConfig.VoiceBackend.SIMPLE_VOICE_CHAT && svcLoaded) {
            activeBridge = simpleVoiceChatBridge();
        } else if (backend == RimakiConfig.VoiceBackend.PLASMO_VOICE && pvLoaded && pvBridge != null) {
            activeBridge = pvBridge;
        }

        if (activeBridge != null) {
            System.out.println("[RimakiSB] Voice backend: " + activeBridge.getBackendName());
        } else {
            System.out.println("[RimakiSB] No voice chat backend available");
        }
    }

    private static VoiceBridge simpleVoiceChatBridge() {
        if (svcBridge == null) svcBridge = new SimpleVoiceChatBridge();
        return svcBridge;
    }

    public static void onConfigChanged() {
        detectAndInitialize();
    }

    public static void onPlasmoVoiceAddonLoaded() {
        if (pvBridge instanceof PlasmoVoiceBridge bridge) bridge.initialize();
    }

    public static void onPlasmoVoiceAddonUnloaded() {
        if (pvBridge != null) pvBridge.stop();
        if (activeBridge == pvBridge) activeBridge = null;
    }

    public static void submitToVoiceChat(short[] pcm, float soundVolume) {
        if (activeBridge == null || !activeBridge.isConnected() || activeBridge.isMuted()) return;
        short[][] frames = net.rimaki.rimakisb.sound.AudioResampler.splitIntoFrames(pcm);
        for (short[] frame : frames) {
            activeBridge.submitPcm(frame, soundVolume);
        }
    }

    public static void stopVoiceChat() {
        if (activeBridge != null) {
            activeBridge.stop();
        }
    }

    public static VoiceBridge getActiveBridge() {
        return activeBridge;
    }

    public static VoiceBridge getPlasmoVoiceBridge() {
        return pvBridge;
    }

    public static boolean hasVoiceChat() {
        return activeBridge != null && activeBridge.isConnected();
    }

    public static String getBackendStatus() {
        if (activeBridge == null) {
            return "not_installed";
        }
        if (!activeBridge.isConnected()) return "disconnected";
        if (activeBridge.isMuted()) return "muted";
        return "connected";
    }
}
