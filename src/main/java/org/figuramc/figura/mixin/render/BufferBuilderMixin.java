package org.figuramc.figura.mixin.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import org.figuramc.figura.ducks.BulkVertexSink;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Whole vertices copied in as bytes: avatars drawn on worker threads arrive already in the buffer's format,
 * so the game thread copies memory instead of writing every vertex element by element.
 */
@Mixin(BufferBuilder.class)
public abstract class BufferBuilderMixin implements BulkVertexSink {
    @Shadow @Final private ByteBufferBuilder buffer;
    @Shadow private long vertexPointer;
    @Shadow private int vertices;
    @Shadow @Final private VertexFormat format;
    @Shadow @Final private PrimitiveTopology primitiveTopology;
    @Shadow @Final private int vertexSize;
    @Shadow private int elementsToFill;

    @Shadow protected abstract void ensureBuilding();

    @Shadow protected abstract void endLastVertex();

    @Override
    public boolean figura$putBulk(VertexFormat format, byte[] bytes, int offset, int length, int count) {
        if (count <= 0 || format != this.format || primitiveTopology == PrimitiveTopology.LINES || length != count * vertexSize
                || vertices + count > 16777215)
            return false;
        ensureBuilding();
        endLastVertex();
        long destination = buffer.reserve(length);
        MemoryUtil.memByteBuffer(destination, length).put(bytes, offset, length);
        vertices += count;
        vertexPointer = destination + (long) (count - 1) * vertexSize;
        elementsToFill = 0;
        return true;
    }
}
