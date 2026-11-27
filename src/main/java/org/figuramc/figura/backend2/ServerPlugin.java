package org.figuramc.figura.backend2;

import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.UserData;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plugin mode: the game server runs FiguraShareBridge and answered the handshake.
 *
 * Then every avatar and ping of other players comes from the server channel only, and nothing
 * Figura fetches from the official backend for them is applied (many players cannot reach the
 * backend, and two sources of the same avatar fight). The backend stays connected in the
 * background: through it this client bridges players with plain Figura into the channel.
 * Without the plugin, and in singleplayer, nothing changes.
 *
 * The state is set by Figura Share (com.glamardor.figurashare), which owns the channel.
 */
public final class ServerPlugin {

    /** What the wardrobe needs from the channel. Set by Figura Share on start. */
    public interface Channel {
        /** The server takes avatars through the channel (handshake answered or the channel registered). */
        boolean canUpload();

        /** Put the own avatar into the channel; done(true/false) runs on the game thread. */
        void upload(byte[] avatar, java.util.function.Consumer<Boolean> done);

        /** Take the own avatar out of the channel. */
        void delete();

        /** The own avatar is not loaded and was not tried on: show the one from the channel. */
        void loadOwn();

        /** The backend says another player equipped a new avatar (plugin mode). */
        void backendChanged(UUID id);
    }

    public static volatile Channel channel;

    private static volatile boolean active;
    private static volatile String version = "";
    private static volatile int bridges;

    /** Players whose backend fetch was skipped in plugin mode: fetched again when the mode ends. */
    private static final Set<UUID> SKIPPED = ConcurrentHashMap.newKeySet();

    private ServerPlugin() {
    }

    public static boolean active() {
        return active;
    }

    public static String version() {
        return version;
    }

    public static int bridges() {
        return bridges;
    }

    public static boolean canUpload() {
        Channel c = channel;
        return c != null && c.canUpload();
    }

    public static void setBridges(int count) {
        bridges = count;
    }

    /** The plugin answered (or the server changed and the mode ends). Game thread. */
    public static void set(boolean on, String pluginVersion, int bridgeCount) {
        version = on ? pluginVersion : "";
        bridges = on ? bridgeCount : 0;
        if (active == on)
            return;
        active = on;
        FiguraMod.LOGGER.info(on ? "Server plugin FiguraShareBridge " + pluginVersion + ": avatars and pings of others come from the server"
                : "Server plugin mode off: avatars of others come from the backend again");
        if (!on) {
            // let Figura fetch the players it skipped
            for (UUID id : SKIPPED)
                AvatarManager.clearAvatars(id);
            SKIPPED.clear();
        }
    }

    /** Fetching this player's avatar from the backend is skipped (another player, plugin mode). */
    public static boolean skipFetch(UUID id) {
        if (!active || FiguraMod.isLocal(id))
            return false;
        SKIPPED.add(id);
        return true;
    }

    /**
     * Backend data for this user must not be applied: it is the avatar Figura shows for another
     * player. Users the bridge asks the backend for itself are not in the loaded list and pass.
     */
    public static boolean blocks(UserData user) {
        return active && !FiguraMod.isLocal(user.id) && AvatarManager.isLoadedUser(user);
    }

    /** Short state for F3 and the wardrobe tooltip. */
    public static String describe() {
        if (active)
            return "plugin " + version + ", bridges " + bridges + ", backend " + (NetworkStuff.isConnected() ? "connected" : "not connected");
        return canUpload() ? "old plugin (no handshake), backend " + (NetworkStuff.isConnected() ? "connected" : "not connected")
                : "no plugin, backend " + (NetworkStuff.isConnected() ? "connected" : "not connected");
    }
}
