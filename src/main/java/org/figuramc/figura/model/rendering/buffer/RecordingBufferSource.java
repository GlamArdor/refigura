package org.figuramc.figura.model.rendering.buffer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Records already transformed vertices per render type, keeping submission order, and later hands them to the
 * vanilla submit collector as custom geometry. This is how Figura's immediate-mode renderer fits the 26.x
 * submit/prepare split: the avatar is walked once at submit time, while the entity model is posed, and the
 * finished vertices are copied into the frame's staged buffer when vanilla prepares the custom feature.
 *
 * Instances are reused between frames (see {@link #reset()}), so steady state allocates nothing.
 */
public final class RecordingBufferSource implements FiguraBufferSource {
    // x y z color u v uv1 uv2 nx ny nz lineWidth
    static final int STRIDE = 12;

    private int[] data = new int[STRIDE * 1024];
    private int vertexCount;
    private final List<Segment> segments = new ArrayList<>();
    private final Recorder recorder = new Recorder();
    private Segment current;
    private SubmitNodeCollector collector;

    public void reset() {
        vertexCount = 0;
        segments.clear();
        current = null;
        collector = null;
    }

    public RecordingBufferSource withCollector(OrderedSubmitNodeCollector collector) {
        this.collector = collector == null ? null : OrderedCollectorAdapter.of(collector);
        return this;
    }

    @Override
    public SubmitNodeCollector collector() {
        return collector;
    }

    public boolean isEmpty() {
        return vertexCount == 0;
    }

    public int vertexCount() {
        return vertexCount;
    }

    @Override
    public VertexConsumer getBuffer(RenderType renderType) {
        if (current == null || current.renderType != renderType) {
            current = new Segment(renderType, vertexCount);
            segments.add(current);
        }
        return recorder;
    }

    /** Submits everything recorded so far, in order. The source may be reset right after. */
    public void submitTo(OrderedSubmitNodeCollector collector) {
        if (vertexCount == 0)
            return;
        PoseStack identity = new PoseStack();
        // the copy is what the deferred callbacks read, so reusing this source next frame is safe
        int[] snapshot = Arrays.copyOf(data, vertexCount * STRIDE);
        for (int s = 0; s < segments.size(); s++) {
            Segment segment = segments.get(s);
            int end = endOf(s);
            if (end <= segment.start)
                continue;
            int from = segment.start, to = end;
            collector.submitCustomGeometry(identity, segment.renderType, (pose, buffer) -> replay(snapshot, from, to, buffer));
        }
    }

    /** Writes the recorded vertices straight into another sink (GUI paths that still draw immediately). */
    public void replayInto(FiguraBufferSource target) {
        for (int s = 0; s < segments.size(); s++) {
            Segment segment = segments.get(s);
            int end = endOf(s);
            if (end > segment.start)
                replay(data, segment.start, end, target.getBuffer(segment.renderType));
        }
    }

    static void replay(int[] d, int from, int to, VertexConsumer buffer) {
        for (int v = from; v < to; v++) {
            int i = v * STRIDE;
            if (d[i + 11] == 0) {
                // one call per vertex: BufferBuilder writes an entity vertex in one go instead of element by element
                buffer.addVertex(Float.intBitsToFloat(d[i]), Float.intBitsToFloat(d[i + 1]), Float.intBitsToFloat(d[i + 2]), d[i + 3],
                        Float.intBitsToFloat(d[i + 4]), Float.intBitsToFloat(d[i + 5]), d[i + 6], d[i + 7],
                        Float.intBitsToFloat(d[i + 8]), Float.intBitsToFloat(d[i + 9]), Float.intBitsToFloat(d[i + 10]));
                continue;
            }
            buffer.addVertex(Float.intBitsToFloat(d[i]), Float.intBitsToFloat(d[i + 1]), Float.intBitsToFloat(d[i + 2]));
            buffer.setColor(d[i + 3]);
            buffer.setUv(Float.intBitsToFloat(d[i + 4]), Float.intBitsToFloat(d[i + 5]));
            buffer.setUv1(d[i + 6] & 0xFFFF, d[i + 6] >>> 16);
            buffer.setUv2(d[i + 7] & 0xFFFF, d[i + 7] >>> 16);
            buffer.setNormal(Float.intBitsToFloat(d[i + 8]), Float.intBitsToFloat(d[i + 9]), Float.intBitsToFloat(d[i + 10]));
            if (d[i + 11] != 0)
                buffer.setLineWidth(Float.intBitsToFloat(d[i + 11]));
        }
    }

    private int endOf(int segment) {
        return segment + 1 < segments.size() ? segments.get(segment + 1).start : vertexCount;
    }

    private record Segment(RenderType renderType, int start) {
    }

    private final class Recorder implements VertexConsumer {
        private int base = -1;

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            int need = (vertexCount + 1) * STRIDE;
            if (need > data.length)
                data = Arrays.copyOf(data, Math.max(need, data.length * 2));
            base = vertexCount * STRIDE;
            vertexCount++;
            data[base] = Float.floatToRawIntBits(x);
            data[base + 1] = Float.floatToRawIntBits(y);
            data[base + 2] = Float.floatToRawIntBits(z);
            data[base + 3] = -1;
            data[base + 4] = 0;
            data[base + 5] = 0;
            data[base + 6] = 0;
            data[base + 7] = 0;
            data[base + 8] = 0;
            data[base + 9] = Float.floatToRawIntBits(1f);
            data[base + 10] = 0;
            data[base + 11] = 0;
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return setColor((a & 0xFF) << 24 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | (b & 0xFF));
        }

        @Override
        public VertexConsumer setColor(int color) {
            if (base >= 0) data[base + 3] = color;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            if (base >= 0) {
                data[base + 4] = Float.floatToRawIntBits(u);
                data[base + 5] = Float.floatToRawIntBits(v);
            }
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            if (base >= 0) data[base + 6] = (u & 0xFFFF) | (v & 0xFFFF) << 16;
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            if (base >= 0) data[base + 7] = (u & 0xFFFF) | (v & 0xFFFF) << 16;
            return this;
        }

        @Override
        public VertexConsumer setUv3(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            if (base >= 0) {
                data[base + 8] = Float.floatToRawIntBits(x);
                data[base + 9] = Float.floatToRawIntBits(y);
                data[base + 10] = Float.floatToRawIntBits(z);
            }
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            if (base >= 0) data[base + 11] = Float.floatToRawIntBits(width);
            return this;
        }
    }
}
