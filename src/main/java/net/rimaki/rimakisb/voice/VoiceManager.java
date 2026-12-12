package net.rimaki.rimakisb.voice;

import net.fabricmc.loader.api.FabricLoader;
import net.rimaki.rimakisb.RimakiSB;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.RimakiConfig;
import net.rimaki.rimakisb.sound.AudioResampler;

public final class VoiceManager {
    private static volatile VoiceBridge activeBridge;
    private static volatile VoiceBridge svcBridge;
    private static volatile VoiceBridge pvBridge;
    private static volatile boolean initialized;
    private static volatile String lastLogMessage = "";
    private static long tickCounter;

    private VoiceManager() {}

    public static void init() {
        initialized = true;
        detectAndInitialize();
    }

    /**
     * Periodic recovery, called every client tick. Loads the Plasmo addon until
     * it sticks (its loader may not be ready when RimakiSB initialises, depending
     * on mod init order), adopts the Simple Voice Chat plugin instance SVC
     * registered, and re-runs detection while no backend is active. This is what
     * makes detection converge instead of randomly failing for the whole session
     * after one unlucky start.
     */
    public static void tick() {
        if ((++tickCounter % 20) != 0) return;
        try {
            ensurePlasmoBridge();
            ensurePlasmoAddonLoaded();
            // Heal a missed UDP-connected event (e.g. addon loaded after Plasmo
            // already connected): poll the live state once a second. Upgrade-only
            // inside the bridge, so this can never flap a real connection off.
            VoiceBridge pv = pvBridge;
            if (pv instanceof PlasmoVoiceBridge pvBridgeImpl) pvBridgeImpl.refreshConnectionState();
            adoptRegisteredSvcBridge();
            if (activeBridge == null) detectAndInitialize();
        } catch (Throwable t) {
            logTransition("[RimakiSB] Voice backend recovery failed: " + t.getClass().getSimpleName());
        }
    }

    public static synchronized void onConfigChanged() {
        detectAndInitialize();
    }

    public static synchronized void onSimpleVoiceChatPluginRegistered(VoiceBridge instance) {
        if (instance == null) return;
        VoiceBridge previous = svcBridge;
        svcBridge = instance;
        if (activeBridge == previous) {
            activeBridge = instance;
        } else if (activeBridge == null) {
            detectAndInitialize();
        }
        logTransition("[RimakiSB] Simple Voice Chat plugin registered");
    }

    public static void onPlasmoVoiceAddonLoaded() {
        VoiceBridge bridge = pvBridge;
        if (bridge instanceof PlasmoVoiceBridge pv) pv.initialize();
        detectAndInitialize();
    }

    public static void onPlasmoVoiceAddonUnloaded() {
        VoiceBridge bridge = pvBridge;
        if (bridge != null) bridge.stop();
        if (activeBridge == bridge) {
            activeBridge = null;
            detectAndInitialize();
        }
    }

    private static synchronized void detectAndInitialize() {
        RimakiConfig.VoiceBackend backend = configBackend();
        boolean svcLoaded = isModLoaded("voicechat");
        boolean pvLoaded = isModLoaded("plasmovoice");

        VoiceBridge svc = null;
        if (svcLoaded) {
            try {
                svc = simpleVoiceChatBridge();
            } catch (Throwable t) {
                logTransition("[RimakiSB] Simple Voice Chat bridge unavailable: " + t.getClass().getSimpleName());
            }
        }
        if (pvLoaded) {
            ensurePlasmoBridge();
            ensurePlasmoAddonLoaded();
        }

        VoiceBridge selected = selectBridge(backend,
                svcLoaded, svc != null && safeIsAvailable(svc), svc,
                pvLoaded, pvBridge != null && safeIsAvailable(pvBridge), pvBridge);

        activeBridge = selected;
        if (selected instanceof PlasmoVoiceBridge pvBridgeImpl) pvBridgeImpl.refreshConnectionState();
        logTransition(selected == null
                ? "[RimakiSB] No voice chat backend available (backend=" + backend
                        + ", voicechat=" + svcLoaded + ", plasmovoice=" + pvLoaded + ")"
                : "[RimakiSB] Voice backend: " + selected.getBackendName());
    }

