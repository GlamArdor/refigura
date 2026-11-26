package org.figuramc.figura.compat.svc;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.lua.FiguraLuaRuntime;
import org.figuramc.figura.lua.api.event.LuaEvent;
import org.figuramc.luaj.vm2.LuaNumber;
import org.figuramc.luaj.vm2.LuaString;
import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.Varargs;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Simple Voice Chat events for avatars, from the FiguraSVC add-on by KnownSH (LGPL-2.1).
 * <p>
 * Both handlers are called on the voice chat thread. Lua must not run there at the same time as on the main
 * thread (LuaJ breaks: "vm error: ArrayIndexOutOfBoundsException" in later requires and keyframe expressions),
 * so MICROPHONE and the legacy event, whose results are not needed, are handed to the main thread, and only
 * HOST_MICROPHONE, which rewrites the outgoing voice, runs here, under the avatar's Lua lock with a short wait.
 * The idea of this split comes from kwangsoo-assemble's FiguraSVC fork.
 */
public class SVCPlugin implements VoicechatPlugin {
    private static final long HOST_LOCK_WAIT_MS = 5;

    @Override
    public String getPluginId() {
        return "figurasvc";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(ClientSoundEvent.class, this::onLocalPlayerSpeak);
        registration.registerEvent(ClientReceiveSoundEvent.class, this::onLocalPlayerReceive);
    }

    // another player's voice: that player's avatar hears it as MICROPHONE
    private void onLocalPlayerReceive(ClientReceiveSoundEvent event) {
        UUID speaker = event.getId();
        Avatar avatar = AvatarManager.getLoadedAvatar(speaker);
        if (avatar == null || avatar.luaRuntime == null || avatar.luaRuntime.events.MICROPHONE.__len() <= 0)
            return;
        short[] pcm = event.getRawAudio().clone();
        Minecraft.getInstance().execute(() -> {
            Avatar current = AvatarManager.getLoadedAvatar(speaker);
            if (current == null || current.luaRuntime == null)
                return;
            LuaEvent microphone = current.luaRuntime.events.MICROPHONE;
            ClientLevel level = Minecraft.getInstance().level;
            Player player = level == null ? null : level.getPlayerByUUID(speaker);
            if (microphone.__len() <= 0 || player == null)
                return;
            current.run(microphone, current.render, LuaString.valueOf(player.getName().getString()), pcmLuaEncode(pcm));
        });
    }

    // the local player speaks: the old svc.microphone event, then HOST_MICROPHONE, which may change the voice
    private void onLocalPlayerSpeak(ClientSoundEvent event) {
        Avatar local = AvatarManager.getLoadedAvatar(FiguraMod.getLocalPlayerUUID());
        if (local == null)
            return;
        FiguraLuaRuntime runtime = local.luaRuntime;
        if (runtime == null)
            return;

        if (!event.getVoicechat().isMuted() && runtime.events.LEGACY_MICROPHONE.__len() > 0) {
            short[] pcm = event.getRawAudio().clone();
            Minecraft.getInstance().execute(() -> {
                Avatar current = AvatarManager.getLoadedAvatar(FiguraMod.getLocalPlayerUUID());
                if (current != null && current.luaRuntime != null)
                    current.run(current.luaRuntime.events.LEGACY_MICROPHONE, current.tick, pcmLuaEncode(pcm));
            });
        }

        LuaEvent hostMicrophone = runtime.events.HOST_MICROPHONE;
        if (hostMicrophone.__len() <= 0)
            return;
        boolean locked;
        try {
            locked = runtime.lock.tryLock(HOST_LOCK_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!locked)
            return; // the main thread is running this avatar: this voice frame goes out unchanged
        try {
            if (local.luaRuntime != runtime || !local.loaded)
                return;
            Varargs result = runtime.run(hostMicrophone, local.render, pcmLuaEncode(event.getRawAudio()));
            if (result != null && result.istable(1))
                event.setRawAudio(pcmLuaDecode(result.checktable(1)));
        } catch (Exception ignored) {
        } finally {
            runtime.lock.unlock();
        }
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
