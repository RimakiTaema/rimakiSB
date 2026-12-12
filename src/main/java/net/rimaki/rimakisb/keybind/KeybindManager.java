package net.rimaki.rimakisb.keybind;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import net.rimaki.rimakisb.config.ConfigManager;
import org.lwjgl.glfw.GLFW;

public final class KeybindManager {
    public static final KeyMapping.Category CATEGORY =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath("rimakisb", "main"));

    public static final KeyMapping OPEN_SOUNDBOARD = KeyMappingHelper.registerKeyMapping(new KeyMapping(
        "key.rimakisb.open",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_B,
        CATEGORY
    ));

    public static final KeyMapping PLAY_PAUSE = KeyMappingHelper.registerKeyMapping(new KeyMapping(
        "key.rimakisb.play_pause",
        InputConstants.Type.KEYSYM,
        InputConstants.UNKNOWN.getValue(),
        CATEGORY
    ));

    public static final KeyMapping STOP_CURRENT = KeyMappingHelper.registerKeyMapping(new KeyMapping(
        "key.rimakisb.stop",
        InputConstants.Type.KEYSYM,
        InputConstants.UNKNOWN.getValue(),
        CATEGORY
    ));

    public static final KeyMapping NEXT_SOUND = KeyMappingHelper.registerKeyMapping(new KeyMapping(
        "key.rimakisb.next",
        InputConstants.Type.KEYSYM,
        InputConstants.UNKNOWN.getValue(),
        CATEGORY
    ));

    public static final KeyMapping PREV_SOUND = KeyMappingHelper.registerKeyMapping(new KeyMapping(
        "key.rimakisb.prev",
        InputConstants.Type.KEYSYM,
        InputConstants.UNKNOWN.getValue(),
        CATEGORY
    ));

    private KeybindManager() {}

    public static void init() {
        // Registration happens at static init via KeyMappingHelper.registerKeyMapping(...).
        // This method exists as an explicit lifecycle hook.
        updateMainKeybind(ConfigManager.get().mainKeybind);
    }

    public static void updateMainKeybind(int keyCode) {
        // Dynamic rebind is not implemented for 26.2 yet (config stores the value).
        // The default B key is registered and functional.
    }

    public static boolean wasPressed() {
        return OPEN_SOUNDBOARD.consumeClick();
    }

    public static boolean wasPlayPausePressed() {
        return PLAY_PAUSE.consumeClick();
    }

    public static boolean wasStopPressed() {
        return STOP_CURRENT.consumeClick();
    }

    public static boolean wasNextPressed() {
        return NEXT_SOUND.consumeClick();
    }

    public static boolean wasPrevPressed() {
        return PREV_SOUND.consumeClick();
    }
}
