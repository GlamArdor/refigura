package org.figuramc.figura.ducks;

import com.mojang.renderpearl.api.vertex.VertexFormat;

/** A buffer builder that can take whole vertices as bytes (see mixin.render.BufferBuilderMixin). */
public interface BulkVertexSink {
    /**
     * Appends {@code vertices} complete vertices already in {@code format}; false (and nothing written) when this
     * buffer cannot take them that way, then the caller writes them one by one.
     */
    boolean figura$putBulk(VertexFormat format, byte[] bytes, int offset, int length, int vertices);
}
