package com.glamardor.figurashare.channel;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * Кому в списке игроков рисовать наш значок.
 *
 * Значок означает «пиратский аккаунт, который пользуется нашей системой». Лицензионных
 * он не касается: у них есть собственный значок Figura, и вешать поверх ещё один смысла
 * нет — их модели в канале лежат у всех подряд, потому что туда их перекладывает мост.
 *
 * Пирата видно по версии UUID: настоящий выдаёт Mojang и он четвёртой версии,
 * а оффлайновый считается от ника и получается третьей.
 *
 * А вот кто с модом — клиенту неизвестно: подписка на канал видна только серверу.
 * Поэтому список присылает плагин. Если плагина нет, обходимся догадкой: файл пирата
 * лежит в канале только если он его туда сам и выложил, то есть мод у него есть.
 */
public final class ChannelBadges {

    private static final Identifier FONT = Identifier.fromNamespaceAndPath("figurashare", "badges");
    // символ из приватной области Unicode: под ним лежит наш череп в шрифте badges
    private static final String GLYPH = "";

    /** Чей файл лежит в канале. Запасной признак, когда плагина на сервере нет. */
    private static final Set<UUID> IN_CHANNEL = ConcurrentHashMap.newKeySet();
    /** Кто с модом — по данным плагина. */
    private static final Set<UUID> WITH_MOD = ConcurrentHashMap.newKeySet();

    private static volatile boolean modListKnown;

    /** Отмечается при первом же обращении из списка игроков — так видно, что миксин применился. */
    public static volatile boolean tabHookAlive;

    private ChannelBadges() {
    }

    /** Есть файл этого игрока в канале или нет. */
    public static void mark(UUID id, boolean present) {
        if (id == null)
            return;
        if (present)
            IN_CHANNEL.add(id);
        else
            IN_CHANNEL.remove(id);
    }

    /** Список с сервера: у кого стоит мод. */
    public static void setModList(Collection<UUID> ids) {
        WITH_MOD.clear();
        WITH_MOD.addAll(ids);
        modListKnown = true;
    }

    public static boolean modListKnown() {
        return modListKnown;
    }

    /** У игрока стоит мод (по списку плагина): его пинги и аватар идут через сервер от него самого. */
    public static boolean hasMod(UUID id) {
        return id != null && WITH_MOD.contains(id);
    }

    public static int withMod() {
        return WITH_MOD.size();
    }

    public static void clear() {
        IN_CHANNEL.clear();
        WITH_MOD.clear();
        modListKnown = false;
    }

    public static boolean has(UUID id) {
        if (id == null || id.version() == 4)
            return false;                     // лицензионных не помечаем
        return modListKnown ? WITH_MOD.contains(id) : IN_CHANNEL.contains(id);
    }

    public static Component badge() {
        return Component.literal(GLYPH).setStyle(Style.EMPTY.withFont(new net.minecraft.network.chat.FontDescription.Resource(FONT)).withColor(0xD8D8E4));
    }
}
