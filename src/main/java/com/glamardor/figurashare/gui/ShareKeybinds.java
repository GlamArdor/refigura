package com.glamardor.figurashare.gui;

import com.glamardor.figurashare.ShareConfig;
import com.glamardor.figurashare.channel.ChannelService;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Две горячие клавиши, обе по умолчанию не назначены:
 * на сервере с горой модов свободных клавиш всё равно не осталось.
 */
public final class ShareKeybinds {

    private static final KeyMapping.Category CATEGORY = org.figuramc.figura.FiguraMod.FIGURA_KEY_CATEGORY;

    private static KeyMapping openConfig;
    private static KeyMapping syncNow;

    private ShareKeybinds() {
    }

    public static void register() {
        openConfig = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "figurashare.key.config", InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), CATEGORY));
        syncNow = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "figurashare.key.sync", InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), CATEGORY));
    }

    public static void tick(Minecraft client, ShareConfig config, ChannelService service) {
        if (openConfig == null)
            return;

        while (openConfig.consumeClick())
            client.gui.setScreen(ConfigScreenFactory.create(client.gui.screen(), config));

        while (syncNow.consumeClick()) {
            if (service != null)
                service.syncNow();
        }
    }
}
