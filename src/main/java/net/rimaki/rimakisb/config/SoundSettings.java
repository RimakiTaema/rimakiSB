package net.rimaki.rimakisb.config;

import com.google.gson.annotations.SerializedName;

public final class SoundSettings {
    @SerializedName("local_volume")
    public float localVolume = 1.0f;

    @SerializedName("voice_volume")
    public float voiceVolume = 1.0f;

    @SerializedName("favorite")
    public boolean favorite = false;

    @SerializedName("hotkey")
    public int hotkey = -1;

    @SerializedName("filter_bass_boost") public boolean bassBoost;
    @SerializedName("filter_treble") public boolean treble;
    @SerializedName("filter_reverb") public boolean reverb;
    @SerializedName("filter_echo") public boolean echo;
    @SerializedName("filter_pitch") public boolean pitch;
    @SerializedName("filter_distortion") public boolean distortion;

    public SoundSettings() {}

    public SoundSettings(float localVolume, float voiceVolume, boolean favorite, int hotkey) {
        this.localVolume = clamp(localVolume);
        this.voiceVolume = clamp(voiceVolume);
        this.favorite = favorite;
        this.hotkey = hotkey;
    }

    private static float clamp(float v) {
        return Math.max(0.0f, Math.min(2.0f, v));
    }

    public void setLocalVolume(float v) { this.localVolume = clamp(v); }
    public void setVoiceVolume(float v) { this.voiceVolume = clamp(v); }
}
