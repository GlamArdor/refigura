package com.glamardor.figurashare.storage;

import com.glamardor.figurashare.crypto.Crypto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Канал в виде обычной папки. Нужен, чтобы проверять всю цепочку
 * без сети и без репозитория: два клиента на одной машине или общая сетевая папка.
 */
public final class LocalFolderStorage implements Storage {

    private final Path root;

    public LocalFolderStorage(Path root) {
        this.root = root;
        try {
            Files.createDirectories(root);
        } catch (Exception ignored) {
        }
    }

    @Override
    public String revision() throws Exception {
        long newest = 0;
        int count = 0;
        try (Stream<Path> files = Files.list(root)) {
            for (Path path : files.toList()) {
                newest = Math.max(newest, Files.getLastModifiedTime(path).toMillis());
                count++;
            }
        }
        return newest + ":" + count;
    }

    @Override
    public Map<String, String> list() throws Exception {
        Map<String, String> out = new HashMap<>();
        try (Stream<Path> files = Files.list(root)) {
            for (Path path : files.toList()) {
                if (Files.isRegularFile(path))
                    out.put(path.getFileName().toString(), Crypto.hash(Files.readAllBytes(path)));
            }
        }
        return out;
    }

    @Override
    public byte[] get(String name) throws Exception {
        Path path = root.resolve(name);
        return Files.exists(path) ? Files.readAllBytes(path) : null;
    }

    @Override
    public void put(String name, byte[] data, String previousHash, String note) throws Exception {
        Files.write(root.resolve(name), data);
    }

    @Override
    public void delete(String name, String previousHash, String note) throws Exception {
        Files.deleteIfExists(root.resolve(name));
    }

    @Override
    public String fileName(String nickname) {
        return Crypto.normalize(nickname) + ".bin";
    }

    @Override
    public String describe() {
        return "папка " + root;
    }
}
