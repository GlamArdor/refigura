package com.glamardor.figurabackend;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Users and avatar files on disk. A user is a player name: names are what licensed and pirated clients
 * agree on, while their UUIDs differ between offline-mode servers and the launcher. Avatar files are kept
 * once per content hash.
 */
public final class Store {
    public static final class User {
        public String name;
        public String publicKey;
        public boolean licensed;
        public String mojangUuid;
        public Map<String, String> avatars = new LinkedHashMap<>(); // avatar id -> hash
        public List<String> equipped = new ArrayList<>();           // avatar ids
        public long lastSeen;

        public String key() {
            return keyOf(name);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path usersDir;
    private final Path avatarsDir;
    private final Map<String, User> users = new ConcurrentHashMap<>();
    private final Map<UUID, String> ownerIds = new ConcurrentHashMap<>();

    public Store(Path data) throws IOException {
        usersDir = data.resolve("users");
        avatarsDir = data.resolve("avatars");
        Files.createDirectories(usersDir);
        Files.createDirectories(avatarsDir);
        try (Stream<Path> files = Files.list(usersDir)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (!file.toString().endsWith(".json"))
                    continue;
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    User user = GSON.fromJson(reader, User.class);
                    if (user != null && user.name != null)
                        put(user);
                }
            }
        }
    }

    public static String keyOf(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** Stable id the clients use as the avatar owner in download URLs. */
    public static UUID ownerId(String key) {
        return UUID.nameUUIDFromBytes(("figura-user:" + key).getBytes(StandardCharsets.UTF_8));
    }

    private void put(User user) {
        users.put(user.key(), user);
        ownerIds.put(ownerId(user.key()), user.key());
    }

    public User get(String name) {
        return name == null ? null : users.get(keyOf(name));
    }

    public User byOwnerId(UUID ownerId) {
        String key = ownerIds.get(ownerId);
        return key == null ? null : users.get(key);
    }

    public synchronized User create(String name) {
        User user = new User();
        user.name = name;
        user.lastSeen = System.currentTimeMillis();
        put(user);
        return user;
    }

    public synchronized void save(User user) throws IOException {
        Path tmp = usersDir.resolve(user.key() + ".json.tmp");
        try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            GSON.toJson(user, writer);
        }
        Files.move(tmp, usersDir.resolve(user.key() + ".json"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // -- avatar files -- //

    public static String hash(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String putAvatar(byte[] data) throws IOException {
        String hash = hash(data);
        Path file = avatarsDir.resolve(hash + ".moon");
        if (!Files.exists(file)) {
            Path tmp = avatarsDir.resolve(hash + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        return hash;
    }

    public byte[] readAvatar(String hash) throws IOException {
        Path file = avatarsDir.resolve(hash + ".moon");
        return Files.exists(file) ? Files.readAllBytes(file) : null;
    }

    /** Drops an avatar file nobody refers to any more. */
    public synchronized void collect(String hash) throws IOException {
        for (User user : users.values())
            if (user.avatars.containsValue(hash))
                return;
        Files.deleteIfExists(avatarsDir.resolve(hash + ".moon"));
    }

    public int userCount() {
        return users.size();
    }

    public List<User> users() {
        List<User> list = new ArrayList<>(users.values());
        list.sort((a, b) -> Long.compare(b.lastSeen, a.lastSeen));
        return list;
    }

    /** Forgets a user: the name is free for the next key that logs in with it. Returns false for an unknown name. */
    public synchronized boolean remove(String name) throws IOException {
        User user = users.remove(keyOf(name));
        if (user == null)
            return false;
        ownerIds.remove(ownerId(user.key()));
        Files.deleteIfExists(usersDir.resolve(user.key() + ".json"));
        for (String hash : user.avatars.values())
            collect(hash);
        return true;
    }
}
