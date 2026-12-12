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
}
