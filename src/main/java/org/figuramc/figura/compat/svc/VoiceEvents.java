package org.figuramc.figura.compat.svc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.lua.api.event.LuaEvent;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.luaj.vm2.LuaNumber;
import org.figuramc.luaj.vm2.LuaString;
import org.figuramc.luaj.vm2.LuaTable;

import java.util.UUID;

/**
 * The voice events that run on the main thread, apart from SVCPlugin so the game test can call them without Simple
 * Voice Chat. Every 20 ms voice frame gets its own budget the size of the RENDER one: the render budget is refilled
 * only when the avatar is drawn, and voice comes 50 times a second, also from players behind the camera, so sharing
 * it ran an avatar dry and broke its script ("overran resource limits") while its player talked.
 */
public final class VoiceEvents {
    private VoiceEvents() {
    }

    /** Another player's voice: that player's avatar hears it as MICROPHONE (name, pcm). */
    public static void otherSpoke(UUID speaker, short[] pcm) {
        Avatar avatar = AvatarManager.getLoadedAvatar(speaker);
        if (avatar == null || avatar.luaRuntime == null)
            return;
        LuaEvent microphone = avatar.luaRuntime.events.MICROPHONE;
        ClientLevel level = Minecraft.getInstance().level;
        Player player = level == null ? null : level.getPlayerByUUID(speaker);
        if (microphone.__len() <= 0 || player == null)
            return;
        avatar.run(microphone, budget(avatar), LuaString.valueOf(player.getName().getString()), pcmLuaEncode(pcm));
    }

    /** The local player's voice for the old svc.microphone event. */
    public static void localSpoke(short[] pcm) {
        Avatar avatar = AvatarManager.getLoadedAvatar(FiguraMod.getLocalPlayerUUID());
        if (avatar != null && avatar.luaRuntime != null && avatar.luaRuntime.events.LEGACY_MICROPHONE.__len() > 0)
            avatar.run(avatar.luaRuntime.events.LEGACY_MICROPHONE, budget(avatar), pcmLuaEncode(pcm));
    }

    static Avatar.Instructions budget(Avatar avatar) {
        return new Avatar.Instructions(avatar.permissions.get(Permissions.RENDER_INST));
    }

    // indices as FiguraSVC had them: written from 0, read back from 1; avatars depend on it
    static LuaTable pcmLuaEncode(short[] rawAudio) {
        LuaTable table = new LuaTable();
        for (int i = 0; i < rawAudio.length; i++)
            table.set(i, LuaNumber.valueOf(rawAudio[i]));
        return table;
    }

    static short[] pcmLuaDecode(LuaTable table) {
        short[] pcm = new short[table.length()];
        for (int i = 0; i < pcm.length; i++)
            pcm[i] = table.get(i + 1).toshort();
        return pcm;
    }
}
