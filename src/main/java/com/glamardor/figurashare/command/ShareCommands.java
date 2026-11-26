package com.glamardor.figurashare.command;

import com.glamardor.figurashare.ShareConfig;
import com.glamardor.figurashare.channel.ChannelService;
import com.glamardor.figurashare.gui.ConfigScreenFactory;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ShareCommands {

    private ShareCommands() {
    }

    public static void register(ChannelService service, ShareConfig config) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommands.literal("figurashare")
                        .then(ClientCommands.literal("config").executes(context -> {
                            Minecraft client = Minecraft.getInstance();
                            // экран открываем следующим тиком: сейчас ещё закрывается чат
                            client.execute(() -> client.gui.setScreen(ConfigScreenFactory.create(null, config)));
                            return 1;
                        }))
                        .then(ClientCommands.literal("sync").executes(context -> {
                            if (require(context.getSource(), service)) {
                                service.syncNow();
                                reply(context.getSource(), "Синхронизирую канал...");
                            }
                            return 1;
                        }))
                        // то же самое, но с нуля: забыть, что уже показано, и переставить всем
                        .then(ClientCommands.literal("reload").executes(context -> {
                            if (require(context.getSource(), service)) {
                                service.reloadEveryone();
                                reply(context.getSource(), "Перезагружаю аватары всех игроков из канала...");
                            }
                            return 1;
                        }))
                        // лечение невидимок: снять аватар начисто и поставить заново
                        .then(ClientCommands.literal("fix")
                                .executes(context -> {
                                    if (require(context.getSource(), service)) {
                                        service.fixPlayers(null);
                                        reply(context.getSource(), "Переставляю аватары всем заново...");
                                    }
                                    return 1;
                                })
                                .then(ClientCommands.argument("ник", StringArgumentType.word())
                                        .suggests(ShareCommands::onlinePlayers)
                                        .executes(context -> {
                                            if (require(context.getSource(), service)) {
                                                String nickname = StringArgumentType.getString(context, "ник");
                                                service.fixPlayers(nickname);
                                                reply(context.getSource(), "Переставляю аватар игрока " + nickname);
                                            }
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("publish").executes(context -> {
                            if (require(context.getSource(), service)) {
                                service.publishNow();
                                reply(context.getSource(), "Выкладываю свой аватар...");
                            }
                            return 1;
                        }))
                        .then(ClientCommands.literal("status").executes(context -> {
                            if (require(context.getSource(), service))
                                reply(context.getSource(), service.status());
                            return 1;
                        }))
                        .then(ClientCommands.literal("player")
                                .then(ClientCommands.argument("ник", StringArgumentType.word())
                                        .suggests(ShareCommands::onlinePlayers)
                                        .executes(context -> {
                                            if (require(context.getSource(), service)) {
                                                String nickname = StringArgumentType.getString(context, "ник");
                                                service.reloadPlayer(nickname);
                                                reply(context.getSource(), "Перечитываю аватар игрока " + nickname);
                                            }
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("debug").executes(context -> {
                            if (require(context.getSource(), service))
                                reply(context.getSource(), "\n" + service.debugReport());
                            return 1;
                        }))
                        .then(ClientCommands.literal("who")
                                .then(ClientCommands.argument("ник", StringArgumentType.word())
                                        .suggests(ShareCommands::onlinePlayers)
                                        .executes(context -> {
                                            if (require(context.getSource(), service)) {
                                                String nickname = StringArgumentType.getString(context, "ник");
                                                service.describeEntry(nickname);
                                                reply(context.getSource(), "Смотрю, кто выложил аватар " + nickname);
                                            }
                                            return 1;
                                        })))
                        // сброс ключа спрятан за подтверждением: случайно его не сделать,
                        // а у тех, кто дошёл сюда осознанно, это останется в истории канала
                        .then(ClientCommands.literal("resetkey")
                                .executes(context -> {
                                    reply(context.getSource(), "Сброс ключа подписи означает, что все ваши прошлые "
                                            + "публикации перестанут считаться вашими. Если это точно нужно: "
                                            + "/figurashare resetkey confirm");
                                    return 1;
                                })
                                .then(ClientCommands.literal("confirm").executes(context -> {
                                    if (require(context.getSource(), service))
                                        reply(context.getSource(), "Новый ключ подписи: " + service.resetIdentity());
                                    return 1;
                                })))
                        .executes(context -> {
                            if (require(context.getSource(), service))
                                reply(context.getSource(), service.status());
                            return 1;
                        })));
    }

    /** Ники дополняются по списку игроков на сервере — набирать вручную не надо. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> onlinePlayers(
            com.mojang.brigadier.context.CommandContext<FabricClientCommandSource> context,
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() != null) {
            String typed = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
            for (net.minecraft.client.multiplayer.PlayerInfo entry : client.getConnection().getOnlinePlayers()) {
                String name = entry.getProfile().name();
                if (name != null && name.toLowerCase(java.util.Locale.ROOT).startsWith(typed))
                    builder.suggest(name);
            }
        }
        return builder.buildFuture();
    }

    private static boolean require(FabricClientCommandSource source, ChannelService service) {
        if (service != null)
            return true;
        reply(source, "Канал не настроен: нет ключа и репозитория в сборке, а localFolder в конфиге пуст");
        return false;
    }

    private static void reply(FabricClientCommandSource source, String message) {
        source.sendFeedback(Component.literal("[Figura Share] " + message));
    }
}