    /**
     * Pure backend selection, split out for testing. AUTO prefers Simple Voice
     * Chat and falls back to Plasmo Voice when SVC is absent or its API cannot
     * load; explicit choices pick their backend whenever its mod is present,
     * even before the voice connection exists (connection state is handled by
     * the bridges themselves).
     */
    static VoiceBridge selectBridge(RimakiConfig.VoiceBackend backend,
                                    boolean svcLoaded, boolean svcUsable, VoiceBridge svc,
                                    boolean pvLoaded, boolean pvUsable, VoiceBridge pv) {
        if (backend == RimakiConfig.VoiceBackend.SIMPLE_VOICE_CHAT) {
            return svcLoaded ? svc : null;
        }
        if (backend == RimakiConfig.VoiceBackend.PLASMO_VOICE) {
            return pvLoaded ? pv : null;
        }
        if (svcLoaded && svcUsable) return svc;
        if (pvLoaded && pvUsable) return pv;
        return null;
    }

    private static VoiceBridge simpleVoiceChatBridge() {
        SimpleVoiceChatBridge registered = SimpleVoiceChatBridge.getPluginInstance();
        if (registered != null) {
            svcBridge = registered;
            return registered;
        }
        VoiceBridge bridge = svcBridge;
        if (bridge == null) {
            bridge = new SimpleVoiceChatBridge();
            svcBridge = bridge;
        }
        return bridge;
    }

    private static void adoptRegisteredSvcBridge() {
        if (!isModLoaded("voicechat")) return;
        VoiceBridge registered = SimpleVoiceChatBridge.getPluginInstance();
        if (registered == null || registered == svcBridge) return;
        VoiceBridge previous = svcBridge;
        svcBridge = registered;
        if (activeBridge == previous) activeBridge = registered;
    }

    private static void ensurePlasmoBridge() {
        if (pvBridge != null || !isModLoaded("plasmovoice")) return;
        try {
            pvBridge = new PlasmoVoiceBridge();
        } catch (Throwable t) {
            logTransition("[RimakiSB] Plasmo Voice bridge unavailable: " + t.getClass().getSimpleName());
        }
    }

    private static void ensurePlasmoAddonLoaded() {
        if (pvBridge == null || PlasmoVoiceAddon.isLoaded()) return;
        PlasmoVoiceAddon.load();
    }

    public static void submitToVoiceChat(short[] pcm, float soundVolume) {
        VoiceBridge bridge = activeBridge;
        if (bridge == null || bridge.isMuted()) return;
        // Deliberately no isConnected() gate: each bridge queues into a bounded
        // queue that is only drained while its voice system is actually live
        // (SVC merge events / Plasmo capture), so frames submitted while the
        // connection state is merely unconfirmed expire instead of being lost
        // forever when a single connection event was missed. Mute is still
        // honoured here and inside the bridges.
        short[][] frames = AudioResampler.splitIntoFrames(pcm);
        for (short[] frame : frames) {
            bridge.submitPcm(frame, soundVolume);
        }
    }

    public static void stopVoiceChat() {
        VoiceBridge active = activeBridge;
        if (active != null) active.stop();
        if (svcBridge != null && svcBridge != active) svcBridge.stop();
        if (pvBridge != null && pvBridge != active) pvBridge.stop();
    }

    public static VoiceBridge getActiveBridge() {
        return activeBridge;
    }

    public static VoiceBridge getPlasmoVoiceBridge() {
        VoiceBridge bridge = pvBridge;
        if (bridge == null) {
            ensurePlasmoBridge();
            bridge = pvBridge;
        }
        return bridge;
    }

    public static boolean hasVoiceChat() {
        VoiceBridge bridge = activeBridge;
        return bridge != null && bridge.isConnected();
    }

    public static String getBackendStatus() {
        VoiceBridge bridge = activeBridge;
        if (bridge == null) {
            return "not_installed";
        }
        if (!bridge.isConnected()) return "disconnected";
        if (bridge.isMuted()) return "muted";
        return "connected";
    }

    private static RimakiConfig.VoiceBackend configBackend() {
        try {
            return ConfigManager.get().voiceBackend;
        } catch (Throwable t) {
            return RimakiConfig.VoiceBackend.AUTO;
        }
    }

    private static boolean isModLoaded(String modId) {
        try {
            return FabricLoader.getInstance().isModLoaded(modId);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean safeIsAvailable(VoiceBridge bridge) {
        try {
            return bridge.isAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void logTransition(String message) {
        if (message.equals(lastLogMessage)) return;
        lastLogMessage = message;
        RimakiSB.LOGGER.info(message);
    }
}
