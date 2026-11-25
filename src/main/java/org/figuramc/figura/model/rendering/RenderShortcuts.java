package org.figuramc.figura.model.rendering;

/**
 * The game thread savings of 1.3.0 in one switch, so the crowd test can measure them against the old way in
 * the same run: the player model posed and edited once per entity, nameplates built once per tick, no item or
 * cape work for avatars without such parts or events, opaque textures drawn as cutout, one submit per render type.
 */
public final class RenderShortcuts {
    public static volatile boolean on = true;

    private RenderShortcuts() {
    }
}
