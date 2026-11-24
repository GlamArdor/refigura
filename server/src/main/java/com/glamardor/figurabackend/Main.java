package com.glamardor.figurabackend;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;

/**
 * A Figura backend for one community: the HTTP API and websocket the Figura client expects, with logins
 * that work for licensed and pirated accounts alike (see Auth), avatars stored on this machine.
 */
public final class Main {
    private static final String VERSION = "0.1.6";

    private final Config config;
    private final Store store;
    private final Auth auth;
    private final Hub hub;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build();

    private Main(Config config) throws Exception {
        this.config = config;
        this.store = new Store(config.data);
        this.auth = new Auth(config, store);
        this.hub = new Hub(config, auth, store);
    }

    public static void main(String[] args) throws Exception {
        Path configFile = Path.of(args.length > 0 ? args[0] : "figura-backend.properties");
        Config config = Config.load(configFile);
        new Main(config).start();
    }

    private void start() {
        Javalin app = Javalin.create(cfg -> {
            cfg.showJavalinBanner = false;
            cfg.router.treatMultipleSlashesAsSingleSlash = true;
            cfg.http.maxRequestSize = config.maxAvatarSize + 4096L;
            cfg.jetty.modifyWebSocketServletFactory(ws -> {
                ws.setMaxBinaryMessageSize(config.pingSize + 64L);
                ws.setIdleTimeout(Duration.ofMinutes(5));
            });
        });

        // -- login -- //
        app.get("/api/auth/id", ctx -> {
            try {
                ctx.result(auth.challenge(ctx.queryParam("username")));
            } catch (Auth.AuthException e) {
                ctx.status(e.status).result(e.getMessage());
            }
        });
        app.get("/api/auth/verify", ctx -> {
            try {
                ctx.result(auth.verify(ctx.queryParam("id"), ctx.queryParam("username"), ctx.queryParam("key"), ctx.queryParam("sig")));
            } catch (Auth.AuthException e) {
                ctx.status(e.status).result(e.getMessage());
            }
        });

        // -- public info -- //
        app.get("/api/version", ctx -> ctx.contentType("application/json").result(json("release", VERSION, "prerelease", VERSION).toString()));
        app.get("/api/motd", ctx -> ctx.result(config.motd));
        app.get("/api/limits", ctx -> {
            JsonObject rate = new JsonObject();
            rate.addProperty("pingSize", config.pingSize);
            rate.addProperty("pingRate", config.pingRate);
            rate.addProperty("equip", 1);
            rate.addProperty("download", 50);
            rate.addProperty("upload", 1);
            JsonObject limits = new JsonObject();
            limits.addProperty("maxAvatarSize", config.maxAvatarSize);
            limits.addProperty("maxAvatars", config.maxAvatarsPerUser);
            JsonObject root = new JsonObject();
            root.add("rate", rate);
            root.add("limits", limits);
            ctx.contentType("application/json").result(root.toString());
        });
        app.get("/api/status", ctx -> ctx.contentType("application/json").result(json("users", String.valueOf(store.userCount()), "online", String.valueOf(hub.online())).toString()));

        // backend assets (emoji fonts and such): mirrored from the official server once, then served from disk
        app.get("/api/assets/{version}", ctx -> asset(ctx, ctx.pathParam("version"), null));
        app.get("/api/assets/{version}/<path>", ctx -> asset(ctx, ctx.pathParam("version"), ctx.pathParam("path")));

        // -- authenticated -- //
        app.get("/api", ctx -> ctx.status(session(ctx) == null ? 401 : 200));
        app.get("/api/", ctx -> ctx.status(session(ctx) == null ? 401 : 200));

        app.post("/api/equip", ctx -> {
            Auth.Session session = session(ctx);
            if (session == null) { ctx.status(401); return; }
            Store.User user = store.get(session.name());
            ArrayList<String> ids = new ArrayList<>();
            for (JsonElement e : JsonParser.parseString(ctx.body()).getAsJsonArray()) {
                String id = e.getAsJsonObject().get("id").getAsString();
                if (user.avatars.containsKey(id) && !ids.contains(id))
                    ids.add(id);
            }
            user.equipped = ids;
            store.save(user);
            hub.avatarChanged(user.key(), ctx.header("token"));
            ctx.status(200);
        });
        app.post("/api/temp_badges", ctx -> ctx.status(session(ctx) == null ? 401 : 200));

        app.put("/api/{id}", ctx -> {
            Auth.Session session = session(ctx);
            if (session == null) { ctx.status(401); return; }
            byte[] body = ctx.bodyAsBytes();
            if (body.length > config.maxAvatarSize) { ctx.status(413); return; }
            if (body.length < 2 || (body[0] & 0xFF) != 0x1F || (body[1] & 0xFF) != 0x8B) { ctx.status(400).result("not a compressed avatar"); return; }
            String id = ctx.pathParam("id");
            if (!id.matches("[A-Za-z0-9_.-]{1,64}")) { ctx.status(400); return; }
            Store.User user = store.get(session.name());
            if (!user.avatars.containsKey(id) && user.avatars.size() >= config.maxAvatarsPerUser) { ctx.status(507); return; }
            String hash = store.putAvatar(body);
            String old = user.avatars.put(id, hash);
            store.save(user);
            if (old != null && !old.equals(hash))
                store.collect(old);
            hub.avatarChanged(user.key(), ctx.header("token"));
            ctx.status(200);
        });
        app.delete("/api/{id}", ctx -> {
            Auth.Session session = session(ctx);
            if (session == null) { ctx.status(401); return; }
            Store.User user = store.get(session.name());
            String old = user.avatars.remove(ctx.pathParam("id"));
            if (old == null) { ctx.status(404); return; }
            user.equipped.remove(ctx.pathParam("id"));
            store.save(user);
            store.collect(old);
            hub.avatarChanged(user.key(), ctx.header("token"));
            ctx.status(200);
        });

        // a player's equipped avatars: looked up by name (sent by our client), else by a UUID seen before
        app.get("/api/{uuid}", ctx -> {
            if (session(ctx) == null) { ctx.status(401); return; }
            UUID uuid;
            try {
                uuid = UUID.fromString(ctx.pathParam("uuid"));
            } catch (IllegalArgumentException e) {
                ctx.status(404);
                return;
            }
            String name = ctx.queryParam("name");
            Store.User user = name != null ? store.get(name) : null;
            if (user == null) {
                String key = hub.aliasOf(uuid);
                user = key == null ? null : store.get(key);
            }
            if (user != null)
                hub.alias(uuid, user.key());
            JsonObject root = new JsonObject();
            root.addProperty("uuid", uuid.toString());
            root.addProperty("rank", "default");
            JsonArray equipped = new JsonArray();
            if (user != null) {
                UUID owner = Store.ownerId(user.key());
                for (String id : user.equipped) {
                    String hash = user.avatars.get(id);
                    if (hash == null) continue;
                    JsonObject e = new JsonObject();
                    e.addProperty("id", id);
                    e.addProperty("owner", owner.toString());
                    e.addProperty("hash", hash);
                    equipped.add(e);
                }
            }
            root.add("equipped", equipped);
            JsonObject badges = new JsonObject();
            badges.add("special", new JsonArray());
            badges.add("pride", new JsonArray());
            root.add("equippedBadges", badges);
            ctx.contentType("application/json").result(root.toString());
        });
        app.get("/api/{owner}/{id}", ctx -> {
            if (session(ctx) == null) { ctx.status(401); return; }
            Store.User user;
            try {
                user = store.byOwnerId(UUID.fromString(ctx.pathParam("owner")));
            } catch (IllegalArgumentException e) {
                user = null;
            }
            String hash = user == null ? null : user.avatars.get(ctx.pathParam("id"));
            byte[] data = hash == null ? null : store.readAvatar(hash);
            if (data == null) { ctx.status(404); return; }
            ctx.contentType("application/octet-stream").result(data);
        });

        // every request with logRequests, otherwise only the failed ones
        app.after(ctx -> {
            if (config.logRequests || ctx.status().getCode() >= 400)
                System.out.println(ctx.method() + " " + ctx.path() + " -> " + ctx.status().getCode());
        });

        app.ws("/ws", ws -> {
            ws.onConnect(hub::open);
            ws.onClose(hub::close);
            ws.onError(ctx -> hub.close(ctx));
            ws.onBinaryMessage(ctx -> hub.message(ctx, ctx.data(), ctx.offset(), ctx.length()));
        });

        app.start(config.port);
        System.out.println("Figura backend on port " + config.port + ", " + store.userCount() + " users, data in " + config.data.toAbsolutePath());
        System.out.println("Type \"help\" for commands.");
        Thread console = new Thread(() -> console(app), "console");
        console.setDaemon(true);
        console.start();
    }

