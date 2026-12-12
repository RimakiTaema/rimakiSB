package net.rimaki.rimakisb.gui.components;

import net.minecraft.network.chat.Component;
/** Keeps all UI labels on Minecraft's built-in font for crisp native rendering. */
public final class PixelFont {
    private PixelFont() {}

    public static Component of(String text) {
        return Component.literal(text == null ? "" : text);
    }

    public static Component of(Component component) {
        return component.copy();
    }
}
