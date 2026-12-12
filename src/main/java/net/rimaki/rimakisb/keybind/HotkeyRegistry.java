package net.rimaki.rimakisb.keybind;

import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.SoundSettings;
import net.rimaki.rimakisb.sound.PlaybackManager;
import net.rimaki.rimakisb.sound.SoundEntry;
import net.rimaki.rimakisb.sound.SoundRegistry;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

public final class HotkeyRegistry {
    private static final Set<Integer> DOWN_KEYS = new HashSet<>();
    private HotkeyRegistry() {}

    public static void checkHotkeys(int keyCode) {
        for (SoundEntry entry : SoundRegistry.getAllSounds()) {
            SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(entry.id);
            if (settings.hotkey == keyCode) {
                PlaybackManager.playFromHotkey(entry.id);
                break;
            }
        }
    }

    /** Poll configured keys once per client tick and play only on key-down edges. */
    public static void tick(long windowHandle) {
        Set<Integer> pressed = new HashSet<>();
        if (windowHandle != 0L) {
            for (SoundEntry entry : SoundRegistry.getAllSounds()) {
                int key = ConfigManager.get().getOrCreateSoundSettings(entry.id).hotkey;
                if (key >= 0 && GLFW.glfwGetKey(windowHandle, key) == GLFW.GLFW_PRESS) pressed.add(key);
            }
        }
        for (int key : pressed) if (!DOWN_KEYS.contains(key)) checkHotkeys(key);
        DOWN_KEYS.clear();
        DOWN_KEYS.addAll(pressed);
    }

    public static void setHotkey(String soundId, int keyCode) {
        for (SoundEntry entry : SoundRegistry.getAllSounds()) {
            if (!entry.id.equals(soundId) && ConfigManager.get().getOrCreateSoundSettings(entry.id).hotkey == keyCode) {
                ConfigManager.get().getOrCreateSoundSettings(entry.id).hotkey = -1;
            }
        }
        SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(soundId);
        settings.hotkey = keyCode;
        ConfigManager.saveImmediate();
    }

    public static String getSoundUsingHotkey(String soundId, int keyCode) {
        if (keyCode < 0) return null;
        for (SoundEntry entry : SoundRegistry.getAllSounds()) {
            if (!entry.id.equals(soundId) && ConfigManager.get().getOrCreateSoundSettings(entry.id).hotkey == keyCode) return entry.name;
        }
        return null;
    }

    public static void clearHotkey(String soundId) {
        SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(soundId);
        settings.hotkey = -1;
        ConfigManager.save();
    }

    public static int getHotkey(String soundId) {
        return ConfigManager.get().getOrCreateSoundSettings(soundId).hotkey;
    }
}
