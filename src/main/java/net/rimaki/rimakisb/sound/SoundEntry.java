package net.rimaki.rimakisb.sound;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

public final class SoundEntry {
    public final String id;
    public final Path file;
    public final String name;
    public final double duration;
    public final SourceMetadata metadata;
    public final long lastModified;
    /** Non-null when the file exists but could not be decoded for playback. */
    public volatile String loadError;

    public SoundEntry(String id, Path file, String name, double duration, SourceMetadata metadata, long lastModified) {
        this.id = id;
        this.file = file;
        this.name = name;
        this.duration = duration;
        this.metadata = metadata;
        this.lastModified = lastModified;
    }

    public static SoundEntry fromFile(Path file, String id) throws IOException {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        long modified = Files.getLastModifiedTime(file).toMillis();
        SourceMetadata metadata = loadMetadata(file);
        double duration = metadata != null && metadata.duration > 0 ? metadata.duration : estimateDuration(file);
        return new SoundEntry(id, file, name, duration, metadata, modified);
    }

    private static SourceMetadata loadMetadata(Path audioFile) {
        Path metaFile = audioFile.resolveSibling(audioFile.getFileName() + ".json");
        if (!Files.exists(metaFile)) return null;
        try {
            String json = Files.readString(metaFile);
            return new Gson().fromJson(json, SourceMetadata.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static double estimateDuration(Path file) {
        try {
            long size = Files.size(file);
            String ext = file.getFileName().toString().toLowerCase();
            if (ext.endsWith(".mp3")) return size / 16000.0; // ~128kbps
            if (ext.endsWith(".ogg")) return size / 16000.0; // ~128kbps vorbis
            if (ext.endsWith(".wav")) return size / 192000.0; // 48kHz 16-bit mono
        } catch (IOException ignored) {}
        return 0;
    }

    public void saveMetadata() {
        if (metadata == null) return;
        Path metaFile = file.resolveSibling(file.getFileName() + ".json");
        try {
            String json = new Gson().toJson(metadata);
            Files.writeString(metaFile, json);
        } catch (IOException e) {
            // ignore
        }
    }

    public boolean isFavorite() {
        return net.rimaki.rimakisb.config.ConfigManager.get().getOrCreateSoundSettings(id).favorite;
    }

    @Override
    public String toString() {
        return "SoundEntry{id='" + id + "', name='" + name + "', duration=" + duration + "}";
    }
}
