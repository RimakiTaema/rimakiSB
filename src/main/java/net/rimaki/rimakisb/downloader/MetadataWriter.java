package net.rimaki.rimakisb.downloader;

import net.rimaki.rimakisb.sound.SourceMetadata;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class MetadataWriter {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private MetadataWriter() {}

    public static void writeMetadata(Path audioFile, SourceMetadata metadata) {
        Path metaFile = audioFile.resolveSibling(audioFile.getFileName() + ".json");
        try {
            String json = GSON.toJson(metadata);
            Files.writeString(metaFile, json);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static SourceMetadata readMetadata(Path audioFile) {
        Path metaFile = audioFile.resolveSibling(audioFile.getFileName() + ".json");
        if (!Files.exists(metaFile)) return null;
        try {
            String json = Files.readString(metaFile);
            return GSON.fromJson(json, SourceMetadata.class);
        } catch (IOException e) {
            return null;
        }
    }
}