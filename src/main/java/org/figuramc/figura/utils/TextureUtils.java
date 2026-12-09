package org.figuramc.figura.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;

public final class TextureUtils {
    private TextureUtils() {
    }

    /** The atlas whose texture lives at this location ("minecraft:textures/atlas/blocks.png"), or null. */
    public static TextureAtlas atlasByTexture(Identifier location) {
        TextureAtlas[] found = new TextureAtlas[1];
        Minecraft.getInstance().getAtlasManager().forEach((id, atlas) -> {
            if (atlas.location().equals(location))
                found[0] = atlas;
        });
        return found[0];
    }
}
