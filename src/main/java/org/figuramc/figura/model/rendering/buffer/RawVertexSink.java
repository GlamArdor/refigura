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

    /** Ints per vertex. */
    static int stride() {
        return RecordingBufferSource.STRIDE;
    }
}
