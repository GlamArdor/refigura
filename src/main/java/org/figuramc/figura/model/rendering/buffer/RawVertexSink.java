package org.figuramc.figura.model.rendering.buffer;

/**
 * A vertex consumer that keeps vertices as plain ints (RecordingBufferSource), so a part whose vertices come out
 * the same as last frame can be copied in as they were recorded then (ImmediateFiguraRenderer's static parts).
 */
public interface RawVertexSink {
    /** Vertices recorded so far. */
    int vertexMark();

    /** The recorded ints of vertices from (inclusive) to (exclusive), into dst from 0. */
    void copyOut(int from, int to, int[] dst);

    /** Appends vertices recorded earlier by copyOut. */
    void appendRaw(int[] src, int vertices);

    /**
     * The same, and {@code bytes} keeps what these ints come out as in the render type's vertex format, so encoding
     * them again next frame is a copy (RecordingBufferSource.encode fills it the first time).
     */
    default void appendRaw(int[] src, int vertices, EncodedVertices bytes) {
        appendRaw(src, vertices);
    }

    /** Vertices as bytes of one vertex format, kept with the ints they were encoded from (see appendRaw). */
    final class EncodedVertices {
        public byte[] bytes;
        public com.mojang.renderpearl.api.vertex.VertexFormat format;

        /** Forgets the bytes: the ints they came from changed. */
        public void clear() {
            bytes = null;
            format = null;
        }
    }

    /** Ints per vertex. */
    static int stride() {
        return RecordingBufferSource.STRIDE;
    }
}
