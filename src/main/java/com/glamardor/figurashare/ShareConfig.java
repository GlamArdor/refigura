package com.glamardor.figurashare;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Настройки, которые игрок при желании может поправить руками. По умолчанию всё уже верно. */
public final class ShareConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Читать канал и показывать чужие аватары. */
    public boolean receive = true;

    /** Больше не используется: свой аватар уходит в канал только кнопкой «Загрузить». Оставлено, чтобы старый конфиг читался. */
    public boolean publish = true;

    /** Работать мостом: перекладывать в канал аватары с официального бэкенда. */
    public boolean bridge = true;

    /**
     * Как часто спрашивать «в канале что-то менялось?», секунды.
     * Нужен как подстраховка: обычно сервер сам присылает список, как только он меняется.
     */
    public int pollSeconds = 7;

    /** Версия конфига: нужна, чтобы поправить значения, выбранные до появления опыта. */
    public int version = 0;

    /** Как часто мост проходит по списку игроков, секунды. */
    public int bridgeSeconds = 20;

    /** Сообщать серверу, когда у знакомого ника сменился ключ подписи (в чат это не пишется). */
    public boolean warnOnKeyChange = true;

    /** Отладочное хранилище вместо сервера: путь к папке, пусто — не использовать. */
    public String localFolder = "";

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(FiguraShare.MOD_ID + ".json");
    }

    public static ShareConfig load() {
        Path path = file();
        try {
            if (Files.exists(path)) {
                ShareConfig loaded = GSON.fromJson(Files.readString(path), ShareConfig.class);
                if (loaded != null) {
                    // правки идут по порядку версий: сначала первая, потом вторая
                    if (loaded.version < 1) {
                        // первые сборки опрашивали хранилище раз в 20 секунд, это заметно на глаз
                        loaded.pollSeconds = Math.min(loaded.pollSeconds, 7);
                        loaded.version = 1;
                    }
                    if (loaded.version < 2) {
                        // мост ходил раз в минуту, и человек, зашедший на сервер до нас,
                        // ждал свою модель непозволительно долго
                        loaded.bridgeSeconds = Math.min(loaded.bridgeSeconds, 20);
                        loaded.version = 2;
                    }
                    loaded.save();
                    return loaded;
                }
            }
        } catch (Exception e) {
            FiguraShare.LOGGER.warn("Не прочитать конфиг, беру значения по умолчанию", e);
        }
        ShareConfig config = new ShareConfig();
        config.save();
        return config;
    }

    public void save() {
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(this));
        } catch (Exception e) {
            FiguraShare.LOGGER.warn("Не сохранить конфиг", e);
        }
    }
}
