package com.glamardor.figurashare.net;

import com.glamardor.figurashare.FiguraShare;
import com.glamardor.figurashare.FiguraShareClient;
import com.glamardor.figurashare.ShareConfig;
import com.glamardor.figurashare.channel.AvatarBridge;
import com.glamardor.figurashare.channel.ChannelService;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import org.figuramc.figura.backend2.ServerPlugin;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Разговор с плагином на сервере.
 *
 * Через него ходят две вещи: пинги Figura и уведомления «я сменил аватар».
 * Пинги — это сигналы, которыми скрипт аватара говорит окружающим «проиграй анимацию»
 * или «спрячь шлем». В обычной Figura они ходят через её бэкенд, куда пиратские
 * аккаунты не подключаются, поэтому их аватары стоят неподвижно.
 *
 * Если плагина на сервере нет, всё молча выключается: мод работает как раньше.
 */
public final class ShareNet {

    private static final byte TYPE_PING = 1;
    private static final byte TYPE_AVATAR = 2;
    private static final byte TYPE_BAN = 3;
    private static final byte TYPE_UNBAN = 4;
    private static final byte TYPE_DELETE = 5;
    private static final byte TYPE_BANLIST = 6;
    private static final byte TYPE_CLEANUP = 7;
    private static final byte TYPE_CLEANED = 8;
    private static final byte TYPE_PING_FOR = 9;
    private static final byte TYPE_UNDELETE = 10;
    private static final byte TYPE_MODLIST = 11;
    private static final byte TYPE_KEYWARN = 12;

    // хранилище моделей на сервере
    private static final byte TYPE_PUT_BEGIN = 20;
    private static final byte TYPE_PUT_CHUNK = 21;
    private static final byte TYPE_REMOVE = 22;
    private static final byte TYPE_REQUEST = 23;
    private static final byte TYPE_INDEX = 30;
    private static final byte TYPE_DATA_BEGIN = 31;
    private static final byte TYPE_DATA_CHUNK = 32;
    private static final byte TYPE_PUT_OK = 33;
    private static final byte TYPE_PUT_FAIL = 34;

    // рукопожатие с плагином 2.1+: ответил – режим плагина, молчит – старый плагин
    private static final byte TYPE_HELLO = 40;
    private static final byte TYPE_WELCOME = 41;
    private static final byte TYPE_BRIDGES = 42;
    private static final int PROTOCOL = 1;
    private static final int HELLO_TRIES = 4;

    private static volatile boolean welcomed;
    private static volatile int helloTries;
    private static volatile long nextHello;
    /** Связь с бэкендом, о которой мы сказали плагину в прошлый раз. */
    private static volatile boolean toldBackend;

    /**
     * Размер куска при пересылке модели.
     *
     * От клиента к серверу Minecraft пропускает не больше 32767 байт в одном пакете,
     * поэтому режем с запасом на заголовки.
     */
    private static final int CHUNK = 24_000;

    /** Незаконченная посылка с сервера: собираем куски, пока не придут все. */
    private static final Map<String, byte[]> INCOMING = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Integer> INCOMING_LEFT = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Отправитель у сообщений от сервера. Плагин подставляет UUID отправителя сам,
     * а нулевой не может получиться ни у одного игрока — поэтому по нему и отличаем
     * решение администрации от того, что прислал чей-то клиент.
     */
    private static final UUID SERVER = new UUID(0, 0);

    /** Больше этого не отправляем и не принимаем: у плагина такой же предел. */
    private static final int MAX_BODY = 4096;

    private static final AtomicLong pingsSent = new AtomicLong();
    private static final AtomicLong pingsReceived = new AtomicLong();
    /** Пришли, но выполнять было некому: аватар этого игрока показываем не мы. */
    private static final AtomicLong pingsSkipped = new AtomicLong();
    /** Сколько чужих пингов переслали мы сами. */
    private static final AtomicLong pingsBridged = new AtomicLong();
    /** Сколько повторов отсеяли на приёме. */
    private static final AtomicLong pingsDuplicated = new AtomicLong();

    /** Недавно проигранные чужие пинги: ключ -> когда. */
    private static final java.util.Map<String, Long> RECENT = new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile boolean loggedFailure;
    private static volatile boolean loggedFirstPing;
    private static volatile boolean loggedFirstIncoming;

