package org.figuramc.figura.model.rendering;

/**
 * The game thread savings of 1.3.0 in one switch, so the crowd test can measure them against the old way in
 * the same run: the player model posed and edited once per entity, nameplates built once per tick, no item or
 * cape work for avatars without such parts or events, opaque textures drawn as cutout, one submit per render type.
 */
public final class RenderShortcuts {
    public static volatile boolean on = true;

    /** 1.5.21: vanilla's search for an earlier draw of the same render type through a hash map (RenderTypeGroupMixin). */
    public static volatile boolean drawIndex = true;
    /** For tests: how often that search found an earlier draw. */
    public static final java.util.concurrent.atomic.LongAdder DRAWS_FOUND = new java.util.concurrent.atomic.LongAdder();

    private RenderShortcuts() {
    }
}
