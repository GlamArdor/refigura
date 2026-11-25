package org.figuramc.figura.utils;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.network.chat.Component;

/** The last nameplate text built for an entity, see EntityRendererMixin.figura$playerNameText. */
public record NameCache(Component json, Component name, Component replacement, Component text, Component badged, Component result, int tick) {
    public static final Int2ObjectOpenHashMap<NameCache> CACHE = new Int2ObjectOpenHashMap<>();

    public static void put(int entityId, NameCache entry) {
        if (CACHE.size() > 512)
            CACHE.clear();
        CACHE.put(entityId, entry);
    }
}
