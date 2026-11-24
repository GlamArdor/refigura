package com.glamardor.figurabackend;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Login without relying on Mojang alone. Every client keeps an Ed25519 key and signs the login challenge
 * with it; the first key that logs in with a name owns that name. Licensed clients additionally do the usual
 * Mojang "join server" step, and a name proven through Mojang can be taken over from a key that grabbed it.
 */
public final class Auth {
    public record Session(String key, String name, long created) {
    }

    public static final class AuthException extends Exception {
        public final int status;

        public AuthException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final long CHALLENGE_TTL = 120_000;
    private static final long TOKEN_TTL = 24 * 3600_000L;

    private record Challenge(String username, long created) {
    }

    private final Config config;
    private final Store store;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    public Auth(Config config, Store store) {
        this.config = config;
        this.store = store;
    }

    public String challenge(String username) throws AuthException {
        if (username == null || !NAME.matcher(username).matches())
            throw new AuthException(400, "bad username");
        long now = System.currentTimeMillis();
        challenges.values().removeIf(c -> now - c.created > CHALLENGE_TTL);
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        String id = HexFormat.of().formatHex(bytes);
        challenges.put(id, new Challenge(username, now));
        return id;
    }

    public String verify(String id, String username, String keyB64, String sigB64) throws Exception {
        Challenge challenge = id == null ? null : challenges.remove(id);
        if (challenge == null || username == null || !challenge.username.equalsIgnoreCase(username)
                || System.currentTimeMillis() - challenge.created > CHALLENGE_TTL)
            throw new AuthException(401, "unknown or expired challenge");

        String mojangUuid = config.mojangCheck ? hasJoined(challenge.username, id) : null;
        boolean signed = keyB64 != null && sigB64 != null && signatureValid(keyB64, sigB64, id, challenge.username);
        if (mojangUuid == null && !signed)
            throw new AuthException(401, "no valid signature");

        Store.User user = store.get(challenge.username);
        synchronized (store) {
            if (user == null) {
                user = store.create(challenge.username);
            } else if (user.publicKey != null && keyB64 != null && !user.publicKey.equals(keyB64)) {
                // somebody else's key: only Mojang can prove this is the real owner
                if (mojangUuid == null || (user.licensed && !mojangUuid.equals(user.mojangUuid)))
                    throw new AuthException(403, "this name is registered from another device");
            } else if (user.publicKey == null && user.licensed && mojangUuid == null) {
                throw new AuthException(403, "this name belongs to a licensed account");
            }
            if (keyB64 != null && (signed || mojangUuid != null))
                user.publicKey = keyB64;
            if (mojangUuid != null) {
                user.licensed = true;
                user.mojangUuid = mojangUuid;
            }
            user.name = challenge.username;
            user.lastSeen = System.currentTimeMillis();
            store.save(user);
        }

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        sessions.values().removeIf(s -> now - s.created > TOKEN_TTL);
        sessions.put(token, new Session(user.key(), user.name, now));
        return token;
    }

    /** Logs a user out everywhere (after the name was freed). */
    public void dropSessions(String key) {
        sessions.values().removeIf(s -> s.key().equals(key));
    }

    public Session session(String token) {
        if (token == null)
            return null;
        Session session = sessions.get(token);
        if (session == null || System.currentTimeMillis() - session.created > TOKEN_TTL)
            return null;
        return session;
    }

    static String signedText(String challengeId, String username) {
        return "figura-auth:" + challengeId + ":" + username;
    }

    private static boolean signatureValid(String keyB64, String sigB64, String id, String username) {
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(keyB64)));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update(signedText(id, username).getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(sigB64));
        } catch (Exception e) {
            return false;
        }
    }

    /** Mojang's answer to "did this player join with this server id", the same check a real server makes. */
    private String hasJoined(String username, String serverId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
                    + URLEncoder.encode(username, StandardCharsets.UTF_8) + "&serverId=" + serverId)).timeout(Duration.ofSeconds(5)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().isBlank())
                return null;
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            return json.has("id") ? json.get("id").getAsString() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