    private ShareNet() {
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(SharePayload.ID, SharePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SharePayload.ID, SharePayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(SharePayload.ID,
                (payload, context) -> handle(payload.data()));
        // В одиночной игре встроенный сервер знает тип пакета, но не получает его, а Fabric API для 26.4
        // в таком случае рвёт соединение («Unknown addon») и выкидывает игрока из своего же мира.
        // Пустой получатель на стороне сервера: сам сервер раздачей не занимается, это работа плагина.
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(SharePayload.ID,
                (payload, context) -> { });
    }

    /**
     * Сервер объявил, что понимает наш канал.
     *
     * Это только для показа в статусе. Отправку по этому признаку не запрещаем:
     * объявление канала (`minecraft:register`) идёт от сервера к клиенту один раз при
     * входе, и если плагин поставили позже, или прокси не пропустил объявление,
     * признак останется ложным, хотя сам плагин на месте. Лишний пакет никому не мешает:
     * сервер без плагина просто выбросит неизвестный канал.
     */
    public static boolean linked() {
        try {
            return ClientPlayNetworking.canSend(SharePayload.ID);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Мы в игре, отправлять есть куда. */
    private static boolean inGame() {
        return Minecraft.getInstance().getConnection() != null;
    }

    public static long sent() {
        return pingsSent.get();
    }

    public static long received() {
        return pingsReceived.get();
    }

    public static long skipped() {
        return pingsSkipped.get();
    }

    public static long bridged() {
        return pingsBridged.get();
    }

    public static long duplicated() {
        return pingsDuplicated.get();
    }

    public static void reset() {
        pingsSent.set(0);
        pingsReceived.set(0);
        pingsSkipped.set(0);
        pingsBridged.set(0);
        pingsDuplicated.set(0);
        RECENT.clear();
        loggedFailure = false;
        loggedFirstPing = false;
        loggedFirstIncoming = false;
        INCOMING.clear();
        INCOMING_LEFT.clear();
        leavePluginMode();
        ChannelService service = FiguraShareClient.service();
        if (service != null && service.server() != null)
            service.server().reset();
    }

    // -- рукопожатие -- //

    /**
     * Вошли на сервер: при первом входе и после каждой смены сервера за прокси.
     * Прежний сервер мог быть с плагином, новый – без, поэтому всё начинаем заново.
     */
    public static void onJoin() {
        leavePluginMode();
        helloTries = 0;
        nextHello = System.currentTimeMillis() + 500;
    }

    private static void leavePluginMode() {
        welcomed = false;
        helloTries = HELLO_TRIES;              // до следующего входа не спрашиваем
        if (ServerPlugin.active())
            Minecraft.getInstance().execute(() -> {
                ServerPlugin.set(false, "", 0);
                ChannelService service = FiguraShareClient.service();
                if (service != null)
                    service.onPluginMode(false);
            });
    }

    /**
     * Каждый тик: спросить плагин, пока не ответит (четыре попытки, дальше считаем,
     * что плагин старый или его нет), а после ответа – сообщать, когда связь
     * с бэкендом появилась или пропала: от этого зависит, мост ли мы.
     */
    public static void tick() {
        if (!inGame())
            return;
        boolean backend = AvatarBridge.backendConnected();
        if (welcomed) {
            if (backend != toldBackend)
                hello(backend);
            return;
        }
        long now = System.currentTimeMillis();
        if (helloTries >= HELLO_TRIES || now < nextHello)
            return;
        helloTries++;
        nextHello = now + 3000L * helloTries;
        hello(backend);
        if (helloTries == HELLO_TRIES) {
            FiguraShare.LOGGER.info("Плагин на сервере не ответил на рукопожатие: {}",
                    linked() ? "старая версия, работаем по-старому" : "канал не объявлен, плагина нет");
            // и старый плагин хранит модели: свою показываем из канала, как в режиме плагина
            ChannelService service = FiguraShareClient.service();
            if (service != null && linked())
                Minecraft.getInstance().execute(service::ensureOwn);
        }
    }

    private static void hello(boolean backend) {
        toldBackend = backend;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(48);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_HELLO);
            out.writeInt(PROTOCOL);
            out.writeUTF(org.figuramc.figura.FiguraMod.VERSION.toString());
            out.writeBoolean(backend);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /** Плагин ответил: включаем режим плагина. Приходит в игровом потоке. */
    private static void onWelcome(DataInputStream in) throws Exception {
        int protocol = in.readInt();
        String version = in.readUTF();
        int bridges = in.readInt();
        boolean first = !welcomed;
        welcomed = true;
        ServerPlugin.set(true, version, bridges);
        if (first) {
            FiguraShare.LOGGER.info("Плагин FiguraShareBridge {} (протокол {}), мостов {}: режим плагина",
                    version, protocol, bridges);
            ChannelService service = FiguraShareClient.service();
            if (service != null)
                service.onPluginMode(true);
        }
    }

    public static boolean welcomed() {
        return welcomed;
    }

    // -- отправка -- //

    /**
     * Наш пинг уходит остальным.
     *
     * Вызывается из перехвата собственного метода Figura: там он для пиратов
     * упирается в отсутствие связи с бэкендом и не делает ничего.
     */
    public static void outgoingPing(int id, boolean sync, byte[] data) {
        if (!inGame())
            return;
        if (!loggedFirstPing) {
            loggedFirstPing = true;
            FiguraShare.LOGGER.info("Первый пинг перехвачен (id {}, {} Б). Сервер канал объявил: {}",
                    id, data == null ? 0 : data.length, linked() ? "да" : "нет");
        }
        byte[] payload = data == null ? new byte[0] : data;
        if (payload.length > MAX_BODY - 16)
            return;

        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 16);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_PING);
            out.writeInt(id);
            out.writeBoolean(sync);
            out.writeInt(payload.length);
            out.write(payload);
            out.flush();
            send(bytes.toByteArray());
            pingsSent.incrementAndGet();
        } catch (Exception e) {
            logFailure(e);
        }

        // при включённом «Sync Pings» Figura ждёт, что пинг вернётся с бэкенда и
        // выполнится уже оттуда. У пирата он не вернётся никогда, поэтому запускаем сами
        if (sync && !AvatarBridge.backendConnected())
            AvatarBridge.runOwnPing(id, payload);
    }

