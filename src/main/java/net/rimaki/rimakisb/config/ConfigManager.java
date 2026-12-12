package net.rimaki.rimakisb.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

public final class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String CONFIG_FILE_NAME = "rimakisb.json";
    private static RimakiConfig config;
    private static long lastSaveTime = 0;

    private ConfigManager() {}

    public static RimakiConfig load() {
        if (config != null) return config;
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path configFile = configDir.resolve(CONFIG_FILE_NAME);
        try {
            if (Files.exists(configFile)) {
                String json = Files.readString(configFile);
                config = GSON.fromJson(json, RimakiConfig.class);
                if (config == null) config = new RimakiConfig();
            } else {
                config = new RimakiConfig();
            }
        } catch (Exception e) {
            config = new RimakiConfig();
        }
        config.validate();
        ensureSoundFolder();
        return config;
    }

    public static void save() {
        if (config == null) return;
        long now = System.currentTimeMillis();
        if (now - lastSaveTime < 5000) {
            scheduleDelayedSave();
            return;
        }
        doSave();
    }

    private static void scheduleDelayedSave() {
        net.rimaki.rimakisb.util.ThreadUtil.scheduled().schedule(() -> {
            long now = System.currentTimeMillis();
            if (now - lastSaveTime >= 5000) {
                doSave();
            } else {
                scheduleDelayedSave();
            }
        }, 5, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void doSave() {
        if (config == null) return;
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path configFile = configDir.resolve(CONFIG_FILE_NAME);
        try {
            Files.createDirectories(configDir);
            String json = GSON.toJson(config);
            Files.writeString(configFile, json);
            lastSaveTime = System.currentTimeMillis();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static void saveImmediate() {
        doSave();
    }

    public static RimakiConfig get() {
        if (config == null) load();
        return config;
    }

    private static void ensureSoundFolder() {
        Path folder = getSoundFolder();
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static Path getSoundFolder() {
        RimakiConfig cfg = get();
        if (cfg.soundFolder != null && !cfg.soundFolder.isBlank()) {
            try { return Path.of(cfg.soundFolder).toAbsolutePath().normalize(); }
            catch (RuntimeException ignored) { /* Use the default when the saved path is malformed. */ }
        }
        return FabricLoader.getInstance().getGameDir().resolve("rimakisb").resolve("sounds");
    }

    public static void setSoundFolder(Path folder) {
        RimakiConfig cfg = get();
        Path normalized = folder.toAbsolutePath().normalize();
        try { Files.createDirectories(normalized); }
        catch (IOException e) { throw new IllegalArgumentException("Could not create sound folder", e); }
        cfg.soundFolder = normalized.toString();
        save();
    }
}
