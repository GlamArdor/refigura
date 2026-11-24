package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.backend2.NetworkStuff;
import org.figuramc.figura.config.Configs;

import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * The avatar server end to end: start it, log in (this dev client has no Mojang session, like a pirated
 * one), upload an avatar, watch its pings from a second client, see it on a player that has the same name
 * but another UUID, and make sure another key cannot take the name.
 */
final class BackendTest {
    private static final int PORT = 25599;
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static void run(ClientGameTestContext ctx, TestLog log) {
        String jar = System.getProperty("figuratest.backend");
        if (jar == null || !new File(jar).exists()) {
            log.fail("backend jar not found: " + jar);
            return;
        }
        Process server = null;
        Path dir = null;
        try {
            dir = Files.createTempDirectory("figura-backend-test");
            Files.writeString(dir.resolve("figura-backend.properties"), "port=" + PORT + "\ndata=data\nmojangCheck=false\n");
            server = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar", new File(jar).getAbsolutePath())
                    .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("server.log").toFile()).start();
            waitFor(() -> get("/api/version").statusCode() == 200, 15000);
            log.check("backend starts", true);

            // the client logs in
            ctx.runOnClient(mc -> {
                Configs.SERVER_IP.value = "localhost:" + PORT;
                Configs.SERVER_TLS.value = false;
                NetworkStuff.reAuth();
            });
            long until = System.currentTimeMillis() + 20000;
            ctx.waitFor(mc -> NetworkStuff.isConnected() || System.currentTimeMillis() > until, 100000);
            log.check("client logs in without Mojang (status " + NetworkStuff.backendStatus + ")", NetworkStuff.isConnected());
            if (!NetworkStuff.isConnected())
                return;

            // a test avatar with a ping
            Path avatarDir = dir.resolve("PingAvatar");
            Files.createDirectories(avatarDir);
            Files.writeString(avatarDir.resolve("avatar.json"), "{\"name\":\"Ping test\"}");
            Files.writeString(avatarDir.resolve("script.lua"), "function pings.hello(x) received = x end\n");
            ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(avatarDir));
            long untilLoad = System.currentTimeMillis() + 20000;
            ctx.waitFor(mc -> {
                Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
                return (a != null && a.loaded && a.luaRuntime != null) || System.currentTimeMillis() > untilLoad;
            }, 100000);
            String state = ctx.computeOnClient(mc -> {
                Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
                return a == null ? "no avatar" : "loaded=" + a.loaded + " nbt=" + (a.nbt != null) + " lua=" + (a.luaRuntime != null) + " error=" + (a.errorText == null ? "-" : a.errorText.getString());
            });
            if (!log.check("ping test avatar loads (" + state + ")", state.contains("lua=true")))
                return;
            ctx.runOnClient(mc -> NetworkStuff.uploadAvatar(AvatarManager.getLoadedAvatar(mc.player.getUUID())));
            long untilUp = System.currentTimeMillis() + 15000;
            ctx.waitFor(mc -> AvatarManager.localUploaded || System.currentTimeMillis() > untilUp, 100000);
            log.check("avatar uploads", AvatarManager.localUploaded);
            String myName = ctx.computeOnClient(mc -> mc.player.getGameProfile().name());