    /**
     * Переслать дальше пинг, который Figura принесла нам с бэкенда.
     *
     * Так пираты видят пинги лицензионных игроков, у которых нашего мода нет:
     * сами те послать их пиратам не могут, а мы можем.
     *
     * Формат буфера ровно тот, что разбирает сама Figura: UUID владельца, номер пинга,
     * байт синхронизации, дальше данные.
     */
    public static void bridgeBackendPing(java.nio.ByteBuffer buffer) {
        if (!inGame())
            return;
        ShareConfig config = FiguraShareClient.config();
        if (config != null && !config.bridge)
            return;                             // мост выключен в настройках

        UUID owner = new UUID(buffer.getLong(), buffer.getLong());
        if (owner.equals(AvatarBridge.localPlayerId()))
            return;
        // вне режима плагина аватар, который показали мы сами, бэкенд Figura пинговать
        // не может: раз пинг пришёл оттуда, значит игрок лицензионный и пересылать есть смысл.
        // В режиме плагина из канала показаны все, и лицензионные тоже
        if (!ServerPlugin.active() && AvatarBridge.hasOurAvatar(owner))
            return;
        // у кого есть мод, тот шлёт пинги через сервер сам
        if (ServerPlugin.active() && com.glamardor.figurashare.channel.ChannelBadges.hasMod(owner))
            return;

        int id = buffer.getInt();
        buffer.get();                           // флаг синхронизации, получателю не нужен
        byte[] data = new byte[buffer.remaining()];
        buffer.get(data);
        if (data.length > MAX_BODY - 32)
            return;

        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(data.length + 32);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_PING_FOR);
            out.writeLong(owner.getMostSignificantBits());
            out.writeLong(owner.getLeastSignificantBits());
            out.writeInt(id);
            out.writeInt(data.length);
            out.write(data);
            out.flush();
            send(bytes.toByteArray());
            pingsBridged.incrementAndGet();
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /**
     * Выполнять ли пинг, пришедший с бэкенда Figura.
     *
     * Вне режима плагина – да, как в Figura. В режиме плагина пинги чужих аватаров
     * приходят через сервер: игрок с модом шлёт их туда сам, а за игрока с обычной Figura
     * их пересылает мост. Себе плагин нашу же пересылку не вернёт, поэтому пинг игрока
     * без мода выполняем здесь, отметив его, чтобы копия от другого моста не сыграла дважды.
     */
    public static boolean runBackendPingHere(java.nio.ByteBuffer buffer) {
        if (!ServerPlugin.active())
            return true;
        UUID owner = new UUID(buffer.getLong(), buffer.getLong());
        if (owner.equals(AvatarBridge.localPlayerId()))
            return true;                        // свой пинг, вернувшийся с бэкенда
        if (com.glamardor.figurashare.channel.ChannelBadges.hasMod(owner))
            return false;                       // придёт через сервер от него самого
        int id = buffer.getInt();
        buffer.get();
        byte[] data = new byte[buffer.remaining()];
        buffer.get(data);
        if (!firstCopy(owner, id, data)) {
            pingsDuplicated.incrementAndGet();
            return false;
        }
        return true;
    }

