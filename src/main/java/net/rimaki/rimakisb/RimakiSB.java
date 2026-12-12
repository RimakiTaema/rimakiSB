package net.rimaki.rimakisb;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.ConfigScreen;
import net.rimaki.rimakisb.downloader.SourceRegistry;
import net.rimaki.rimakisb.gui.SoundboardScreen;
import net.rimaki.rimakisb.gui.ToastManager;
import net.rimaki.rimakisb.keybind.KeybindManager;
import net.rimaki.rimakisb.keybind.HotkeyRegistry;
import net.rimaki.rimakisb.sound.SoundRegistry;
import net.rimaki.rimakisb.util.ThreadUtil;
import net.rimaki.rimakisb.voice.VoiceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RimakiSB implements ClientModInitializer {
    public static final String MOD_ID = "rimakisb";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("Initializing RimakiSB...");

        // Load config
        ConfigManager.load();
        SourceRegistry.load();

        // Register keybinds
        KeybindManager.init();

        // Initialize sound registry
        SoundRegistry.init();

        // Keep notifications visible after a soundboard or download screen closes.
        HudElementRegistry.addLast(
            net.minecraft.resources.Identifier.fromNamespaceAndPath(MOD_ID, "toast_stack"),
            (graphics, deltaTracker) -> {
                Minecraft client = Minecraft.getInstance();
                if (client.gui.screen() == null) {
                    ToastManager.render(graphics, client.font, client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
                }
            }
        );

        // Initialize voice manager (detects SVC/PV)
        VoiceManager.init();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> onClose());

        // Client tick event for keybind handling
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (KeybindManager.wasPressed()) {
                client.execute(() -> client.setScreenAndShow(new SoundboardScreen()));
            }
            if (client.gui.screen() == null) HotkeyRegistry.tick(client.getWindow().handle());
            else HotkeyRegistry.tick(0L);
        });

        // Mod Menu config integration is handled by fabric.mod.json custom.modmenu entry.

        LOGGER.info("RimakiSB initialized successfully!");
    }

    public static void onClose() {
        net.rimaki.rimakisb.sound.SoundRegistry.stopAll();
        net.rimaki.rimakisb.sound.SoundPlayer.shutdownInstance();
        ThreadUtil.shutdown();
    }
}
