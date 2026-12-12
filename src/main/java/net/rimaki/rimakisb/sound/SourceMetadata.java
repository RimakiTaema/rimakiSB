package net.rimaki.rimakisb.sound;

import com.google.gson.annotations.SerializedName;

public final class SourceMetadata {
    @SerializedName("title")
    public String title;

    @SerializedName("url")
    public String url;

    @SerializedName("platform")
    public String platform;

    @SerializedName("duration")
    public double duration;

    @SerializedName("download_date")
    public String downloadDate;

    @SerializedName("trim_start")
    public Double trimStart;

    @SerializedName("trim_end")
    public Double trimEnd;

    public SourceMetadata() {}

    public SourceMetadata(String title, String url, String platform, double duration) {
        this.title = title;
        this.url = url;
        this.platform = platform;
        this.duration = duration;
        this.downloadDate = java.time.Instant.now().toString();
    }

    public String getDisplayName() {
        return title != null && !title.isBlank() ? title : "Unknown";
    }

    public String getTooltip() {
        StringBuilder sb = new StringBuilder();
        if (title != null && !title.isBlank()) sb.append(title).append("\n");
        if (platform != null && !platform.isBlank()) sb.append("Source: ").append(platform).append("\n");
        if (duration > 0) sb.append("Duration: ").append(formatDuration(duration));
        return sb.toString().trim();
    }

    public static String formatDuration(double seconds) {
        if (seconds <= 0) return "0:00";
        int mins = (int) (seconds / 60);
        int secs = (int) (seconds % 60);
        return String.format("%d:%02d", mins, secs);
    }
}