package net.rimaki.rimakisb.config;

import net.minecraft.client.gui.screens.Screen;

/**
 * Optional Mod Menu integration.
 * This class is referenced by fabric.mod.json custom.modmenu.config.class.
 * It intentionally avoids a compile-time dependency on Mod Menu API.
 */
public final class ModMenuIntegration {
    public static Screen create(Screen parent) {
        return ConfigScreen.create(parent);
    }
}
