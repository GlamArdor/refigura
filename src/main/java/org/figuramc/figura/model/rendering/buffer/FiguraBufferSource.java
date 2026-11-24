package org.figuramc.figura.model.rendering.buffer;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jetbrains.annotations.Nullable;

/**
 * Stand-in for the FiguraBufferSource that 26.x removed: something that hands out a vertex sink per render type.
 */
@FunctionalInterface
public interface FiguraBufferSource {
    VertexConsumer getBuffer(RenderType renderType);

    /** Kept so the old immediate-mode call sites still read the same; the recording source needs no flush. */
    default void endBatch() {
    }

    /**
     * Where items, blocks and text that sit on an avatar get submitted. Null when nothing can take them, for
     * example while vanilla already draws the frame.
     */
    default @Nullable SubmitNodeCollector collector() {
        return null;
    }
}