            // a second client watches that name and must get the ping under the UUID it chose
            String token = login("Watcher", KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
            UUID seenAs = UUID.randomUUID();
            CopyOnWriteArrayList<byte[]> received = new CopyOnWriteArrayList<>();
            WebSocket ws = HTTP.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + PORT + "/ws"), new WebSocket.Listener() {
                @Override
                public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                    byte[] bytes = new byte[data.remaining()];
                    data.get(bytes);
                    received.add(bytes);
                    webSocket.request(1);
                    return null;
                }
            }).get(5, TimeUnit.SECONDS);
            ws.sendBinary(ByteBuffer.wrap(concat(new byte[]{0}, token.getBytes(StandardCharsets.UTF_8))), true).get();
            ByteBuffer sub = ByteBuffer.allocate(17 + myName.length());
            sub.put((byte) 2).putLong(seenAs.getMostSignificantBits()).putLong(seenAs.getLeastSignificantBits()).put(myName.getBytes(StandardCharsets.UTF_8));
            ws.sendBinary(ByteBuffer.wrap(sub.array()), true).get();
            Thread.sleep(300);
            ctx.runOnClient(mc -> {
                Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
                a.luaRuntime.load("test", "pings.hello(42)").call();
            });
            waitFor(() -> received.stream().anyMatch(b -> b.length > 17 && b[0] == 1), 5000);
            byte[] ping = received.stream().filter(b -> b.length > 17 && b[0] == 1).findFirst().orElse(null);
            boolean rightUuid = ping != null && ByteBuffer.wrap(ping, 1, 16).getLong() == seenAs.getMostSignificantBits();
            log.check("ping reaches another client under its own UUID", rightUuid);
            ctx.waitTicks(5); // the sender runs its own ping from the avatar's event queue
            boolean ranLocally = ctx.computeOnClient(mc -> {
                Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
                return a.luaRuntime.load("check", "return received").call().toint() == 42;
            });
            log.check("ping runs on the sender too", ranLocally);
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").get();

            // the same player seen under another UUID (online UUID vs offline one) gets the avatar by name
            UUID otherUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + myName).getBytes(StandardCharsets.UTF_8));
            ctx.runOnClient(mc -> {
                RemotePlayer twin = new RemotePlayer(mc.level, new GameProfile(otherUuid, myName));
                twin.setId(799999);
                twin.snapTo(0.5, -60, 3.5, 180, 0);
                mc.level.addEntity(twin);
                AvatarManager.getAvatar(twin);
            });
            long untilTwin = System.currentTimeMillis() + 15000;
            ctx.waitFor(mc -> {
                Avatar a = AvatarManager.getLoadedAvatar(otherUuid);
                return (a != null && a.loaded && a.nbt != null) || System.currentTimeMillis() > untilTwin;
            }, 100000);
            Avatar twinAvatar = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(otherUuid));
            log.check("avatar found for the same name under another UUID", twinAvatar != null && "Ping test".equals(twinAvatar.name));

            // another device cannot take the name
            int status;
            try {
                login(myName, KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
                status = 200;
            } catch (IllegalStateException e) {
                status = Integer.parseInt(e.getMessage());
            }
            log.eq("a second key for a taken name is refused", status, 403);

            // until the admin frees it from the server console
            server.getOutputStream().write(("free " + myName + "\n").getBytes(StandardCharsets.UTF_8));
            server.getOutputStream().flush();
            Thread.sleep(1000);
            try {
                login(myName, KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
                status = 200;
            } catch (IllegalStateException e) {
                status = Integer.parseInt(e.getMessage());
            }
            log.eq("after \"free\" in the console the name goes to a new key", status, 200);
        } catch (Throwable e) {
            log.fail("backend test: " + e);
        } finally {
            if (server != null)
                server.destroy();
            ctx.runOnClient(mc -> NetworkStuff.disconnect("test over"));
            if (dir != null) {
                try {
                    Files.copy(dir.resolve("server.log"), Path.of("backend-server.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception ignored) {
                }
                try (var files = Files.walk(dir)) {
                    files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String login(String name, KeyPair keys) throws Exception {
        String id = get("/api/auth/id?username=" + name).body();
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(keys.getPrivate());
        signature.update(("figura-auth:" + id + ":" + name).getBytes(StandardCharsets.UTF_8));
        String key = URLEncoder.encode(Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()), StandardCharsets.UTF_8);
        String sig = URLEncoder.encode(Base64.getEncoder().encodeToString(signature.sign()), StandardCharsets.UTF_8);
        HttpResponse<String> response = get("/api/auth/verify?id=" + id + "&username=" + name + "&key=" + key + "&sig=" + sig);
        if (response.statusCode() != 200)
            throw new IllegalStateException(String.valueOf(response.statusCode()));
        return response.body();
    }

    private static HttpResponse<String> get(String path) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + path)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void waitFor(Check check, long millis) throws InterruptedException {
        long until = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < until) {
            try {
                if (check.ok())
                    return;
            } catch (Exception ignored) {
            }
            Thread.sleep(100);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
