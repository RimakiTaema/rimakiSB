package net.rimaki.rimakisb.config;

import com.google.gson.annotations.SerializedName;

import java.util.HashMap;
import java.util.Map;

public final class RimakiConfig {
    @SerializedName("master_volume")
    public float masterVolume = 1.0f;

    @SerializedName("local_volume")
    public float localVolume = 1.0f;

    @SerializedName("voice_volume")
    public float voiceVolume = 1.0f;

    @SerializedName("play_locally")
    public boolean playLocally = true;

    @SerializedName("push_to_voice_chat")
    public boolean pushToVoiceChat = false;

    @SerializedName("voice_backend")
    public VoiceBackend voiceBackend = VoiceBackend.AUTO;

    @SerializedName("sound_folder")
    public String soundFolder = "";

    @SerializedName("gui_columns")
    public int guiColumns = 5;

    @SerializedName("yt_dlp_path")
    public String ytDlpPath = "";

    @SerializedName("ffmpeg_path")
    public String ffmpegPath = "";

    @SerializedName("auto_download_binaries")
    public boolean autoDownloadBinaries = true;

    @SerializedName("normalize_loudness")
    public boolean normalizeLoudness = false;

    @SerializedName("intro_completed")
    public boolean introCompleted = false;

    @SerializedName("tour_completed")
    public boolean tourCompleted = false;

    @SerializedName("show_hud_player")
    public boolean showHudPlayer = true;

    @SerializedName("fade_out_on_stop")
    public boolean fadeOutOnStop = false;

    @SerializedName("main_keybind")
    public int mainKeybind = 48; // GLFW_KEY_B

    @SerializedName("per_sound_settings")
    public Map<String, SoundSettings> perSoundSettings = new HashMap<>();

    public enum VoiceBackend {
        AUTO,
        SIMPLE_VOICE_CHAT,
        PLASMO_VOICE
    }

    public void validate() {
        masterVolume = clamp(masterVolume);
        localVolume = clamp(localVolume);
        voiceVolume = clamp(voiceVolume);
        guiColumns = Math.max(1, Math.min(10, guiColumns));
        if (soundFolder == null) soundFolder = "";
    }

    private float clamp(float v) {
        return Math.max(0.0f, Math.min(2.0f, v));
    }

    public SoundSettings getOrCreateSoundSettings(String soundId) {
        return perSoundSettings.computeIfAbsent(soundId, k -> new SoundSettings());
    }
}