    /** Commands typed into the server window. Without a console (systemd) stdin is empty and this just ends. */
    private void console(Javalin app) {
        java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.trim().split("\\s+", 2);
                try {
                    command(app, parts[0].toLowerCase(java.util.Locale.ROOT), parts.length > 1 ? parts[1].trim() : "");
                } catch (Exception e) {
                    System.out.println("failed: " + e);
                }
            }
        } catch (java.io.IOException ignored) {
        }
    }

    private void command(Javalin app, String command, String arg) throws Exception {
        switch (command) {
            case "" -> {
            }
            case "help" -> System.out.println("""
                    users          everybody who ever logged in, the last seen first
                    user <name>    one user: licensed or not, avatars
                    online         how many clients are connected
                    free <name>    forget a user, the name goes to the next one to log in
                    stop           shut the server down""");
            case "users" -> {
                java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault());
                for (Store.User user : store.users())
                    System.out.printf("%-16s %s  %s  %d avatar(s)%n", user.name, user.licensed ? "licensed" : "        ",
                            format.format(java.time.Instant.ofEpochMilli(user.lastSeen)), user.avatars.size());
                System.out.println(store.userCount() + " users");
            }
            case "user" -> {
                Store.User user = store.get(arg);
                if (user == null) {
                    System.out.println("no user " + arg);
                    return;
                }
                System.out.println(user.name + (user.licensed ? ", licensed " + user.mojangUuid : ", not licensed"));
                System.out.println("avatars: " + user.avatars.keySet() + ", equipped: " + user.equipped);
            }
            case "online" -> System.out.println(hub.online() + " connected");
            case "free" -> {
                Store.User user = store.get(arg);
                if (user == null || !store.remove(arg)) {
                    System.out.println("no user " + arg);
                    return;
                }
                auth.dropSessions(user.key());
                System.out.println(user.name + " freed");
            }
            case "stop" -> {
                app.stop();
                System.exit(0);
            }
            default -> System.out.println("unknown command, try help");
        }
    }

    /** The caller's login, or null when there is none or its user was freed meanwhile. */
    private Auth.Session session(Context ctx) {
        Auth.Session session = auth.session(ctx.header("token"));
        return session == null || store.get(session.name()) == null ? null : session;
    }

    private void asset(Context ctx, String version, String path) throws Exception {
        if (!version.matches("[A-Za-z0-9_.-]+") || (path != null && (path.contains("..") || path.startsWith("/")))) {
            ctx.status(400);
            return;
        }
        Path dir = config.data.resolve("assets").resolve(version);
        Path file = path == null ? dir.resolve("hashes.json") : dir.resolve("files").resolve(path);
        if (!Files.exists(file) || (path == null && Files.getLastModifiedTime(file).toMillis() < System.currentTimeMillis() - 24 * 3600_000L)) {
            String url = config.assetsUpstream + "/" + version + (path == null ? "" : "/" + path);
            try {
                HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() == 200) {
                    Files.createDirectories(file.getParent());
                    Files.write(file, response.body());
                }
            } catch (Exception ignored) {
                // offline upstream: serve what we have
            }
        }
        if (!Files.exists(file)) {
            ctx.status(404);
            return;
        }
        ctx.result(Files.readAllBytes(file));
    }

    private static JsonObject json(String... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i + 1 < kv.length; i += 2)
            o.addProperty(kv[i], kv[i + 1]);
        return o;
    }
}
