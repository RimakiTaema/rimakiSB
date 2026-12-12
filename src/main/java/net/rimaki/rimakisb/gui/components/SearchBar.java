package net.rimaki.rimakisb.gui.components;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import java.util.function.Consumer;

public final class SearchBar extends EditBox {
    public SearchBar(int x, int y, int width, int height, Consumer<String> onChange) {
        super(net.minecraft.client.Minecraft.getInstance().font, x, y, width, height, Component.literal("Search"));
        this.setMaxLength(256);
        this.setResponder(onChange);
    }
}
