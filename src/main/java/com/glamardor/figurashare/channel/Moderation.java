package com.glamardor.figurashare.channel;

import com.glamardor.figurashare.crypto.Crypto;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Что администрация запретила показывать.
 *
 * Список приходит с сервера и живёт только в памяти: авторитет — плагин, а не наш файл
 * на диске. Зашёл в мир — получил список целиком, дальше приходят изменения.
 *
 * Здесь два разных запрета. Первый — запрет игроку вообще («ban»): не показываем ничего,
 * что от него придёт. Второй — снятие одной конкретной модели («delete»): человек может
 * надеть другую, и она покажется, а вот эта — нет.
 *
 * Снятая модель помечается вместе с ником. Одну и ту же модель могут носить несколько
 * человек, и снятая у нарушителя она не должна пропадать у всех остальных.
 */
public final class Moderation {

    /** Ник в общем виде -> причина. */
    private final Map<String, String> banned = new ConcurrentHashMap<>();
    /** «ник|хеш содержимого» тех моделей, которые сняли. */
    private final Set<String> removed = ConcurrentHashMap.newKeySet();

    public void ban(String nickname, String reason) {
        banned.put(Crypto.normalize(nickname), reason == null ? "" : reason);
    }

    public void unban(String nickname) {
        banned.remove(Crypto.normalize(nickname));
    }

    public void clearBans() {
        banned.clear();
    }

    public boolean isBanned(String nickname) {
        return banned.containsKey(Crypto.normalize(nickname));
    }

    public String reason(String nickname) {
        return banned.getOrDefault(Crypto.normalize(nickname), "");
    }

    public int bans() {
        return banned.size();
    }

    /** Эту модель у этого игрока больше не показываем. */
    public void remove(String nickname, String contentHash) {
        if (contentHash != null)
            removed.add(key(nickname, contentHash));
    }

    public boolean isRemoved(String nickname, String contentHash) {
        return contentHash != null && removed.contains(key(nickname, contentHash));
    }

    /** Вернуть игроку всё, что у него снимали. */
    public void allowAgain(String nickname) {
        String prefix = Crypto.normalize(nickname) + "|";
        removed.removeIf(entry -> entry.startsWith(prefix));
    }

    private static String key(String nickname, String contentHash) {
        return Crypto.normalize(nickname) + "|" + contentHash;
    }

    public void clear() {
        banned.clear();
        removed.clear();
    }
}