    /** Сказать остальным, что аватар такого-то игрока в канале обновился. */
    public static void avatarChanged(String nickname) {
        if (!inGame() || nickname == null || nickname.isBlank())
            return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_AVATAR);
            out.writeUTF(nickname);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }

    private static void send(byte[] body) {
        try {
            ClientPlayNetworking.send(new SharePayload(body));
        } catch (Throwable t) {
            logFailure(t);
        }
    }

    private static void logFailure(Throwable t) {
        if (loggedFailure)
            return;
        loggedFailure = true;
        FiguraShare.LOGGER.warn("Не отправить сообщение через сервер: {}", t.toString());
    }

    // -- приём -- //

    /**
     * Формат ровно тот, что рассылает плагин: UUID отправителя, ник, дальше наше тело.
     * Отправителя приписывает сам сервер, поэтому подделать его нельзя.
     */
    private static void handle(byte[] message) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
            UUID sender = new UUID(in.readLong(), in.readLong());
            String senderName = in.readUTF();
            byte type = in.readByte();

            switch (type) {
                case TYPE_PING -> {
                    int id = in.readInt();
                    in.readBoolean();               // sync, для получателя разницы нет
                    int length = in.readInt();
                    if (length < 0 || length > MAX_BODY)
                        return;
                    byte[] data = new byte[length];
                    in.readFully(data);

                    if (!loggedFirstIncoming) {
                        loggedFirstIncoming = true;
                        FiguraShare.LOGGER.info("Первый пинг с сервера: от {} (id {}), аватар наш: {}",
                                senderName, id, AvatarBridge.hasOurAvatar(sender) ? "да" : "нет");
                    }
                    // выполняем пинг только для тех аватаров, которые сами и показали:
                    // остальных обслуживает Figura, и её пинг придёт своим путём
                    if (AvatarBridge.hasOurAvatar(sender)) {
                        AvatarBridge.runPing(sender, id, data);
                        pingsReceived.incrementAndGet();
                    } else {
                        pingsSkipped.incrementAndGet();
                    }
                }
                case TYPE_AVATAR -> {
                    String nickname = in.readUTF();
                    ChannelService service = FiguraShareClient.service();
                    if (service != null)
                        service.onAvatarChanged(nickname);
                }
                case TYPE_PING_FOR -> {
                    UUID owner = new UUID(in.readLong(), in.readLong());
                    int id = in.readInt();
                    int length = in.readInt();
                    if (length < 0 || length > MAX_BODY)
                        return;
                    byte[] data = new byte[length];
                    in.readFully(data);

                    if (owner.equals(AvatarBridge.localPlayerId()))
                        return;
                    if (!AvatarBridge.hasOurAvatar(owner)) {
                        pingsSkipped.incrementAndGet();
                        return;
                    }
                    // тот же пинг мог переслать не один мост; сервер такие отсеивает,
                    // но проверим и здесь: анимация, сыгравшая дважды, заметна сразу
                    if (!firstCopy(owner, id, data)) {
                        pingsDuplicated.incrementAndGet();
                        return;
                    }
                    AvatarBridge.runPing(owner, id, data);
                    pingsReceived.incrementAndGet();
                }
                // хранилище: список, куски моделей и ответы на заливку — только от сервера
                case TYPE_INDEX, TYPE_DATA_BEGIN, TYPE_DATA_CHUNK, TYPE_PUT_OK, TYPE_PUT_FAIL -> {
                    if (!SERVER.equals(sender))
                        return;
                    storage(type, in);
                }
                case TYPE_WELCOME -> {
                    if (SERVER.equals(sender))
                        onWelcome(in);
                }
                case TYPE_BRIDGES -> {
                    if (SERVER.equals(sender))
                        ServerPlugin.setBridges(in.readInt());
                }
                // всё остальное — решения администрации, и слушаем мы их только от сервера
                case TYPE_BAN, TYPE_UNBAN, TYPE_DELETE, TYPE_BANLIST, TYPE_CLEANUP, TYPE_UNDELETE, TYPE_MODLIST -> {
                    if (!SERVER.equals(sender)) {
                        FiguraShare.LOGGER.warn("Игрок {} пытался прислать команду модерации, пропуск", senderName);
                        return;
                    }
                    moderation(type, in);
                }
                default -> FiguraShare.LOGGER.debug("Неизвестный тип сообщения {} от {}", type, senderName);
            }
        } catch (Exception e) {
            FiguraShare.LOGGER.debug("Не разобрать сообщение с сервера", e);
        }
    }

    /** Всё, что относится к хранилищу моделей на сервере. */
    private static void storage(byte type, DataInputStream in) throws Exception {
        ChannelService service = FiguraShareClient.service();
        com.glamardor.figurashare.storage.ServerStorage server = service == null ? null : service.server();
        if (server == null)
            return;

        switch (type) {
            case TYPE_INDEX -> {
                int count = in.readInt();
                Map<String, String> listing = new HashMap<>();
                for (int i = 0; i < count && i < 4096; i++)
                    listing.put(in.readUTF(), in.readUTF());
                // хвост от плагина 2.1+: чьи модели залиты самими владельцами
                java.util.Set<String> owners = new java.util.HashSet<>();
                if (in.available() >= 4) {
                    int owned = in.readInt();
                    for (int i = 0; i < owned && i < 4096; i++)
                        owners.add(in.readUTF());
                }
                server.onIndex(listing, owners);
                service.onIndex();
            }
            case TYPE_DATA_BEGIN -> {
                String nickname = in.readUTF();
                String hash = in.readUTF();
                int size = in.readInt();
                int chunks = in.readInt();
                if (size <= 0 || size > 4 * 1024 * 1024 || chunks <= 0 || chunks > 512)
                    return;
                INCOMING.put(hash, new byte[size]);
                INCOMING_LEFT.put(hash, chunks);
            }
            case TYPE_DATA_CHUNK -> {
                String nickname = in.readUTF();
                String hash = in.readUTF();
                int index = in.readInt();
                int length = in.readInt();
                byte[] part = new byte[Math.max(0, length)];
                in.readFully(part);

                byte[] whole = INCOMING.get(hash);
                Integer left = INCOMING_LEFT.get(hash);
                if (whole == null || left == null)
                    return;
                int offset = index * CHUNK;
                if (offset < 0 || offset + part.length > whole.length)
                    return;
                System.arraycopy(part, 0, whole, offset, part.length);

                if (left - 1 > 0) {
                    INCOMING_LEFT.put(hash, left - 1);
                    return;
                }
                INCOMING.remove(hash);
                INCOMING_LEFT.remove(hash);
                server.onData(nickname, whole);
            }
            case TYPE_PUT_OK -> {
                String nickname = in.readUTF();
                in.readUTF();
                server.onPutResult(nickname, true, null);
            }
            case TYPE_PUT_FAIL -> {
                String nickname = in.readUTF();
                String reason = in.readUTF();
                server.onPutResult(nickname, false, reason);
                FiguraShare.LOGGER.warn("Сервер отказал в заливке модели {}: {}", nickname, reason);
            }
            default -> {
            }
        }
    }

    /** Не проигрывали ли мы ровно этот пинг только что. */
    private static boolean firstCopy(UUID owner, int id, byte[] data) {
        String key = owner + ":" + id + ":" + java.util.Arrays.hashCode(data);
        long now = System.currentTimeMillis();
        Long seen = RECENT.get(key);
        if (seen != null && now - seen < 500)
            return false;
        RECENT.put(key, now);
        if (RECENT.size() > 256)
            RECENT.values().removeIf(time -> now - time > 5000);
        return true;
    }

    private static void moderation(byte type, DataInputStream in) throws Exception {
        // список тех, у кого стоит мод: нужен для значка в табе, сервису он не интересен
        if (type == TYPE_MODLIST) {
            int count = in.readInt();
            java.util.List<UUID> ids = new java.util.ArrayList<>();
            for (int i = 0; i < count && i < 4096; i++)
                ids.add(new UUID(in.readLong(), in.readLong()));
            com.glamardor.figurashare.channel.ChannelBadges.setModList(ids);
            return;
        }

        ChannelService service = FiguraShareClient.service();
        if (service == null)
            return;

        switch (type) {
            case TYPE_BAN -> service.onBan(in.readUTF(), in.readUTF());
            case TYPE_UNBAN -> service.onUnban(in.readUTF());
            case TYPE_DELETE -> service.onDelete(in.readUTF(), in.readUTF());
            case TYPE_UNDELETE -> service.onUndelete(in.readUTF());
            case TYPE_BANLIST -> {
                int count = in.readInt();
                Map<String, String> bans = new HashMap<>();
                for (int i = 0; i < count && i < 4096; i++)
                    bans.put(in.readUTF(), in.readUTF());
                service.onBanList(bans);
            }
            case TYPE_CLEANUP -> service.onCleanupRequest(in.readUTF());
            default -> {
            }
        }
    }

    /**
     * Сообщить серверу, что у игрока сменился ключ подписи.
     *
     * В чат игрокам это больше не пишется: им такое ничего не говорит. Плагин напишет
     * строку в консоль сервера, а повторы от соседей отсеет сам.
     */
    public static void keyChanged(String nickname, String fingerprint) {
        if (!inGame())
            return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_KEYWARN);
            out.writeUTF(nickname);
            out.writeUTF(fingerprint);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /**
     * Залить свою модель на сервер.
     *
     * Целиком одним пакетом не выйдет: от клиента к серверу проходит не больше 32767 байт,
     * поэтому сначала объявляем размер, потом шлём куски. Собирает их обратно плагин.
     */
    public static void uploadAvatar(String nickname, byte[] data) {
        if (!inGame() || data == null || data.length == 0)
            return;
        int chunks = Math.max(1, (data.length + CHUNK - 1) / CHUNK);
        String hash = com.glamardor.figurashare.crypto.Crypto.hash(data);
        try {
            ByteArrayOutputStream head = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(head);
            out.writeByte(TYPE_PUT_BEGIN);
            out.writeUTF(nickname);
            out.writeUTF(hash);
            out.writeInt(data.length);
            out.writeInt(chunks);
            out.flush();
            send(head.toByteArray());

            for (int i = 0; i < chunks; i++) {
                int from = i * CHUNK;
                int length = Math.min(CHUNK, data.length - from);
                ByteArrayOutputStream body = new ByteArrayOutputStream(length + 64);
                DataOutputStream chunk = new DataOutputStream(body);
                chunk.writeByte(TYPE_PUT_CHUNK);
                chunk.writeUTF(hash);
                chunk.writeInt(i);
                chunk.writeInt(length);
                chunk.write(data, from, length);
                chunk.flush();
                send(body.toByteArray());
            }
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /** Попросить у сервера чужую модель. */
    public static void requestAvatar(String nickname) {
        if (!inGame())
            return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_REQUEST);
            out.writeUTF(nickname);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /** Снять свою модель с сервера: снял аватар — остальные тоже перестают его видеть. */
    public static void removeAvatar(String nickname) {
        if (!inGame())
            return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_REMOVE);
            out.writeUTF(nickname);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }

    /** Сказать серверу, что файл аватара из канала убран и напоминать больше не надо. */
    public static void cleaned(String nickname) {
        if (!inGame())
            return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TYPE_CLEANED);
            out.writeUTF(nickname);
            out.flush();
            send(bytes.toByteArray());
        } catch (Exception e) {
            logFailure(e);
        }
    }
}
