package com.glamardor.figurabackend;

import io.javalin.websocket.WsContext;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The websocket side: logged in clients, who listens to whom, ping relay, "avatar changed" events.
 * Clients subscribe with the UUID they see a player under plus that player's name, and get pings and
 * events back under that same UUID, so offline and online UUIDs never have to match.
 */
public final class Hub {
    // client -> server
    static final byte C_TOKEN = 0, C_PING = 1, C_SUB = 2, C_UNSUB = 3;
    // server -> client
    static final byte S_AUTH = 0, S_PING = 1, S_EVENT = 2, S_TOAST = 3, S_CHAT = 4, S_NOTICE = 5;

    static final class Client {
        final WsContext ctx;
        Auth.Session session;
        final Map<String, UUID> subscriptions = new ConcurrentHashMap<>(); // user key -> uuid this client uses
        long rateWindow;
        int rateCount;

        Client(WsContext ctx) {
            this.ctx = ctx;
        }
    }

    private static final long PING_INTERVAL_SECONDS = 60;

    private final Config config;
    private final Auth auth;
    private final Store store;
    private final Map<String, Client> clients = new ConcurrentHashMap<>();          // session id -> client
    private final Map<String, Set<Client>> listeners = new ConcurrentHashMap<>();   // user key -> subscribers
    private final Map<UUID, String> aliases = new ConcurrentHashMap<>();            // uuid -> user key

    public Hub(Config config, Auth auth, Store store) {
        this.config = config;
        this.auth = auth;
        this.store = store;
    }

    public void open(WsContext ctx) {
        clients.put(ctx.sessionId(), new Client(ctx));
        ctx.enableAutomaticPings(PING_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public void close(WsContext ctx) {
        Client client = clients.remove(ctx.sessionId());
        if (client != null)
            for (String key : client.subscriptions.keySet())
                unlisten(key, client);
    }

    public void message(WsContext ctx, byte[] data, int offset, int length) {
        Client client = clients.get(ctx.sessionId());
        if (client == null || length < 1)
            return;
        ByteBuffer in = ByteBuffer.wrap(data, offset, length);
        byte type = in.get();
        if (type == C_TOKEN) {
            String token = StandardCharsets.UTF_8.decode(in).toString();
            client.session = auth.session(token);
            if (client.session == null) {
                ctx.closeSession(4000, "bad token");
                return;
            }
            send(client, new byte[]{S_AUTH});
            return;
        }
        if (client.session == null)
            return;
        switch (type) {
            case C_PING -> ping(client, in);
            case C_SUB -> {
                if (in.remaining() < 16) return;
                UUID uuid = new UUID(in.getLong(), in.getLong());
                String name = in.hasRemaining() ? StandardCharsets.UTF_8.decode(in).toString() : null;
                String key = name != null && !name.isBlank() ? Store.keyOf(name) : aliases.get(uuid);
                if (key == null) return;
                aliases.put(uuid, key);
                client.subscriptions.put(key, uuid);
                listeners.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(client);
            }
            case C_UNSUB -> {
                if (in.remaining() < 16) return;
                UUID uuid = new UUID(in.getLong(), in.getLong());
                String key = aliases.get(uuid);
                if (key != null && client.subscriptions.remove(key) != null)
                    unlisten(key, client);
            }
            default -> {
            }
        }
    }

    private void ping(Client client, ByteBuffer in) {
        if (in.remaining() < 5)
            return;
        int payload = in.remaining() - 5;
        if (payload > config.pingSize) {
            send(client, new byte[]{S_NOTICE, 0});
            return;
        }
        long now = System.currentTimeMillis();
        if (now - client.rateWindow > 1000) {
            client.rateWindow = now;
            client.rateCount = 0;
        }
        if (++client.rateCount > config.pingRate) {
            if (client.rateCount == config.pingRate + 1)
                send(client, new byte[]{S_NOTICE, 1});
            return;
        }
        int id = in.getInt();
        byte sync = in.get();
        byte[] body = new byte[payload];
        in.get(body);
        Set<Client> targets = listeners.get(client.session.key());
        if (targets == null)
            return;
        for (Client target : targets) {
            // "sync" pings come back to the sender too, so it runs them at the same moment as everybody else
            if (target == client && sync == 0)
                continue;
            UUID as = target.subscriptions.get(client.session.key());
            if (as == null)
                continue;
            ByteBuffer out = ByteBuffer.allocate(1 + 16 + 4 + 1 + body.length);
            out.put(S_PING).putLong(as.getMostSignificantBits()).putLong(as.getLeastSignificantBits()).putInt(id).put(sync).put(body);
            send(target, out.array());
        }
    }

    /** Tells everybody watching this user to reload the avatar, except the session that made the change. */
    public void avatarChanged(String key, String token) {
        Set<Client> targets = listeners.get(key);
        if (targets == null)
            return;
        Auth.Session origin = auth.session(token);
        for (Client target : targets) {
            if (origin != null && target.session == origin)
                continue;
            UUID as = target.subscriptions.get(key);
            if (as == null)
                continue;
            ByteBuffer out = ByteBuffer.allocate(17);
            out.put(S_EVENT).putLong(as.getMostSignificantBits()).putLong(as.getLeastSignificantBits());
            send(target, out.array());
        }
    }

    /** Remembers which user a UUID belongs to (for lookups that come without a name). */
    public void alias(UUID uuid, String key) {
        aliases.put(uuid, key);
    }

    public String aliasOf(UUID uuid) {
        return aliases.get(uuid);
    }

    public int online() {
        return clients.size();
    }

    private void unlisten(String key, Client client) {
        Set<Client> set = listeners.get(key);
        if (set != null) {
            set.remove(client);
            if (set.isEmpty())
                listeners.remove(key, set);
        }
    }

    private static void send(Client client, byte[] data) {
        try {
            if (client.ctx.session.isOpen())
                client.ctx.send(ByteBuffer.wrap(data));
        } catch (Exception ignored) {
        }
    }
}
