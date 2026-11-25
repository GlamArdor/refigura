package org.figuramc.figura.test;

import net.minecraft.client.Minecraft;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.lua.FiguraLuaRuntime;

/** Switches for the crowd measurement that are not plain settings. */
final class CrowdModes {
    private CrowdModes() {
    }

    /**
     * Compiled Lua is decided when an avatar's runtime is made, so switching means reloading the scripts of
     * every avatar from what is already loaded (no download): the avatar is rebuilt from its own nbt.
     */
    static void setCompiledLua(boolean on) {
        if (FiguraLuaRuntime.compileScripts == on)
            return;
        FiguraLuaRuntime.compileScripts = on;
        for (Avatar avatar : AvatarManager.getLoadedAvatars()) {
            if (avatar.isHost || avatar.owner == null || avatar.nbt == null)
                continue;
            AvatarManager.setAvatarNoFetch(avatar.owner, avatar.nbt);
        }
    }
}
