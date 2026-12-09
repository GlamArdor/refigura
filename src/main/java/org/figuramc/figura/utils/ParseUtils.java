package org.figuramc.figura.utils;

import net.minecraft.commands.ParseContext;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.Level;
import net.minecraft.commands.arguments.ValidationWrapper;

public final class ParseUtils {
    private ParseUtils() {
    }

    /**
     * What CommandBuildContext.simple(registries, features) was for argument parsing before 26.4: the level's
     * registries and features, no permissions (selectors are not parsed here).
     */
    public static ParseContext context(Level level) {
        return new ParseContext.Simple(PermissionSet.NO_PERMISSIONS, level.registryAccess(), level.enabledFeatures(), ValidationWrapper.Provider.IMMEDIATE);
    }
}
