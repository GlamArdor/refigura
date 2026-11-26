package com.glamardor.figurashare.gui;

import com.glamardor.figurashare.FiguraShare;
import com.glamardor.figurashare.ShareConfig;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

/** Экран настроек раздачи аватаров пиратам. */
public final class ConfigScreenFactory {

    private ConfigScreenFactory() {
    }

    public static Screen create(@Nullable Screen parent, ShareConfig config) {
        return new ShareConfigScreen(parent, config);
    }
}
