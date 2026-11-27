package com.glamardor.figurashare.channel;

import com.glamardor.figurashare.FiguraShare;
import com.glamardor.figurashare.ShareConfig;
import com.glamardor.figurashare.crypto.Crypto;
import com.glamardor.figurashare.crypto.Envelope;
import com.glamardor.figurashare.crypto.Identity;
import com.glamardor.figurashare.storage.LocalFolderStorage;
import com.glamardor.figurashare.storage.ServerStorage;
import com.glamardor.figurashare.storage.Storage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Сердце мода: следит за каналом, показывает чужие аватары,
 * выкладывает свой и работает мостом, если клиент лицензионный.
 */
public final class ChannelService {

    private final ShareConfig config;
    private Identity identity;
    private final Storage storage;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, FiguraShare.MOD_NAME);
        thread.setDaemon(true);
        return thread;
    });

    /** Что сейчас лежит в канале: имя файла -> хеш блоба. */
    private volatile Map<String, String> remote = new HashMap<>();
    private volatile String revision = "";
    private volatile String lastError;
    private volatile long lastSync;

    /** Ник -> хеш блоба, который мы уже показали. */
    private final Map<String, String> applied = new ConcurrentHashMap<>();
    /**
     * Ник -> хеш самого аватара, который сейчас показан.
     * Блоб в канале меняется при каждой перезаливке (новый nonce, новое время),
     * а вот содержимое обычно то же самое — и переставлять аватар зря нельзя:
     * каждое применение пересоздаёт текстуры.
     */
    private final Map<String, String> appliedContent = new ConcurrentHashMap<>();
    /** Ник -> публичный ключ, которым он подписывался раньше. */
    private final Map<String, byte[]> knownKeys = new ConcurrentHashMap<>();
    /**
     * UUID -> аватар, который мы этому игроку поставили.
     * Нужен, чтобы вернуть его обратно, если Figura сбросит все аватары
     * (например, кнопкой «обновить всё» в её меню) — иначе игрок остаётся Стивом,
     * а мы считаем, что уже всё показали.
     */
    private final Map<UUID, byte[]> servedAvatars = new ConcurrentHashMap<>();
    /** UUID -> {когда вернули аватар в прошлый раз, сколько раз подряд}. */
    private final Map<UUID, long[]> restores = new ConcurrentHashMap<>();
    /** Кому аватар возвращать перестали: за него кто-то тянет в другую сторону. */
    private final java.util.Set<UUID> conflicted = ConcurrentHashMap.newKeySet();
    /** Хеш нашего аватара, который загружен в канал. */
    private volatile String publishedHash = "";

    private long nextPoll;
    private volatile long nextBridge;
    /** Мост кого-то запросил у бэкенда и ждёт ответа. */
    private volatile boolean waitingForBackend;
    private long nextPlayerScan;
    private boolean busy;

    /** Запреты от администрации сервера. */
    private final Moderation moderation = new Moderation();
    /** UUID -> последний аватар, который мы у игрока видели: по нему замечаем подмену. */
    private final Map<UUID, net.minecraft.nbt.CompoundTag> lastSeen = new ConcurrentHashMap<>();

    /** Кто был в списке игроков в прошлый раз — чтобы заметить новичка сразу. */
    private final java.util.Set<String> seenPlayers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Через сколько чужая публикация считается устаревшей и мост вправе её обновить. */
    private static final long STALE_RELAY_MS = 6 * 60 * 60 * 1000L;

    public ChannelService(ShareConfig config) {
        this.config = config;
        this.identity = Identity.load(identityFile());
        this.storage = config.localFolder.isEmpty()
                ? new ServerStorage()
                : new LocalFolderStorage(Path.of(config.localFolder));
        FiguraShare.LOGGER.info("Хранилище: {}, ключ подписи {}", storage.describe(), identity.fingerprint());
    }

    /** Хранилище на сервере, если работаем через него. Нужно, чтобы отдавать ему ответы плагина. */
    public ServerStorage server() {
        return storage instanceof ServerStorage server ? server : null;
    }

    /** Сервер прислал новый список моделей: смотрим, кому чего не хватает. */
    public void onIndex() {
        submit(() -> {
            refreshList();
            applyForOnlinePlayers();
            dropVanished();
            if (wantOwn)
                loadOwnNow();
        });
    }

    // -- режим плагина -- //

    /** Свою модель надо показать из канала, как только она там появится. */
    private volatile boolean wantOwn;
    /** Мост не смог залить модель: ник -> когда пробовать снова. */
    private final Map<String, Long> bridgeBackoff = new ConcurrentHashMap<>();

    /**
     * Плагин ответил на рукопожатие (или режим кончился со сменой сервера). Игровой поток.
     *
     * С этого момента всё чужое берём только из канала: аватары, которые Figura уже успела
     * скачать с бэкенда, снимаем, и на их место встают модели из канала.
     */
    public void onPluginMode(boolean on) {
        if (!on) {
            wantOwn = false;
            return;
        }
        UUID self = AvatarBridge.localPlayerId();
        forEachOnlinePlayer((nickname, id) -> {
            if (id.equals(self) || AvatarBridge.hasOurAvatar(id) || !AvatarBridge.hasAvatar(id))
                return;
            org.figuramc.figura.backend2.ServerPlugin.skipFetch(id);
            AvatarBridge.forget(id);
        });
        ensureOwn();
        submit(() -> {
            refreshList();
            applyForOnlinePlayers();
        });
        nextBridge = 0;                       // мосту есть что делать прямо сейчас
    }

    /**
     * Своя модель у игрока без бэкенда: Figura её не найдёт (спросила ещё до того, как
     * сервер объявил канал), поэтому берём из канала. Примерку не трогаем. Игровой поток.
     */
    public void ensureOwn() {
        if (!AvatarBridge.backendConnected() && org.figuramc.figura.avatar.AvatarManager.localUploaded
                && AvatarBridge.ownAvatar() == null)
            loadOwn();
    }

    /** Показать себе свою модель из канала. */
    public void loadOwn() {
        wantOwn = true;
        submit(this::loadOwnNow);
    }

    private void loadOwnNow() {
        String nickname = ownNickname();
        String file = storage.fileName(nickname);
        if (!remote.containsKey(file))
            return;                           // ещё не пришёл список или в канале ничего нет
        wantOwn = false;
        if (AvatarBridge.ownAvatar() != null)
            return;                           // игрок уже что-то надел сам
        try {
            byte[] sealed = storage.get(file);
            if (sealed == null)
                return;
            Envelope envelope = Envelope.unpack(sealed);
            if (!Crypto.sameNickname(envelope.nickname(), nickname) || !envelope.signatureValid())
                return;
            if (moderation.isRemoved(nickname, Crypto.hash(envelope.avatar())))
                return;
            String hash = Crypto.hash(envelope.avatar());
            AvatarBridge.applyOwn(envelope.avatar(), () -> {
                publishedHash = hash;
                FiguraShare.LOGGER.info("Свой аватар взят из канала ({} КБ)", envelope.avatar().length / 1024);
            });
        } catch (Exception e) {
            lastError = e.getMessage();
            FiguraShare.LOGGER.warn("Не взять свой аватар из канала: {}", e.getMessage());
        }
    }

    /** Бэкенд сказал, что игрок надел другой аватар: мост заберёт новый при следующем обходе. */
    public void onBackendChanged(UUID id) {
        AvatarBridge.forgetRequest(id);
        bridgeBackoff.clear();
        nextBridge = Math.min(nextBridge, System.currentTimeMillis() + 2000L);
    }

    /**
     * Модель исчезла из хранилища, значит игрок её снял или её сняла администрация.
     * Раньше такого случая не было вовсе: файл в старом канале никто не удалял,
     * и снятый аватар оставался на человеке навсегда.
     */
    private void dropVanished() {
        forEachOnlinePlayer((nickname, id) -> {
            if (!servedAvatars.containsKey(id))
                return;
            if (remote.containsKey(storage.fileName(nickname)))
                return;
            FiguraShare.LOGGER.info("Модель {} убрана из хранилища, снимаю", nickname);
            dropAvatar(nickname, id);
        });
    }

    private static Path identityFile() {
        return FabricLoader.getInstance().getConfigDir().resolve(FiguraShare.MOD_ID).resolve("identity.key");
    }

    // -- жизненный цикл -- //

    public void tick(Minecraft client) {
        if (busy || client.level == null || client.getConnection() == null)
            return;

        long now = System.currentTimeMillis();
        if (now >= nextPlayerScan) {
            nextPlayerScan = now + 1000L;
            scanForNewPlayers();
            enforceModeration();
            restoreLostAvatars();
            refreshBadges();
            TabBadges.tick();
        }
        if (config.receive && now >= nextPoll) {
            nextPoll = now + Math.max(5, config.pollSeconds) * 1000L;
            submit(this::poll);
        }
        if (config.bridge && now >= nextBridge && AvatarBridge.backendConnected()) {
            nextBridge = now + Math.max(15, config.bridgeSeconds) * 1000L;
            submit(this::runBridge);
        }
    }

    /**
     * Раз в секунду сверяем список игроков с прошлым.
     * Событие «игрок вошёл» в Fabric API отсутствует, а ждать общего опроса значит
     * показывать новичка без аватара до двадцати секунд.
     */
    private void scanForNewPlayers() {
        java.util.Set<String> current = new java.util.HashSet<>();
        forEachOnlinePlayer((nickname, id) -> {
            String key = Crypto.normalize(nickname);
            current.add(key);
            if (seenPlayers.add(key))
                onPlayerAppeared(nickname, id);
        });
        seenPlayers.retainAll(current);
    }

    /**
     * Сторож: если аватар, который мы поставили, у Figura пропал, ставим его обратно.
     *
     * Такое бывает после её кнопки «обновить всё»: она сбрасывает все аватары и заново
     * тянет их с официального бэкенда, а для пиратов там ничего нет — игрок остаётся Стивом.
     * Ждать общего опроса тут бесполезно: в канале ничего не менялось, и мы бы решили,
     * что уже всё показали.
     */
    private void restoreLostAvatars() {
        if (servedAvatars.isEmpty())
            return;
        long now = System.currentTimeMillis();
        forEachOnlinePlayer((nickname, id) -> {
            byte[] avatar = servedAvatars.get(id);
            if (avatar == null)
                return;
            // сверяем не «есть ли аватар вообще», а «наш ли он»: после кнопки «обновить всё»
            // Figura оставляет игроку пустышку, и человек становится невидимым
            if (AvatarBridge.hasOurAvatar(id))
                return;
            if (servedByFigura(id)) {
                // этого игрока показывает сама Figura — отдаём его ей и больше не вмешиваемся
                servedAvatars.remove(id);
                return;
            }
            if (conflicted.contains(id))
                return;

            long[] state = restores.computeIfAbsent(id, key -> new long[]{0, 0});
            if (now - state[0] < 3000)
                return;
            // если аватар приходится возвращать раз за разом, значит его кто-то ставит следом
            // за нами, и продолжать — это мигать чужой моделью у всех на глазах
            state[1] = now - state[0] < 30_000 ? state[1] + 1 : 1;
            state[0] = now;
            if (state[1] > 3) {
                conflicted.add(id);
                servedAvatars.remove(id);
                FiguraShare.LOGGER.warn("Аватар {} кто-то переставляет следом за нами, перестаю его возвращать", nickname);
                return;
            }

            FiguraShare.LOGGER.info("Аватар {} подменён или потерян, возвращаю свой из памяти", nickname);
            AvatarBridge.apply(id, avatar);
        });
    }

    /**
     * Следим за тем, что запретила администрация.
     *
     * Запрещённому игроку аватар не показываем вообще, снятую модель не показываем никому.
     * Второе приходится проверять и у аватаров, которые пришли не от нас: у лицензионного
     * нарушителя модель тянет сама Figura, и снять её можно только так. Чтобы это не стоило
     * дорого, хеш считаем не каждую секунду, а только когда объект аватара сменился.
     */
    private void enforceModeration() {
        if (moderation.bans() == 0 && lastSeen.isEmpty())
            return;
        UUID self = AvatarBridge.localPlayerId();
        forEachOnlinePlayer((nickname, id) -> {
            if (id.equals(self))
                return;                       // на себе ничего не снимаем
            if (moderation.isBanned(nickname)) {
                // просим саму Figura не показывать этот аватар: снимать его в лоб
                // бесполезно, у лицензионного игрока он тут же прилетит с бэкенда заново,
                // и модель начнёт мигать
                if (!AvatarBridge.isBlocked(id)) {
                    FiguraShare.LOGGER.info("Аватар {} скрыт: запрет администрации", nickname);
                    AvatarBridge.setBlocked(id, true);
                    if (servedAvatars.containsKey(id))
                        dropAvatar(nickname, id);   // наш собственный убираем совсем
                }
                return;
            }
            if (AvatarBridge.isBlocked(id))
                AvatarBridge.setBlocked(id, false);

            net.minecraft.nbt.CompoundTag current = AvatarBridge.rawNbt(id);
            if (current == null) {
                lastSeen.remove(id);
                return;
            }
            if (current == lastSeen.get(id))
                return;                       // аватар тот же самый, считать нечего
            lastSeen.put(id, current);

            byte[] bytes = AvatarBridge.toBytes(current);
            if (bytes != null && moderation.isRemoved(nickname, Crypto.hash(bytes))) {
                FiguraShare.LOGGER.info("Аватар {} снят: эту модель убрала администрация", nickname);
                dropAvatar(nickname, id);
            }
        });
    }

    /** Убрать аватар игрока и забыть, что мы его показывали. */
    private void dropAvatar(String nickname, UUID id) {
        String key = Crypto.normalize(nickname);
        applied.remove(key);
        appliedContent.remove(key);
        servedAvatars.remove(id);
        restores.remove(id);
        lastSeen.remove(id);
        AvatarBridge.forget(id);
    }

    /**
     * Этого игрока показывает сама Figura, и лезть к нему нельзя.
     *
     * Лицензионным сервер выдаёт настоящий UUID четвёртой версии, и если мы сами
     * подключены к бэкенду Figura, его аватар придёт оттуда. Наша копия из канала в этом
     * случае лишняя: Figura ставит своё, мы возвращаем своё, и модель начинает моргать.
     * У пиратского клиента связи с бэкендом нет — там мы по-прежнему показываем всех.
     */
    private static boolean servedByFigura(UUID id) {
        // в режиме плагина Figura чужих не показывает вовсе: все приходят из канала
        if (org.figuramc.figura.backend2.ServerPlugin.active())
            return false;
        return id != null && id.version() == 4 && AvatarBridge.backendConnected();
    }

    /** Значок в списке игроков: он же признак «модель этого человека лежит в канале». */
    private void refreshBadges() {
        forEachOnlinePlayer((nickname, id) ->
                ChannelBadges.mark(id, remote.containsKey(storage.fileName(nickname))));
    }

    /** Игрок появился в списке: тянем его аватар точечно, не дожидаясь общего опроса. */
    public void onPlayerAppeared(String nickname, UUID id) {
        if (!config.receive)
            return;
        submit(() -> {
            String file = storage.fileName(nickname);
            if (!remote.containsKey(file))
                refreshList();
            fetchAndApply(nickname, id, remote.get(file));
        });
    }

    /**
     * Пришло уведомление с сервера: у этого игрока в канале новый аватар.
     *
     * Ждать очередного опроса в такой ситуации незачем — идём за файлом сразу.
     * UUID берём из списка игроков сами: уведомление мог прислать и мост,
     * то есть совсем другой человек.
     */
    public void onAvatarChanged(String nickname) {
        if (!config.receive || nickname == null || nickname.isBlank())
            return;
        submit(() -> {
            refreshList();
            forEachOnlinePlayer((name, id) -> {
                if (name.equalsIgnoreCase(nickname))
                    fetchAndApply(name, id, remote.get(storage.fileName(name)));
            });
        });
    }

    // -- то, что решила администрация сервера -- //

    /** Полный список запретов: приходит сразу при входе в мир. */
    public void onBanList(Map<String, String> bans) {
        moderation.clearBans();
        bans.forEach(moderation::ban);
        if (!bans.isEmpty())
            FiguraShare.LOGGER.info("Получен список запретов от сервера: {}", bans.size());
        enforceModeration();
        tellIfBanned();
    }

    public void onBan(String nickname, String reason) {
        moderation.ban(nickname, reason);
        enforceModeration();
        FiguraShare.LOGGER.info("Сервер запретил Figura игроку {}: {}", nickname, reason);
        tellIfBanned();
    }

    public void onUnban(String nickname) {
        moderation.unban(nickname);
        forEachOnlinePlayer((name, id) -> {
            if (name.equalsIgnoreCase(nickname))
                AvatarBridge.setBlocked(id, false);
        });
        FiguraShare.LOGGER.info("Сервер снял запрет с {}", nickname);
        if (Crypto.sameNickname(nickname, ownNickname())) {
            publishedHash = "";
            say("Запрет снят, аватар можно снова загрузить в гардеробе Figura");
        }
        onAvatarChanged(nickname);
    }

    /**
     * Снята одна конкретная модель.
     *
     * Запоминаем её по содержимому, а не по игроку: наденет другую — покажем,
     * вернёт эту же — не покажем, и неважно, каким путём она к нам придёт.
     */
    public void onDelete(String nickname, String reason) {
        boolean itsMe = Crypto.sameNickname(nickname, ownNickname());
        forEachOnlinePlayer((name, id) -> {
            if (!name.equalsIgnoreCase(nickname))
                return;
            String key = Crypto.normalize(name);
            moderation.remove(name, appliedContent.get(key));
            byte[] loaded = AvatarBridge.loadedAvatar(id);
            if (loaded != null)
                moderation.remove(name, Crypto.hash(loaded));
            // свой собственный аватар не трогаем: снимать его у самого игрока незачем,
            // остальным он всё равно уже не виден, а так человек хотя бы понимает,
            // что на нём надето, и может спокойно переодеться
            if (!itsMe)
                dropAvatar(name, id);
        });
        FiguraShare.LOGGER.info("Сервер снял аватар {}: {}", nickname, reason);
        if (itsMe) {
            publishedHash = "";
            Minecraft.getInstance().execute(() -> org.figuramc.figura.avatar.AvatarManager.localUploaded = false);
            say("Администрация сняла вашу модель"
                    + (reason == null || reason.isBlank() ? "" : ": " + reason)
                    + ". Остальным она больше не видна, загрузите другую");
        }
    }

    /** Администрация вернула игроку право показывать снятые модели. */
    public void onUndelete(String nickname) {
        moderation.allowAgain(nickname);
        String key = Crypto.normalize(nickname);
        applied.remove(key);
        appliedContent.remove(key);
        FiguraShare.LOGGER.info("Сервер вернул модели игроку {}", nickname);
        if (Crypto.sameNickname(nickname, ownNickname())) {
            publishedHash = "";
            say("Ограничение снято, модель можно снова загрузить в гардеробе Figura");
        }
        onAvatarChanged(nickname);
    }

    /**
     * Поручение убрать файл из канала. Приходит только клиенту администратора:
     * у плагина на сервере доступа к каналу нет и быть не должно.
     */
    public void onCleanupRequest(String nickname) {
        submit(() -> {
            String file = storage.fileName(nickname);
            try {
                refreshList();
                String sha = remote.get(file);
                if (sha != null) {
                    storage.delete(file, sha, nickname + " (снято администрацией)");
                    refreshList();
                    say("Файл аватара " + nickname + " убран из канала");
                    FiguraShare.LOGGER.info("Файл {} удалён из канала", file);
                }
                com.glamardor.figurashare.net.ShareNet.cleaned(nickname);
            } catch (Exception e) {
                lastError = e.getMessage();
                say("Не убрать файл " + nickname + " из канала: " + e.getMessage());
            }
        });
    }

    private void tellIfBanned() {
        if (moderation.isBanned(ownNickname())) {
            publishedHash = "нельзя";         // чтобы не пытаться выложить свой аватар
            say("Администрация запретила вам пользоваться Figura"
                    + (moderation.reason(ownNickname()).isBlank() ? "" : ": " + moderation.reason(ownNickname())));
        }
    }

    public void onLeaveWorld() {
        applied.clear();
        appliedContent.clear();
        servedAvatars.clear();
        restores.clear();
        conflicted.clear();
        seenPlayers.clear();
        lastSeen.clear();
        moderation.clear();
        ChannelBadges.clear();
        TabBadges.clear();
        AvatarBridge.forgetOurs();
        AvatarBridge.forgetRequests();
        AvatarBridge.unblockAll();            // запрет не должен пережить выход из мира
    }

    private void submit(Runnable task) {
        worker.execute(() -> {
            busy = true;
            try {
                task.run();
            } catch (Throwable t) {
                lastError = t.getMessage();
                FiguraShare.LOGGER.error("Ошибка в работе канала", t);
            } finally {
                busy = false;
            }
        });
    }

    // -- чтение канала -- //

    private void poll() {
        try {
            String current = storage.revision();
            if (current.equals(revision))
                return;
            revision = current;
            refreshList();
            applyForOnlinePlayers();
        } catch (Exception e) {
            lastError = e.getMessage();
            FiguraShare.LOGGER.warn("Не опросить канал: {}", e.getMessage());
        }
    }

    private void refreshList() {
        try {
            remote = storage.list();
            lastSync = System.currentTimeMillis();
            lastError = null;
        } catch (Exception e) {
            lastError = e.getMessage();
            FiguraShare.LOGGER.warn("Не получить список канала: {}", e.getMessage());
        }
    }

    private void applyForOnlinePlayers() {
        forEachOnlinePlayer((nickname, id) -> {
            String hash = remote.get(storage.fileName(nickname));
            if (hash != null && !hash.equals(applied.get(Crypto.normalize(nickname))))
                fetchAndApply(nickname, id, hash);
        });
    }

    private void fetchAndApply(String nickname, UUID id, String hash) {
        fetchAndApply(nickname, id, hash, false);
    }

    private void fetchAndApply(String nickname, UUID id, String hash, boolean force) {
        if (hash == null)
            return;
        // себе аватар не подставляем никогда: он у нас и так свой, а каждое
        // применение пересоздаёт текстуры и рано или поздно ломает их
        if (id.equals(AvatarBridge.localPlayerId()))
            return;
        // запрет администрации сильнее любого «force»: его не обходит даже ручная команда
        if (moderation.isBanned(nickname))
            return;
        if (!force) {
            // лицензионного игрока показывает сама Figura — копия из канала ему только мешает
            if (servedByFigura(id))
                return;
            // То, что пришло с официального бэкенда, всегда свежее — не трогаем.
            // Но аватар, который мы сами же поставили из канала, Figura тоже показывает
            // как «загруженный», и без этой оговорки смена аватара до игроков не доезжала.
            if (!servedAvatars.containsKey(id) && AvatarBridge.hasBackendAvatar(id)
                    && !org.figuramc.figura.backend2.ServerPlugin.active())
                return;
        }

        try {
            byte[] sealed = storage.get(storage.fileName(nickname));
            if (sealed == null)
                return;

            Envelope envelope = Envelope.unpack(sealed);
            if (!Crypto.sameNickname(envelope.nickname(), nickname)) {
                FiguraShare.LOGGER.warn("Файл {} подписан другим ником ({}), пропуск", nickname, envelope.nickname());
                return;
            }
            if (!envelope.signatureValid()) {
                FiguraShare.LOGGER.warn("Битая подпись у аватара {}, пропуск", nickname);
                return;
            }

            String key = Crypto.normalize(nickname);
            byte[] known = knownKeys.get(key);
            if (known != null && !java.util.Arrays.equals(known, envelope.publicKey())) {
                warnKeyChanged(nickname, envelope.fingerprint());
            }
            knownKeys.put(key, envelope.publicKey());

            String content = Crypto.hash(envelope.avatar());
            if (moderation.isRemoved(nickname, content)) {
                applied.put(key, hash);
                FiguraShare.LOGGER.info("Аватар {} не показан: эту модель убрала администрация", nickname);
                return;
            }
            applied.put(key, hash);
            if (!force && content.equals(appliedContent.get(key))) {
                FiguraShare.LOGGER.debug("Аватар {} в канале перезалит, но содержимое прежнее — не трогаем", nickname);
                return;
            }

            AvatarBridge.apply(id, envelope.avatar());
            appliedContent.put(key, content);
            servedAvatars.put(id, envelope.avatar());
            restores.remove(id);
            conflicted.remove(id);
            FiguraShare.LOGGER.info("Показан аватар {} из канала ({} КБ, ключ {})",
                    nickname, envelope.avatar().length / 1024, envelope.fingerprint());
        } catch (Exception e) {
            lastError = e.getMessage();
            FiguraShare.LOGGER.warn("Не применить аватар {}: {}", nickname, e.getMessage());
        }
    }

    /**
     * Аватар подписан не тем ключом, что раньше.
     *
     * Игроку это ничего не говорит и только пугает: чаще всего человек просто переставил
     * мод. Поэтому в чат больше не пишем, а сообщаем серверу — там администрация увидит
     * это в консоли и сама решит, разбираться или нет.
     */
    private void warnKeyChanged(String nickname, String fingerprint) {
        if (!config.warnOnKeyChange)
            return;
        FiguraShare.LOGGER.info("У игрока {} сменился ключ подписи ({})", nickname, fingerprint);
        com.glamardor.figurashare.net.ShareNet.keyChanged(nickname, fingerprint);
    }

    /** Сообщение в чат. Долгие операции сами отчитываются, когда закончили. */
    private void say(String message) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null)
                client.player.sendSystemMessage(Component.literal("[Figura Share] " + message));
        });
    }

    // -- публикация своего аватара -- //

    /**
     * Кнопка «Загрузить» в гардеробе Figura.
     *
     * Свой аватар уходит в канал только так, как в Figura на бэкенд: примерка остаётся
     * у себя. Раньше в канал уезжало всё, что надето, и остальные видели каждую примерку.
     */
    public void upload(byte[] avatar, java.util.function.Consumer<Boolean> done) {
        if (moderation.isBanned(ownNickname())) {
            say("Администрация запретила вам пользоваться Figura"
                    + (moderation.reason(ownNickname()).isBlank() ? "" : ": " + moderation.reason(ownNickname())));
            Minecraft.getInstance().execute(() -> done.accept(false));
            return;
        }
        String hash = Crypto.hash(avatar);
        if (moderation.isRemoved(ownNickname(), hash)) {
            say("Эту модель сняла администрация: остальным она не видна. Загрузите другую");
            Minecraft.getInstance().execute(() -> done.accept(false));
            return;
        }
        wantOwn = false;                      // своё уже надето, из канала брать нечего
        submit(() -> {
            boolean ok = publish(avatar, false);
            if (ok)
                publishedHash = hash;
            Minecraft.getInstance().execute(() -> done.accept(ok));
        });
    }

    /** Кнопка «Удалить» в гардеробе: модель уходит из канала, остальные её больше не видят. */
    public void deleteOwn() {
        String nickname = ownNickname();
        publishedHash = "";
        submit(() -> {
            String file = storage.fileName(nickname);
            try {
                storage.delete(file, remote.get(file), nickname + " (удалил сам)");
                FiguraShare.LOGGER.info("Своя модель убрана из канала");
            } catch (Exception e) {
                lastError = e.getMessage();
                FiguraShare.LOGGER.warn("Не убрать свою модель: {}", e.getMessage());
            }
        });
    }

    /** Принудительно перезалить свой аватар. */
    public void publishNow() {
        if (moderation.isBanned(ownNickname())) {
            say("Администрация запретила вам пользоваться Figura"
                    + (moderation.reason(ownNickname()).isBlank() ? "" : ": " + moderation.reason(ownNickname())));
            return;
        }
        byte[] avatar = AvatarBridge.ownAvatar();
        if (avatar == null) {
            lastError = "свой аватар не загружен";
            say("Свой аватар не загружен. Надень его в Figura и повтори");
            return;
        }
        String hash = Crypto.hash(avatar);
        submit(() -> {
            if (publish(avatar, true)) {
                publishedHash = hash;
                Minecraft.getInstance().execute(() -> org.figuramc.figura.avatar.AvatarManager.localUploaded = true);
            }
        });
    }

    private boolean publish(byte[] avatar, boolean announce) {
        String nickname = ownNickname();
        try {
            Envelope envelope = Envelope.create(nickname, avatar, identity);
            byte[] sealed = envelope.pack();
            String file = storage.fileName(nickname);
            if (remote.isEmpty())
                refreshList();
            storage.put(file, sealed, remote.get(file), "publish " + nickname + " [" + identity.fingerprint() + "]");
            refreshList();
            // остальным незачем ждать своего опроса: скажем сразу, если есть через что
            com.glamardor.figurashare.net.ShareNet.avatarChanged(nickname);
            FiguraShare.LOGGER.info("Свой аватар выложен в канал ({} КБ)", sealed.length / 1024);
            if (announce)
                say("Аватар выложен, " + (sealed.length / 1024) + " КБ. Остальные увидят его в течение минуты");
            return true;
        } catch (Exception e) {
            lastError = e.getMessage();
            FiguraShare.LOGGER.warn("Не выложить свой аватар: {}", e.getMessage());
            say("Не удалось выложить аватар: " + e.getMessage());
            return false;
        }
    }

    // -- мост -- //

    private void runBridge() {
        if (!AvatarBridge.backendConnected())
            return;
        if (remote.isEmpty())
            refreshList();
        waitingForBackend = false;

        boolean pluginMode = org.figuramc.figura.backend2.ServerPlugin.active();
        ServerStorage server = server();
        long now = System.currentTimeMillis();
        forEachOnlinePlayer((nickname, id) -> {
            if (id.version() != 4)
                return;                       // у пиратов на бэкенде ничего нет
            if (Crypto.sameNickname(nickname, ownNickname()))
                return;                       // себя публикуем отдельно
            if (moderation.isBanned(nickname))
                return;                       // запрещённого в канал не тащим
            String file = storage.fileName(nickname);
            if (server != null && server.ownerFile(file))
                return;                       // игрок залил модель сам: она главнее пересказа
            // старый плагин за игроков с модом заливать не даёт, и каждая попытка была бы зря
            if (!pluginMode && ChannelBadges.hasMod(id))
                return;
            Long backoff = bridgeBackoff.get(Crypto.normalize(nickname));
            if (backoff != null && now < backoff)
                return;

            // в режиме плагина Figura держит для игрока модель из канала, а не с бэкенда:
            // её пересказывать бессмысленно, берём то, что бэкенд отдал нам лично
            byte[] avatar = pluginMode ? null : AvatarBridge.loadedAvatar(id);
            if (avatar == null)
                avatar = AvatarBridge.requestedAvatar(id);
            if (avatar == null) {
                // Figura подгружает чужой аватар, только когда видит игрока. Тех, кто уже
                // сидел на сервере далеко от нас, приходится просить у бэкенда самим
                AvatarBridge.requestFromBackend(id);
                waitingForBackend = true;
                return;                       // заберём, когда ответ придёт
            }

            String hash = Crypto.hash(avatar);
            String bridgeKey = "bridge:" + Crypto.normalize(nickname);
            if (hash.equals(applied.get(bridgeKey)))
                return;
            // эту модель сняла администрация: обратно в канал её не несём
            if (moderation.isRemoved(nickname, hash)) {
                applied.put(bridgeKey, hash);
                return;
            }

            try {
                // в канале уже может лежать ровно этот же аватар — перезаливать нельзя:
                // у всех остальных он тут же переставится заново, а это лишний сброс текстур
                String existing = remote.get(file);
                if (existing != null) {
                    byte[] sealed = storage.get(file);
                    if (sealed != null) {
                        Envelope current = Envelope.unpack(sealed);
                        if (Crypto.hash(current.avatar()).equals(hash)) {
                            applied.put(bridgeKey, hash);
                            return;
                        }
                        // старый плагин не говорит, кто залил файл: не нами подписанный мог
                        // выложить сам игрок, поэтому перезаписываем только явно устаревшее.
                        // Плагин 2.1 файлы владельцев помечает (они отсеяны выше), а чужой
                        // пересказ другого моста, который расходится с бэкендом, устарел
                        boolean ours = java.util.Arrays.equals(current.publicKey(), identity.publicKey());
                        boolean stale = System.currentTimeMillis() - current.timestamp() > STALE_RELAY_MS;
                        if (!ours && !stale && !pluginMode) {
                            applied.put(bridgeKey, hash);
                            return;
                        }
                    }
                }

                Envelope envelope = Envelope.create(nickname, avatar, identity);
                storage.put(file, envelope.pack(), existing,
                        "bridge " + nickname + " by " + ownNickname()
                                + " [" + identity.fingerprint() + "]");
                applied.put(bridgeKey, hash);
                bridgeBackoff.remove(Crypto.normalize(nickname));
                com.glamardor.figurashare.net.ShareNet.avatarChanged(nickname);
                FiguraShare.LOGGER.info("Мост переложил в канал аватар {}", nickname);
            } catch (Exception e) {
                lastError = e.getMessage();
                // не долбим сервер той же заливкой каждый обход: ждём пять минут
                // или вести с бэкенда, что игрок переоделся
                bridgeBackoff.put(Crypto.normalize(nickname), System.currentTimeMillis() + 5 * 60_000L);
                FiguraShare.LOGGER.warn("Мост не смог переложить {}: {}", nickname, e.getMessage());
            }
        });
        refreshList();

        // кого-то ждём с бэкенда — вернёмся через несколько секунд, а не через минуту:
        // иначе человек, который сидел на сервере до нас, ждал бы свою очередь слишком долго
        if (waitingForBackend)
            nextBridge = System.currentTimeMillis() + 5000L;
    }

    // -- команды -- //

    public void syncNow() {
        submit(() -> {
            revision = "";
            int before = appliedContent.size();
            refreshList();
            applyForOnlinePlayers();
            if (lastError != null) {
                say("Синхронизация не удалась: " + lastError);
                return;
            }
            int added = appliedContent.size() - before;
            say("Канал перечитан. Файлов: " + remote.size()
                    + (added > 0 ? ", новых аватаров: " + added : ", новых аватаров нет"));
        });
    }

    /** Забыть всё показанное и переставить аватары всем онлайн-игрокам заново. */
    public void reloadEveryone() {
        submit(() -> {
            applied.clear();
            appliedContent.clear();
            revision = "";
            refreshList();
            if (lastError != null) {
                say("Не удалось перечитать канал: " + lastError);
                return;
            }
            applyForOnlinePlayers();
            say("Аватары перечитаны заново: показано " + appliedContent.size()
                    + " из " + remote.size() + " файлов канала");
        });
    }

    public void reloadPlayer(String nickname) {
        submit(() -> {
            refreshList();
            boolean[] found = {false};
            forEachOnlinePlayer((name, id) -> {
                if (name.equalsIgnoreCase(nickname)) {
                    found[0] = true;
                    String key = Crypto.normalize(name);
                    applied.remove(key);
                    appliedContent.remove(key);
                    fetchAndApply(name, id, remote.get(storage.fileName(name)));
                }
            });
            if (!found[0])
                say("Игрока " + nickname + " нет в списке онлайна");
            else if (appliedContent.containsKey(Crypto.normalize(nickname)))
                say("Аватар игрока " + nickname + " перечитан");
            else
                say("Для " + nickname + " в канале ничего нет либо аватар уже пришёл от самой Figura");
        });
    }

    /**
     * Лечение невидимок вручную: снять аватар совсем и поставить заново из канала.
     *
     * Отличается от «перечитать» тем, что не верит ничему из своей памяти: ни тому, что
     * аватар уже показан, ни тому, что Figura держит для игрока что-то своё. Именно это
     * нужно, когда игрок стал невидимым и обычная перезагрузка его не оживляет.
     */
    public void fixPlayers(String only) {
        submit(() -> {
            refreshList();
            int[] count = {0};
            forEachOnlinePlayer((nickname, id) -> {
                if (only != null && !nickname.equalsIgnoreCase(only))
                    return;
                if (id.equals(AvatarBridge.localPlayerId()))
                    return;
                String file = storage.fileName(nickname);
                if (!remote.containsKey(file))
                    return;

                String key = Crypto.normalize(nickname);
                applied.remove(key);
                appliedContent.remove(key);
                servedAvatars.remove(id);
                restores.remove(id);
                conflicted.remove(id);
                AvatarBridge.forget(id);
                fetchAndApply(nickname, id, remote.get(file), true);
                count[0]++;
            });

            if (count[0] == 0)
                say(only == null
                        ? "Чинить нечего: ни для кого из онлайна файлов в канале нет"
                        : "Для " + only + " в канале файла нет");
            else
                say("Аватары переставлены заново: " + count[0] + (only == null ? " шт." : ""));
        });
    }

    /** Кто на самом деле выложил файл этого игрока: ник внутри конверта, ключ, время, размер. */
    public void describeEntry(String nickname) {
        submit(() -> {
            String file = storage.fileName(nickname);
            try {
                if (remote.isEmpty() || !remote.containsKey(file))
                    refreshList();
                byte[] sealed = storage.get(file);
                if (sealed == null) {
                    say("Для " + nickname + " в канале файла нет (" + file + ")");
                    return;
                }

                Envelope envelope = Envelope.unpack(sealed);
                String age = ((System.currentTimeMillis() - envelope.timestamp()) / 60000) + " мин назад";
                say("Файл " + file);
                say("Внутри: ник " + envelope.nickname()
                        + ", ключ " + envelope.fingerprint()
                        + ", аватар " + (envelope.avatar().length / 1024) + " КБ, выложен " + age);

                byte[] known = knownKeys.get(Crypto.normalize(nickname));
                if (!envelope.signatureValid())
                    say("Подпись НЕ сходится — файл битый или подделан");
                else if (Crypto.sameNickname(envelope.nickname(), ownNickname())
                        && java.util.Arrays.equals(envelope.publicKey(), identity.publicKey()))
                    say("Подпись сходится, и это мой собственный ключ — файл выложил я");
                else if (known != null && java.util.Arrays.equals(known, envelope.publicKey()))
                    say("Подпись сходится и совпадает с ключом, который у этого ника был раньше");
                else
                    say("Подпись сходится; ключ вижу впервые");
            } catch (Exception e) {
                lastError = e.getMessage();
                say("Не разобрать файл: " + e.getMessage());
            }
        });
    }

    public String resetIdentity() {
        identity = identity.regenerate();
        publishedHash = "";
        return identity.fingerprint();
    }

    /** Короткая сводка для экрана настроек. Отпечатка ключа здесь намеренно нет. */
    public String statusShort() {
        StringBuilder sb = new StringBuilder();
        sb.append("Файлов в канале: ").append(remote.size())
                .append(", показано аватаров: ").append(appliedContent.size()).append('\n');
        sb.append("Режим: ").append(modeLine()).append('\n');
        sb.append("Мост: ").append(AvatarBridge.backendConnected() ? "доступен" : "нет связи с бэкендом Figura")
                .append(", синхронизация: ")
                .append(lastSync == 0 ? "не было" : ((System.currentTimeMillis() - lastSync) / 1000) + " с назад");
        if (lastError != null)
            sb.append('\n').append("Последняя ошибка: ").append(lastError);
        return sb.toString();
    }

    /** Полная сводка для команды: сюда попадает и отпечаток собственного ключа. */
    public String status() {
        StringBuilder sb = new StringBuilder();
        sb.append("Канал: ").append(storage.describe()).append('\n');
        sb.append("Режим: ").append(modeLine()).append('\n');
        sb.append("Файлов в канале: ").append(remote.size()).append('\n');
        sb.append("Показано аватаров: ").append(appliedContent.size()).append('\n');
        sb.append("Мой ключ: ").append(identity.fingerprint()).append('\n');
        byte[] own = AvatarBridge.ownAvatar();
        sb.append("Мой аватар: ").append(own == null
                ? "не найден (надет ли он в Figura?)"
                : (own.length / 1024) + " КБ, " + (Crypto.hash(own).equals(publishedHash) ? "загружен в канал" : "не загружен (кнопка «Загрузить» в гардеробе)"))
                .append('\n');
        sb.append("Мост: ").append(AvatarBridge.backendConnected() ? "доступен" : "нет связи с бэкендом Figura").append('\n');
        sb.append("Пинги: ").append(pingStatus()).append('\n');
        if (moderation.bans() > 0)
            sb.append("Запретов от администрации: ").append(moderation.bans()).append('\n');
        sb.append("Последняя синхронизация: ")
                .append(lastSync == 0 ? "не было" : ((System.currentTimeMillis() - lastSync) / 1000) + " с назад").append('\n');
        sb.append("Последняя ошибка: ").append(lastError == null ? "нет" : lastError);
        return sb.toString();
    }

    /** Режим работы: через плагин или по-старому, и сколько на сервере мостов. */
    private static String modeLine() {
        if (org.figuramc.figura.backend2.ServerPlugin.active())
            return "плагин " + org.figuramc.figura.backend2.ServerPlugin.version()
                    + ", все аватары и пинги из канала, мостов на сервере: " + org.figuramc.figura.backend2.ServerPlugin.bridges()
                    + (AvatarBridge.backendConnected() ? " (я тоже мост)" : "");
        return com.glamardor.figurashare.net.ShareNet.linked()
                ? "старый плагин без рукопожатия, лицензионных показывает Figura"
                : "плагина нет, всё как в Figura";
    }

    /** Состояние моста пингов: есть ли на сервере плагин и сколько через него прошло. */
    private static String pingStatus() {
        StringBuilder sb = new StringBuilder();
        sb.append("канал сервером объявлен: ")
                .append(com.glamardor.figurashare.net.ShareNet.linked() ? "да" : "нет");
        sb.append(", отправлено ").append(com.glamardor.figurashare.net.ShareNet.sent());
        sb.append(", принято ").append(com.glamardor.figurashare.net.ShareNet.received());
        long skipped = com.glamardor.figurashare.net.ShareNet.skipped();
        if (skipped > 0)
            sb.append(", пропущено ").append(skipped).append(" (аватар не наш)");
        long bridged = com.glamardor.figurashare.net.ShareNet.bridged();
        if (bridged > 0)
            sb.append(", переслано за других ").append(bridged);
        long duplicated = com.glamardor.figurashare.net.ShareNet.duplicated();
        if (duplicated > 0)
            sb.append(", повторов отсеяно ").append(duplicated);
        return sb.toString();
    }

    // -- вспомогательное -- //

    /**
     * Наш ник так, как его видят остальные.
     *
     * Сервер может дописать к нику пометку — у нас, например, пиратам добавляется «+»,
     * и в лаунчере этого плюса нет. Публиковаться надо под тем же именем, под которым
     * тебя ищут другие, поэтому берём имя из мира, а имя из лаунчера оставляем
     * на случай, когда мы ещё не вошли.
     */
    private static String ownNickname() {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && client.player.getGameProfile() != null) {
            String name = client.player.getGameProfile().name();
            if (name != null && !name.isBlank())
                return name;
        }
        return client.getUser().getName();
    }

    /** Подробности для разбора полётов: что мод видит о себе и об остальных. */
    public String debugReport() {
        StringBuilder sb = new StringBuilder();
        UUID inWorld = AvatarBridge.localPlayerId();
        UUID session = AvatarBridge.sessionId();
        byte[] own = AvatarBridge.ownAvatar();
        String nickname = ownNickname();

        sb.append("Ник в мире: ").append(nickname)
                .append(", в лаунчере: ").append(Minecraft.getInstance().getUser().getName()).append('\n');
        sb.append("Ключ имени: ").append(Crypto.normalize(nickname))
                .append(" -> ").append(storage.fileName(nickname)).append('\n');
        sb.append("UUID в мире: ").append(inWorld).append(" (v").append(inWorld == null ? "?" : inWorld.version()).append(")")
                .append(", в сессии: ").append(session).append(" (v").append(session == null ? "?" : session.version()).append(")").append('\n');
        sb.append("Свой аватар: ").append(own == null ? "не найден" : (own.length / 1024) + " КБ").append('\n');
        sb.append("Файл в канале: ").append(remote.containsKey(storage.fileName(nickname)) ? "есть" : "нет").append('\n');
        sb.append("Значок в табе: ").append(ChannelBadges.tabHookAlive ? "перехват работает" : "перехват НЕ сработал")
                .append(ChannelBadges.modListKnown()
                        ? ", с модом на сервере: " + ChannelBadges.withMod()
                        : ", список игроков с модом не получен (нет плагина?)")
                .append('\n');
        sb.append("Пинги: ").append(pingStatus()).append('\n');
        sb.append("Режим: ").append(modeLine()).append('\n');

        sb.append("Игроки:").append('\n');
        forEachOnlinePlayer((name, id) -> sb.append("  ").append(name)
                .append(" v").append(id.version())
                .append(ChannelBadges.has(id) ? " [значок]" : "")
                .append(remote.containsKey(storage.fileName(name)) ? " [есть в канале]" : " [нет в канале]")
                .append(server() != null && server().ownerFile(storage.fileName(name)) ? " [залил сам]" : "")
                .append(appliedContent.containsKey(Crypto.normalize(name)) ? " [показан из канала]" : "")
                .append(servedByFigura(id) ? " [показывает Figura]" : "")
                .append(conflicted.contains(id) ? " [спор за аватар]" : "")
                .append(AvatarBridge.hasAvatar(id) ? " [аватар есть]" : " [аватара нет]")
                .append(AvatarBridge.requestTries(id) > 0
                        ? " [просили у Figura " + AvatarBridge.requestTries(id) + " раз]" : "")
                .append('\n'));
        return sb.toString();
    }

    private interface PlayerAction {
        void accept(String nickname, UUID id);
    }

    private void forEachOnlinePlayer(PlayerAction action) {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null)
            return;
        for (PlayerInfo entry : client.getConnection().getOnlinePlayers()) {
            String nickname = entry.getProfile().name();
            if (nickname != null && !nickname.isBlank())
                action.accept(nickname, entry.getProfile().id());
        }
    }
}
