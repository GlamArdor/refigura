package com.glamardor.figurashare;

import com.glamardor.figurashare.channel.AvatarBridge;
import com.glamardor.figurashare.channel.ChannelService;
import com.glamardor.figurashare.command.ShareCommands;
import com.glamardor.figurashare.gui.ShareKeybinds;
import com.glamardor.figurashare.net.ShareNet;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

public final class FiguraShareClient implements ClientModInitializer {

    private static ChannelService service;
    private static ShareConfig config;

    public static ChannelService service() {
        return service;
    }

    public static ShareConfig config() {
        return config;
    }

    @Override
    public void onInitializeClient() {
        if (!AvatarBridge.available()) {
            FiguraShare.LOGGER.warn("Figura не найдена, {} работать не будет", FiguraShare.MOD_NAME);
            return;
        }

        config = ShareConfig.load();
        ShareKeybinds.register();
        ShareNet.register();

        // хранилище теперь на самом игровом сервере, настраивать нечего:
        // ни ключей, ни адресов, ни токенов в моде больше нет
        service = new ChannelService(config);

        ShareCommands.register(service, config);

        // гардероб Figura загружает и удаляет свою модель в канале через это
        ChannelService channel = service;
        org.figuramc.figura.backend2.ServerPlugin.channel = new org.figuramc.figura.backend2.ServerPlugin.Channel() {
            @Override
            public boolean canUpload() {
                return ShareNet.welcomed() || ShareNet.linked();
            }

            @Override
            public void upload(byte[] avatar, java.util.function.Consumer<Boolean> done) {
                channel.upload(avatar, done);
            }

            @Override
            public void delete() {
                channel.deleteOwn();
            }

            @Override
            public void loadOwn() {
                channel.loadOwn();
            }

            @Override
            public void backendChanged(java.util.UUID id) {
                channel.onBackendChanged(id);
            }
        };

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ShareKeybinds.tick(client, config, service);
            ShareNet.tick();
            if (service != null)
                service.tick(client);
        });
        // и при первом входе, и при каждой смене сервера за прокси
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> ShareNet.onJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ShareNet.reset();
            if (service != null)
                service.onLeaveWorld();
        });

        FiguraShare.LOGGER.info("{} запущен", FiguraShare.MOD_NAME);
    }
}
