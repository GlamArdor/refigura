package com.glamardor.figurashare.channel;

import com.glamardor.figurashare.FiguraShare;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

/**
 * Запасной способ показать значок в списке игроков.
 *
 * Основной путь — перехват метода, который строит имя. Но в этот же метод пишет и сама Figura,
 * и если её перехват отработает первым и завершит метод, наш уже не выполнится. Здесь мы
 * ничего не перехватываем: {@code PlayerListEntry.setDisplayName} публичный, и мы просто
 * дописываем значок к имени, с которым Figura потом спокойно работает дальше.
 *
 * Включается сам, только если основной путь не подал признаков жизни.
 */
public final class TabBadges {

    /** Кому мы уже дописали значок и что при этом получилось. */
    private static final Map<UUID, Component> WRITTEN = new ConcurrentHashMap<>();
    /** Что стояло у игрока до нас — чтобы вернуть, когда значок больше не нужен. */
    private static final Map<UUID, Component> ORIGINAL = new ConcurrentHashMap<>();

    private static boolean warned;

    private TabBadges() {
    }

    public static void tick() {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null)
            return;

        // основной путь жив — второй раз значок не нужен
        if (ChannelBadges.tabHookAlive)
            return;

        for (PlayerInfo entry : client.getConnection().getOnlinePlayers()) {
            if (entry.getProfile() == null)
                continue;

            UUID id = entry.getProfile().id();
            Component current = entry.getTabListDisplayName();

            if (!ChannelBadges.has(id)) {
                // значок больше не нужен: если имя писали мы, возвращаем прежнее
                Component written = WRITTEN.remove(id);
                Component original = ORIGINAL.remove(id);
                if (written != null && current == written)
                    entry.setTabListDisplayName(original);
                continue;
            }

            if (current != null && current == WRITTEN.get(id))
                continue;                       // это наш же текст, ничего не делаем

            // имя без оформления команд трогать безопасно; если сервер выдал своё
            // оформленное имя, берём его как основу и дописываем значок в конец
            Component base = current != null ? current : Component.literal(entry.getProfile().name());
            Component withBadge = Component.empty().append(base).append(Component.literal(" ")).append(ChannelBadges.badge());

            ORIGINAL.put(id, current == null ? Component.literal(entry.getProfile().name()) : current);
            entry.setTabListDisplayName(withBadge);
            WRITTEN.put(id, withBadge);

            if (!warned) {
                warned = true;
                FiguraShare.LOGGER.info("Перехват списка игроков не сработал, значки ставлю напрямую");
            }
        }
    }

    public static void clear() {
        WRITTEN.clear();
        ORIGINAL.clear();
        warned = false;
    }
}
