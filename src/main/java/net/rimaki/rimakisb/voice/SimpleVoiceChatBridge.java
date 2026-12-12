package net.rimaki.rimakisb.voice;

import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.VoicechatClientApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.audiochannel.ClientLocationalAudioChannel;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MergeClientSoundEvent;
import net.minecraft.client.Minecraft;
import net.rimaki.rimakisb.RimakiSB;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.RimakiConfig;
import net.rimaki.rimakisb.util.AudioUtil;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SimpleVoiceChatBridge implements VoiceBridge, VoicechatPlugin {
    private static final int FRAME_SIZE = 960;
    private static final int MAX_QUEUED_FRAMES = 10;

    // Soundboard audio goes out on a dedicated locational channel under this
    // volume category (separate slider in Simple Voice Chat's volume settings,
    // heard from the player's position like proximity voice) instead of being
    // mixed into the microphone. The merge-into-microphone path remains as a
    // fallback for frames submitted before the channel can be created.
    // SVC category IDs: a-z and '_' only, max 16 chars (enforced with an exception).
    private static final String SOUNDBOARD_CATEGORY_ID = "rimakisb_sound";

    // State is shared statically on purpose. Simple Voice Chat instantiates this class
    // itself from the "voicechat" Fabric entrypoint and calls registerEvents() on that
    // instance, while VoiceManager also needs an instance to submit audio to. With
    // per-instance state the two never saw each other's queue or connection flags:
    // submitted sounds sat in a queue nobody drained and isConnected() stayed false
    // forever, so the hook silently did nothing. Static state makes whichever instance
    // SVC registered and whichever instance VoiceManager submits to behave as one bridge.
    private static final ConcurrentLinkedQueue<short[]> FRAME_QUEUE = new ConcurrentLinkedQueue<>();
    private static volatile boolean connected;
    private static volatile boolean muted;
    private static volatile SimpleVoiceChatBridge pluginInstance;
    private static volatile VoicechatClientApi clientApi;
    private static volatile VoicechatClientApi categoryApi;
    private static volatile ClientLocationalAudioChannel soundboardChannel;
    private static volatile VoicechatClientApi channelApi;
    private static final AtomicBoolean ERROR_LOGGED = new AtomicBoolean();

    public SimpleVoiceChatBridge() {
        if (pluginInstance == null) pluginInstance = this;
    }

    /** The instance SVC instantiated/registered, or the one VoiceManager created first. */
    public static SimpleVoiceChatBridge getPluginInstance() {
        return pluginInstance;
    }

    @Override
    public String getPluginId() {
        return "rimakisb";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        pluginInstance = this;
        registration.registerEvent(MergeClientSoundEvent.class, this::onMergeClientSound);
        registration.registerEvent(ClientVoicechatConnectionEvent.class, event -> {
            connected = event.isConnected();
            captureClientApi(event.getVoicechat());
            if (!connected) {
                soundboardChannel = null;
                channelApi = null;
            }
        });
        VoiceManager.onSimpleVoiceChatPluginRegistered(this);
    }

    /**
     * Fallback path: mixes queued soundboard frames into the outgoing microphone
     * stream. Simple Voice Chat fires this event even when the player is muted
     * or not talking; its normal voice activation and server state still decide
     * whether audio sends. Frames submitted while the soundboard channel is
     * unavailable land here.
     */
    private void onMergeClientSound(MergeClientSoundEvent event) {
        try {
            var voicechat = event.getVoicechat();
            if (voicechat == null) return;
            captureClientApi(voicechat);
            // Self-healing: refresh from the live SVC state on every merge instead of
            // trusting a (possibly missed) connection event alone.
            connected = !voicechat.isDisconnected();
            muted = voicechat.isMuted();
            if (!pushToVoiceChat() || muted || !connected) return;
            short[] frame = FRAME_QUEUE.poll();
            if (frame != null) event.mergeAudio(frame);
        } catch (Throwable t) {
            logErrorOnce(t);
        }
    }

    private static void captureClientApi(VoicechatClientApi api) {
        if (api == null) return;
        clientApi = api;
        ensureCategoryRegistered(api);
        if (soundboardChannel != null && channelApi != api) {
            soundboardChannel = null;
            channelApi = null;
        }
    }

    private static void ensureCategoryRegistered(VoicechatClientApi api) {
        if (api == null || categoryApi == api) return;
        // SVC builds the category icon on the render thread; connection/merge
        // events arrive on SVC threads. Off-thread calls defer silently —
        // ensureSoundboardChannel retries registration on the client thread
        // before the first soundboard frame is sent.
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) return;
        try {
            api.registerClientVolumeCategory(api.volumeCategoryBuilder()
                    .setId(SOUNDBOARD_CATEGORY_ID)
                    .setName("RimakiSB Soundboard")
                    .setDescription("Sounds played from the RimakiSB soundboard")
                    .setIcon(soundboardIcon())
                    .build());
            categoryApi = api;
            RimakiSB.LOGGER.info("[RimakiSB] Registered Simple Voice Chat soundboard volume category");
        } catch (Throwable t) {
            logErrorOnce(t);
        }
    }

    private static int[][] soundboardIcon() {
        int[][] icon = new int[16][16];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                boolean border = x == 0 || y == 0 || x == 15 || y == 15;
                boolean center = x >= 7 && x <= 8 && y >= 7 && y <= 8;
                icon[y][x] = center ? 0xFFFFFFFF : border ? 0x00000000 : 0xFF4C8DFF;
            }
        }
        return icon;
    }

    private static ClientLocationalAudioChannel ensureSoundboardChannel() {
        VoicechatClientApi api = clientApi;
        if (api == null || !connected) return null;
        ensureCategoryRegistered(api);
        ClientLocationalAudioChannel channel = soundboardChannel;
        if (channel != null && channelApi == api) return channel;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) return null;
        try {
            Position position = api.createPosition(mc.player.getX(), mc.player.getY(), mc.player.getZ());
            channel = api.createLocationalAudioChannel(mc.player.getUUID(), position);
            channel.setCategory(SOUNDBOARD_CATEGORY_ID);
            try {
                channel.setDistance((float) api.getVoiceChatDistance());
            } catch (Throwable ignored) {
                // Keep the channel's default distance.
            }
            soundboardChannel = channel;
            channelApi = api;
            FRAME_QUEUE.clear();
            RimakiSB.LOGGER.info("[RimakiSB] Simple Voice Chat soundboard channel created (category {})", SOUNDBOARD_CATEGORY_ID);
            return channel;
        } catch (Throwable t) {
            logErrorOnce(t);
            return null;
        }
    }

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("de.maxhenkel.voicechat.api.VoicechatApi");
            return true;
        } catch (Throwable t) {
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
        RimakiConfig config = configOrNull();
        if (config == null || !config.pushToVoiceChat) return;
        frame = toFrame(frame);
        float vol = config.masterVolume * config.voiceVolume * soundVolume;
        AudioUtil.applyVolume(frame, vol);

        ClientLocationalAudioChannel channel = ensureSoundboardChannel();
        if (channel != null) {
            try {
                Minecraft mc = Minecraft.getInstance();
                VoicechatClientApi api = clientApi;
                if (mc != null && mc.player != null && api != null) {
                    channel.setLocation(api.createPosition(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
                }
                channel.play(frame);
                return;
            } catch (Throwable t) {
                logErrorOnce(t);
                // Fall through to the microphone queue below.
            }
        }

        FRAME_QUEUE.offer(frame);
        while (FRAME_QUEUE.size() > MAX_QUEUED_FRAMES) FRAME_QUEUE.poll();
    }

    @Override
    public void stop() {
        FRAME_QUEUE.clear();
    }

    @Override
    public String getBackendName() {
        return "Simple Voice Chat";
    }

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
            RimakiSB.LOGGER.warn("[RimakiSB] Simple Voice Chat bridge error (further occurrences suppressed): {}", t.toString());
        }
    }
}
