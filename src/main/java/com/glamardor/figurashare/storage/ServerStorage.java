package com.glamardor.figurashare.storage;

import com.glamardor.figurashare.FiguraShare;
import com.glamardor.figurashare.crypto.Crypto;
import com.glamardor.figurashare.net.ShareNet;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Хранилище моделей на самом игровом сервере.
 *
 * Пришло на смену внешнему репозиторию: тот прожил несколько дней и был забанен,
 * а вместе с ним отвалились бы и все аватары. Теперь файлы лежат рядом с сервером,
 * ходят по тому же соединению, что и игра, и никаких чужих сервисов, ключей и токенов
 * в моде больше нет.
 *
 * Снаружи это обычное хранилище: список, скачать, залить, удалить. Внутри переписка
 * с плагином, поэтому скачивание и заливка ждут ответа. Вызываются они из рабочего
 * потока мода, так что ожидание никому не мешает.
 */
public final class ServerStorage implements Storage {

    // плагин 2.1 отдаёт модели очередью с ограничением скорости: в толпе ответ ждёт дольше
    private static final long GET_TIMEOUT_SECONDS = 60;
    private static final long PUT_TIMEOUT_SECONDS = 40;

    /** Имя файла -> хеш содержимого. Приходит от сервера целиком при каждом изменении. */
    private volatile Map<String, String> index = new HashMap<>();
    /** Имя файла -> ник в том виде, в каком его знает сервер. */
    private volatile Map<String, String> nicknames = new HashMap<>();
    /** Имена файлов, которые залили сами владельцы (плагин 2.1+): мост их не трогает. */
    private volatile java.util.Set<String> owned = java.util.Set.of();
    private volatile int revision;

    private final Map<String, CompletableFuture<byte[]>> waitingData = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<String>> waitingPut = new ConcurrentHashMap<>();

    /** Скачанное сохраняем на диск по хешу: при перезаходе качать заново незачем. */
    private final Path cache = FabricLoader.getInstance().getConfigDir()
            .resolve(FiguraShare.MOD_ID).resolve("cache");

    public ServerStorage() {
        try {
            Files.createDirectories(cache);
            trimCache();
        } catch (Exception e) {
            FiguraShare.LOGGER.warn("Не создать папку кеша", e);
        }
    }

    @Override
    public String fileName(String nickname) {
        return Crypto.normalize(nickname) + ".bin";
    }

    @Override
    public String describe() {
        return "сервер (плагин FiguraShareBridge)";
    }

    // -- то, что присылает сервер -- //

    /** Полный список моделей на сервере. */
    public void onIndex(Map<String, String> listing, java.util.Set<String> owners) {
        java.util.Set<String> ownedFiles = new java.util.HashSet<>();
        for (String nickname : owners)
            ownedFiles.add(fileName(nickname));
        owned = ownedFiles;
        Map<String, String> byFile = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        listing.forEach((nickname, hash) -> {
            String file = fileName(nickname);
            byFile.put(file, hash);
            names.put(file, nickname);
        });
        index = byFile;
        nicknames = names;
        revision++;
    }

    public void onData(String nickname, byte[] payload) {
        String key = Crypto.normalize(nickname);
        remember(payload);
        CompletableFuture<byte[]> waiting = waitingData.remove(key);
        if (waiting != null)
            waiting.complete(payload);
    }

    public void onPutResult(String nickname, boolean ok, String reason) {
        CompletableFuture<String> waiting = waitingPut.remove(Crypto.normalize(nickname));
        if (waiting != null)
            waiting.complete(ok ? null : (reason == null || reason.isBlank() ? "сервер отказал" : reason));
    }

    /** Связь с сервером пропала: незавершённые ожидания надо отпустить. */
    public void reset() {
        waitingData.values().forEach(future -> future.complete(null));
        waitingData.clear();
        waitingPut.values().forEach(future -> future.complete("связь с сервером потеряна"));
        waitingPut.clear();
        index = new HashMap<>();
        nicknames = new HashMap<>();
        owned = java.util.Set.of();
        revision++;
    }

    /** Модель залил сам игрок, а не мост. */
    public boolean ownerFile(String name) {
        return owned.contains(name);
    }

    // -- обычные действия с хранилищем -- //

    @Override
    public String revision() {
        return String.valueOf(revision);
    }

    @Override
    public Map<String, String> list() {
        return index;
    }

    @Override
    public byte[] get(String name) throws Exception {
        String hash = index.get(name);
        String nickname = nicknames.get(name);
        if (hash == null || nickname == null)
            return null;

        byte[] cached = fromCache(hash);
        if (cached != null)
            return cached;

        String key = Crypto.normalize(nickname);
        CompletableFuture<byte[]> waiting = waitingData.computeIfAbsent(key, ignored -> new CompletableFuture<>());
        ShareNet.requestAvatar(nickname);
        try {
            return waiting.get(GET_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            waitingData.remove(key, waiting);
            throw new IllegalStateException("сервер не отдал модель " + nickname + " за "
                    + GET_TIMEOUT_SECONDS + " с");
        }
    }

    @Override
    public void put(String name, byte[] data, String previousHash, String note) throws Exception {
        String nickname = nicknames.getOrDefault(name, name.endsWith(".bin")
                ? name.substring(0, name.length() - 4)
                : name);
        String key = Crypto.normalize(nickname);

        CompletableFuture<String> waiting = waitingPut.computeIfAbsent(key, ignored -> new CompletableFuture<>());
        ShareNet.uploadAvatar(nickname, data);
        String error;
        try {
            error = waiting.get(PUT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            waitingPut.remove(key, waiting);
            throw new IllegalStateException("сервер не ответил на заливку за " + PUT_TIMEOUT_SECONDS + " с");
        }
        if (error != null)
            throw new IllegalStateException(error);
        remember(data);
    }

    @Override
    public void delete(String name, String previousHash, String note) {
        String nickname = nicknames.get(name);
        ShareNet.removeAvatar(nickname == null ? name.replace(".bin", "") : nickname);
    }

    /** Заливка за другого игрока: ник обязателен, потому что это не мы. */
    public void putFor(String nickname, byte[] data) throws Exception {
        put(fileName(nickname), data, null, "");
    }

    // -- кеш -- //

    private Path cacheFile(String hash) {
        return cache.resolve(hash + ".bin");
    }

    private byte[] fromCache(String hash) {
        try {
            Path file = cacheFile(hash);
            if (!Files.isRegularFile(file))
                return null;
            byte[] data = Files.readAllBytes(file);
            // хеш заодно проверяет, что файл не побился
            if (!Crypto.hash(data).equals(hash)) {
                Files.deleteIfExists(file);
                return null;
            }
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    private void remember(byte[] data) {
        if (data == null)
            return;
        try {
            Files.write(cacheFile(Crypto.hash(data)), data);
        } catch (Exception e) {
            FiguraShare.LOGGER.debug("Не сохранить модель в кеш", e);
        }
    }

    /** Кеш не должен расти бесконечно: держим последние триста файлов. */
    private void trimCache() throws Exception {
        try (java.util.stream.Stream<Path> files = Files.list(cache)) {
            java.util.List<Path> all = files.filter(Files::isRegularFile)
                    .sorted((a, b) -> Long.compare(lastModified(b), lastModified(a)))
                    .toList();
            for (int i = 300; i < all.size(); i++)
                Files.deleteIfExists(all.get(i));
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (Exception e) {
            return 0;
        }
    }
}
