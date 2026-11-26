package org.figuramc.figura.backend2;

import org.figuramc.figura.config.Configs;

/**
 * Where the avatar server lives: "host" or "host:port" from the server_ip setting, over TLS (https/wss) or
 * plain (http/ws) by the server_tls setting, so a server without a certificate can be used too.
 */
public final class BackendAddress {
    private BackendAddress() {
    }

    public static String hostWithPort() {
        String value = Configs.SERVER_IP.value.trim();
        value = value.replaceFirst("^(?i)(https?|wss?)://", "");
        int slash = value.indexOf('/');
        return slash >= 0 ? value.substring(0, slash) : value;
    }

    public static String host() {
        String hostPort = hostWithPort();
        int colon = hostPort.lastIndexOf(':');
        return colon > 0 && hostPort.indexOf(']') < colon ? hostPort.substring(0, colon) : hostPort;
    }

    public static boolean secure() {
        String value = Configs.SERVER_IP.value.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("http://") || value.startsWith("ws://"))
            return false;
        if (value.startsWith("https://") || value.startsWith("wss://"))
            return true;
        return Configs.SERVER_TLS.value;
    }

    /**
     * The official Figura server: spoken to exactly like the original mod does (Mojang login only, v4 UUIDs, no
     * names in requests). Offline-mode players get their avatars through the game server instead (figurashare).
     */
    public static boolean official() {
        String host = host().toLowerCase(java.util.Locale.ROOT);
        return host.equals("figura.moonlight-devs.org") || host.endsWith(".figuramc.org") || host.equals("figuramc.org");
    }

    public static String http() {
        return (secure() ? "https://" : "http://") + hostWithPort() + "/api";
    }

    public static String ws() {
        return (secure() ? "wss://" : "ws://") + hostWithPort() + "/ws";
    }
}
