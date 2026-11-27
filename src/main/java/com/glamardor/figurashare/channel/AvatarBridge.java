package com.glamardor.figurashare.channel;

import com.glamardor.figurashare.FiguraShare;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.UserData;
import org.figuramc.figura.backend2.NetworkStuff;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.PermissionPack;
import org.figuramc.figura.permissions.Permissions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Вся работа с самой Figura собрана здесь, чтобы остальной мод про неё не знал.
 * Ничего внутреннего не трогаем: только публичные методы AvatarManager и NetworkStuff.
 */
public final class AvatarBridge {

    /** Максимальный размер аватара, который согласны применить. */
    public static final int MAX_AVATAR_BYTES = 512 * 1024;

    /** Запросы к официальному бэкенду, которые делает мост. */
    private static final Map<UUID, UserData> REQUESTED = new ConcurrentHashMap<>();
    /** UUID -> {когда просили в прошлый раз, сколько раз просили}. */
    private static final Map<UUID, long[]> REQUEST_STATE = new ConcurrentHashMap<>();

    private static final long REQUEST_INTERVAL_MS = 20_000;
    private static final int MAX_REQUEST_TRIES = 10;

    private AvatarBridge() {
    }

    /** Мод Figura вообще загружен? */
    public static boolean available() {
        try {
            Class.forName("org.figuramc.figura.avatar.AvatarManager");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Клиент подключён к официальному бэкенду, то есть может работать мостом. */
    public static boolean backendConnected() {
        try {
            return NetworkStuff.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    public static UUID localPlayerId() {
        return FiguraMod.getLocalPlayerUUID();
    }

    /**
     * Свой аватар. Figura кладёт его под тем UUID, который был на момент надевания:
     * в мире это UUID игрока, а в главном меню — UUID из сессии лаунчера. У пиратских
     * аккаунтов эти два UUID разные, поэтому смотрим оба, иначе аватар «не находится»
     * и молча не публикуется.
     */
    public static byte[] ownAvatar() {
        UUID inWorld = localPlayerId();
        byte[] avatar = loadedAvatar(inWorld);
        if (avatar != null)
            return avatar;

        UUID session = sessionId();
        return session == null || session.equals(inWorld) ? null : loadedAvatar(session);
    }

    public static UUID sessionId() {
        try {
            return Minecraft.getInstance().getUser().getProfileId();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Аватар игрока, который Figura уже держит в памяти. */
    public static byte[] loadedAvatar(UUID id) {
        try {
            Avatar avatar = AvatarManager.getLoadedAvatar(id);
            return avatar == null || avatar.nbt == null ? null : toBytes(avatar.nbt);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Попросить официальный бэкенд отдать аватар игрока, даже если тот далеко.
     * Ответ придёт асинхронно, забирать через {@link #requestedAvatar(UUID)}.
     *
     * Сама Figura подгружает чужой аватар только тогда, когда клиент этого игрока
     * видит. Поэтому тех, кто уже сидел на сервере где-то далеко, приходится
     * запрашивать вручную: иначе мост не переложит их модель никогда.
     *
     * Просим не один раз, а с повторами. Первый запрос легко приходится на момент,
     * когда связь с бэкендом ещё не устоялась, и раньше такой промах означал,
     * что игрок не подгрузится до конца сессии.
     */
    public static void requestFromBackend(UUID id) {
        if (id.version() != 4 || !backendConnected())
            return;
        if (requestedAvatar(id) != null)
            return;                            // уже получили, просить незачем

        long now = System.currentTimeMillis();
        long[] state = REQUEST_STATE.computeIfAbsent(id, key -> new long[]{0, 0});
        synchronized (state) {
            if (state[1] >= MAX_REQUEST_TRIES)
                return;                        // десять попыток без ответа: у человека просто нет аватара
            if (now - state[0] < REQUEST_INTERVAL_MS)
                return;
            state[0] = now;
            state[1]++;
        }

        UserData user = REQUESTED.computeIfAbsent(id, UserData::new);
        try {
            NetworkStuff.getUser(user);
        } catch (Throwable t) {
            FiguraShare.LOGGER.debug("Не запросить аватар у бэкенда", t);
        }
    }

    /** Запрашивали ли мы этого игрока у бэкенда и сколько раз. Для отладки. */
    public static int requestTries(UUID id) {
        long[] state = REQUEST_STATE.get(id);
        return state == null ? 0 : (int) state[1];
    }

    public static byte[] requestedAvatar(UUID id) {
        UserData user = REQUESTED.get(id);
        if (user == null)
            return null;
        try {
            Avatar avatar = user.getMainAvatar();
            return avatar == null || avatar.nbt == null ? null : toBytes(avatar.nbt);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Игрок переоделся на бэкенде: прошлый ответ устарел, при следующем обходе спросим снова. */
    public static void forgetRequest(UUID id) {
        REQUESTED.remove(id);
        REQUEST_STATE.remove(id);
    }

    public static void forgetRequests() {
        REQUESTED.clear();
        REQUEST_STATE.clear();
    }

    /**
     * Показать аватар из канала.
     *
     * Ровно один вызов setAvatar в игровом потоке: он сам снимает прошлый аватар и ставит новый.
     * Разносить снятие и установку по разным тикам оказалось плохой идеей — в промежутке
     * у игрока нет аватара вовсе, и если в этот момент вмешается сама Figura
     * (например, кнопкой «обновить всё»), можно остаться с полусостоянием.
     */
    /** Что именно мы поставили каждому игроку — чтобы отличать свой аватар от чужого и от пустого. */
    private static final Map<UUID, CompoundTag> OURS = new ConcurrentHashMap<>();
    /** Поставленные, но ещё не применённые: setAvatar ждёт в очереди главного потока. */
    private static final Map<UUID, Integer> APPLYING = new ConcurrentHashMap<>();

    public static void apply(UUID id, byte[] gzippedNbt) {
        if (gzippedNbt.length > MAX_AVATAR_BYTES) {
            FiguraShare.LOGGER.warn("Аватар для {} слишком большой ({} байт), пропуск", id, gzippedNbt.length);
            return;
        }
        Minecraft client = Minecraft.getInstance();
        // пока задача ждёт в очереди, сторож не должен счесть аватар потерянным и ставить его второй раз
        // (вторая установка выбрасывала первую, ещё не собранную)
        APPLYING.merge(id, 1, Integer::sum);
        client.execute(() -> {
            try {
                CompoundTag nbt = NbtIo.readCompressed(new ByteArrayInputStream(gzippedNbt),
                        NbtAccounter.create(MAX_AVATAR_BYTES * 32L));
                AvatarManager.setAvatar(id, nbt);
                OURS.put(id, nbt);
            } catch (Throwable t) {
                FiguraShare.LOGGER.error("Не применить аватар для " + id, t);
            } finally {
                APPLYING.computeIfPresent(id, (key, n) -> n > 1 ? n - 1 : null);
            }
        });
    }

    /**
     * Свой аватар из канала: так игрок без бэкенда видит то, что загрузил, как лицензионный
     * видит своё с бэкенда. Ставим «без запроса к бэкенду», иначе Figura на следующем кадре
     * сочла бы его незагруженным, спросила бы снова, и мы ставили бы его по кругу.
     */
    public static void applyOwn(byte[] gzippedNbt, Runnable applied) {
        if (gzippedNbt.length > MAX_AVATAR_BYTES)
            return;
        Minecraft.getInstance().execute(() -> {
            try {
                // пока шла загрузка, игрок мог надеть что-то примерить: примерку не трогаем
                if (!AvatarManager.localUploaded || ownAvatar() != null)
                    return;
                CompoundTag nbt = NbtIo.readCompressed(new ByteArrayInputStream(gzippedNbt),
                        NbtAccounter.create(MAX_AVATAR_BYTES * 32L));
                AvatarManager.setAvatarNoFetch(localPlayerId(), nbt);
                applied.run();
            } catch (Throwable t) {
                FiguraShare.LOGGER.error("Не применить свой аватар", t);
            }
        });
    }

    /** Figura прямо сейчас держит аватар этого игрока? */
    public static boolean hasAvatar(UUID id) {
        try {
            return AvatarManager.getLoadedAvatar(id) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * На месте ли именно наш аватар.
     *
     * Проверять «аватар не null» мало: после своей кнопки «обновить всё» Figura заново
     * заводит игроку пустышку — объект есть, а модели в нём нет, и человек становится
     * невидимым. Сравниваем по самому объекту NBT, который отдавали: дёшево и точно.
     */
    public static boolean hasOurAvatar(UUID id) {
        if (APPLYING.containsKey(id))
            return true;
        CompoundTag ours = OURS.get(id);
        if (ours == null)
            return false;
        try {
            Avatar avatar = AvatarManager.getLoadedAvatar(id);
            return avatar != null && avatar.nbt == ours;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void forgetOurs() {
        OURS.clear();
    }

    /**
     * Снять с игрока аватар совсем.
     *
     * Нужно для ручного лечения невидимок: если Figura держит для игрока пустышку,
     * поверх которой наш аватар не встаёт, проще сначала убрать её целиком.
     */
    public static void forget(UUID id) {
        OURS.remove(id);
        Minecraft.getInstance().execute(() -> {
            try {
                AvatarManager.clearAvatars(id);
            } catch (Throwable t) {
                FiguraShare.LOGGER.warn("Не снять аватар с " + id, t);
            }
        });
    }

    /**
     * Выполнить пинг на аватаре игрока.
     *
     * Ровно то же самое делает сама Figura, когда пинг приходит с её бэкенда,
     * только источник другой — наш плагин на сервере.
     */
    public static void runPing(UUID id, int pingId, byte[] data) {
        Minecraft.getInstance().execute(() -> {
            try {
                Avatar avatar = AvatarManager.getLoadedAvatar(id);
                if (avatar != null)
                    avatar.runPing(pingId, data);
            } catch (Throwable t) {
                FiguraShare.LOGGER.debug("Не выполнить пинг для " + id, t);
            }
        });
    }

    /** Свой собственный пинг: аватар может лежать под любым из двух наших UUID. */
    public static void runOwnPing(int pingId, byte[] data) {
        UUID inWorld = localPlayerId();
        if (loadedAvatar(inWorld) != null) {
            runPing(inWorld, pingId, data);
            return;
        }
        UUID session = sessionId();
        if (session != null && !session.equals(inWorld))
            runPing(session, pingId, data);
    }

    /**
     * Сам объект NBT, который Figura держит для игрока.
     *
     * Нужен, чтобы дёшево замечать смену аватара: сравнить ссылки можно каждую секунду,
     * а вот считать хеш от трёхсот килобайт каждую секунду — уже нет.
     */
    public static CompoundTag rawNbt(UUID id) {
        try {
            Avatar avatar = AvatarManager.getLoadedAvatar(id);
            return avatar == null ? null : avatar.nbt;
        } catch (Throwable t) {
            return null;
        }
    }

    /** У кого мы понизили уровень доступа Figura и что там было до нас. */
    private static final Map<UUID, Permissions.Category> BLOCKED = new ConcurrentHashMap<>();

    /**
     * Спрятать аватар игрока средствами самой Figura.
     *
     * Снимать аватар в лоб бесполезно: у лицензионного игрока Figura тут же скачает его
     * заново с бэкенда, мы снимем опять — и модель мигает у всех на глазах. Зато у неё
     * есть собственный уровень доступа BLOCKED, тот самый, что игрок может выставить
     * руками в меню разрешений. Выставляем его — и Figura сама перестаёт показывать
     * аватар, ничего ни у кого не отнимая.
     *
     * Прежний уровень запоминаем и возвращаем, когда запрет снимут.
     */
    public static void setBlocked(UUID id, boolean blocked) {
        if (blocked == BLOCKED.containsKey(id))
            return;                            // уже в нужном состоянии, дёргать нечего

        Minecraft.getInstance().execute(() -> {
            try {
                PermissionPack.PlayerPermissionPack pack = PermissionManager.get(id);
                if (blocked) {
                    Permissions.Category previous = pack.getCategory();
                    BLOCKED.put(id, previous == Permissions.Category.BLOCKED
                            ? PermissionManager.getDefaultCategory()
                            : previous);
                    pack.setCategory(PermissionManager.CATEGORIES.get(Permissions.Category.BLOCKED));
                } else {
                    Permissions.Category previous = BLOCKED.remove(id);
                    if (previous != null)
                        pack.setCategory(PermissionManager.CATEGORIES.get(previous));
                }
            } catch (Throwable t) {
                FiguraShare.LOGGER.warn("Не сменить уровень доступа Figura для " + id, t);
            }
        });

        if (blocked)
            BLOCKED.putIfAbsent(id, PermissionManager.getDefaultCategory());
    }

    /** Вернуть всем прежние уровни доступа: запрет не должен переживать выход из мира. */
    public static void unblockAll() {
        for (UUID id : new java.util.ArrayList<>(BLOCKED.keySet()))
            setBlocked(id, false);
        BLOCKED.clear();
    }

    public static boolean isBlocked(UUID id) {
        return BLOCKED.containsKey(id);
    }

    /** Уже есть аватар с официального бэкенда? Тогда из канала не перетираем. */
    public static boolean hasBackendAvatar(UUID id) {
        return loadedAvatar(id) != null;
    }

    public static byte[] toBytes(CompoundTag nbt) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            NbtIo.writeCompressed(nbt, out);
            return out.toByteArray();
        } catch (Throwable t) {
            FiguraShare.LOGGER.error("Не упаковать аватар", t);
            return null;
        }
    }
}
