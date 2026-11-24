package com.glamardor.figurabackend;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** figura-backend.properties next to the jar; written with defaults on first start. */
public final class Config {
    public final int port;
    public final Path data;
    public final String motd;
    public final int maxAvatarSize;
    public final int maxAvatarsPerUser;
    public final boolean mojangCheck;
    public final int pingSize;
    public final int pingRate;
    public final String assetsUpstream;
    public final boolean logRequests;

    private Config(Properties p) {
        port = Integer.parseInt(p.getProperty("port", "25500"));
        data = Path.of(p.getProperty("data", "data"));
        motd = p.getProperty("motd", "{\"text\":\"Figura server\"}");
        maxAvatarSize = Integer.parseInt(p.getProperty("maxAvatarSize", "524288"));
        maxAvatarsPerUser = Integer.parseInt(p.getProperty("maxAvatarsPerUser", "10"));
        mojangCheck = Boolean.parseBoolean(p.getProperty("mojangCheck", "true"));
        pingSize = Integer.parseInt(p.getProperty("pingSize", "1024"));
        pingRate = Integer.parseInt(p.getProperty("pingRate", "32"));
        assetsUpstream = p.getProperty("assetsUpstream", "https://figura.moonlight-devs.org/api/assets");
        logRequests = Boolean.parseBoolean(p.getProperty("logRequests", "false"));
    }

    public static Config load(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            }
        } else {
            p.setProperty("port", "25500");
            p.setProperty("data", "data");
            p.setProperty("motd", "{\"text\":\"Figura server\"}");
            p.setProperty("maxAvatarSize", "524288");
            p.setProperty("maxAvatarsPerUser", "10");
            p.setProperty("mojangCheck", "true");
            p.setProperty("pingSize", "1024");
            p.setProperty("pingRate", "32");
            p.setProperty("assetsUpstream", "https://figura.moonlight-devs.org/api/assets");
            p.setProperty("logRequests", "false");
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "Figura backend. motd is a Minecraft text component in JSON.");
            }
        }
        return new Config(p);
    }
}
