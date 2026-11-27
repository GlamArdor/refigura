package org.figuramc.figura.model.rendering.buffer;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import org.figuramc.figura.ducks.BulkVertexSink;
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

    /** Switch for measuring: when off, encoded segments are ignored and every vertex is replayed one by one. */
    public static volatile boolean bulkCopy = true;
    /** For tests: vertices that went in as bytes and vertices written one by one by submitOwned callbacks. */
    public static final java.util.concurrent.atomic.LongAdder BULK_VERTICES = new java.util.concurrent.atomic.LongAdder(), REPLAYED_VERTICES = new java.util.concurrent.atomic.LongAdder();

    // segments already in the target vertex format (see encode): bytes, and per segment offset, length, vertex count
    private byte[] encoded = new byte[0];
    private int[] encodedOffset = new int[0], encodedLength = new int[0], encodedVertices = new int[0];
    private boolean hasEncoded;
    private ByteBufferBuilder scratch;
    /** Custom geometry callbacks submitted from this source that have not run yet. */
    private final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();

    public void reset() {
        vertexCount = 0;
        if (rawCount > 0)
            java.util.Arrays.fill(rawBytes, 0, rawCount, null);
        rawCount = 0;
        segments.clear();
        groupOf.clear();
        groups.clear();
        current = null;
        collector = null;
        hasEncoded = false;
    }

    /** Whether the callbacks of the last {@link #submitOwned} have all run, so the source can be reused. */
    public boolean idle() {
        return pending.get() == 0;
    }

    /** Forgets callbacks that will never run (their frame was abandoned). */
    public void abandonPending() {
        pending.set(0);
    }

    /**
     * Turns the recorded vertices into the bytes the render types' buffers hold, segment by segment, so the game
     * thread only has to copy memory later. Meant for worker threads (AvatarJobs). Lines are left alone: their
     * buffers write each vertex twice.
     */
    public void encode() {
        hasEncoded = false;
        if (!bulkCopy)
            return;
        int n = segments.size();
        if (n == 0 || vertexCount == 0)
            return;
        if (encodedOffset.length < n) {
            encodedOffset = new int[n];
            encodedLength = new int[n];
            encodedVertices = new int[n];
        }
        if (scratch == null)
            scratch = new ByteBufferBuilder(1 << 16);
        int used = 0;
        int raw = 0;
        for (int s = 0; s < n; s++) {
            Segment segment = segments.get(s);
            int from = segment.start, to = endOf(s);
            encodedLength[s] = -1;
            // ranges copied in by appendRaw before this segment
            while (raw < rawCount && rawStart[raw] < from)
                raw++;
            if (to <= from || segment.renderType.primitiveTopology() == PrimitiveTopology.LINES)
                continue;
            BufferBuilder builder = new BufferBuilder(scratch, segment.renderType.primitiveTopology(), segment.renderType.format());
            boolean lineWidth = hasLineWidth(segment.renderType);
            if (encodedStatic && !legacyReplay && raw < rawCount && rawStart[raw] < to) {
                if (encodeVerify) {
                    // game test: the segment both ways, compared byte for byte
                    byte[] plain = segmentBytes(segment, from, to, -1);
                    byte[] copied = segmentBytes(segment, from, to, raw);
                    ENCODE_CHECKS.increment();
                    if (!sameWrittenBytes(plain, copied, segment.renderType.format())) {
                        ENCODE_MISMATCHES.increment();
                        if (firstMismatch == null) {
                            int at = Arrays.mismatch(plain, copied);
                            StringBuilder sb = new StringBuilder("segment " + from + ".." + to + " " + segment.renderType + " lengths " + plain.length + "/" + copied.length + " first diff at byte " + at
                                    + " (vertex size " + segment.renderType.format().getVertexSize() + ") ranges:");
                            for (int r = raw; r < rawCount && rawStart[r] < to; r++)
                                sb.append(' ').append(rawStart[r]).append('+').append(rawLength[r]);
                            firstMismatch = sb.toString();
                        }
                    }
                }
                raw = replayWithRaw(segment, from, to, builder, lineWidth, raw);
            } else {
                replay(data, from, to, builder, lineWidth);
            }
            try (MeshData mesh = builder.build()) {
                if (mesh == null)
                    continue;
                java.nio.ByteBuffer bytes = mesh.vertexBuffer();
                int length = bytes.remaining();
                if (used + length > encoded.length)
                    encoded = Arrays.copyOf(encoded, Math.max(used + length, encoded.length * 2));
                bytes.get(encoded, used, length);
                encodedOffset[s] = used;
                encodedLength[s] = length;
                encodedVertices[s] = to - from;
                used += length;
            }
        }
        hasEncoded = true;
    }



    /** Switch for the crowd A/B (1.5.21): vertices copied in by appendRaw also copied in as their bytes from last time. */
    public static volatile boolean encodedStatic = true;
    /** Game test: segments with such vertices are encoded both ways and compared. */
    public static volatile boolean encodeVerify;
    public static volatile String firstMismatch;
    public static final java.util.concurrent.atomic.LongAdder ENCODE_CHECKS = new java.util.concurrent.atomic.LongAdder(), ENCODE_MISMATCHES = new java.util.concurrent.atomic.LongAdder(),
            ENCODE_COPIED = new java.util.concurrent.atomic.LongAdder();

    // vertex ranges that came in through appendRaw with an EncodedVertices: first vertex, count, the bytes holder
    private int[] rawStart = new int[64], rawLength = new int[64];
    private RawVertexSink.EncodedVertices[] rawBytes = new RawVertexSink.EncodedVertices[64];
    private int rawCount;
    private ByteBufferBuilder rawScratch;

    /**
     * Encodes vertices from..to of a segment into the builder: runs that came in through appendRaw as their kept
     * bytes (made here from their ints the first time, or again when the format differs), the rest one by one.
     * Returns the first raw range after the segment.
     */
    private int replayWithRaw(Segment segment, int from, int to, BufferBuilder builder, boolean lineWidth, int raw) {
        com.mojang.renderpearl.api.vertex.VertexFormat format = segment.renderType.format();
        int cursor = from;
        for (; raw < rawCount && rawStart[raw] < to; raw++) {
            int start = rawStart[raw], end = start + rawLength[raw];
            if (start < cursor || end > to)
                break; // not laid out as appendRaw makes them: the rest one by one
            if (start > cursor)
                replay(data, cursor, start, builder, lineWidth);
            RawVertexSink.EncodedVertices kept = rawBytes[raw];
            if (kept.bytes == null || kept.format != format) {
                kept.bytes = encodeRange(segment, start, end, lineWidth);
                kept.format = kept.bytes == null ? null : format;
            }
            if (kept.bytes != null && ((BulkVertexSink) builder).figura$putBulk(format, kept.bytes, 0, kept.bytes.length, end - start)) {
                ENCODE_COPIED.add(end - start);
            } else {
                replay(data, start, end, builder, lineWidth);
            }
            cursor = end;
        }
        if (cursor < to)
            replay(data, cursor, to, builder, lineWidth);
        while (raw < rawCount && rawStart[raw] < to)
            raw++;
        return raw;
    }

    /** The bytes vertices from..to come out as in the segment's format, or null. */
    private byte[] encodeRange(Segment segment, int from, int to, boolean lineWidth) {
        if (rawScratch == null)
            rawScratch = new ByteBufferBuilder(1 << 12);
        BufferBuilder builder = new BufferBuilder(rawScratch, segment.renderType.primitiveTopology(), segment.renderType.format());
        replay(data, from, to, builder, lineWidth);
        try (MeshData mesh = builder.build()) {
            if (mesh == null)
                return null;
            java.nio.ByteBuffer bytes = mesh.vertexBuffer();
            byte[] out = new byte[bytes.remaining()];
            bytes.get(out);
            return out;
        }
    }

    /**
     * Game test: byte for byte, except what BufferBuilder never writes (the fourth byte of a normal, bytes between
     * elements): that is whatever the buffer's memory held before, different in every buffer.
     */
    static boolean sameWrittenBytes(byte[] a, byte[] b, com.mojang.renderpearl.api.vertex.VertexFormat format) {
        if (a.length != b.length)
            return false;
        int size = format.getVertexSize();
        boolean[] written = new boolean[size];
        for (var element : format.getElements()) {
            int length = element.name().equals("Normal") ? 3 : element.format().blockSize();
            for (int i = element.offset(); i < Math.min(size, element.offset() + length); i++)
                written[i] = true;
        }
        for (int i = 0; i < a.length; i++)
            if (a[i] != b[i] && written[i % size])
                return false;
        return true;
    }

    /** Game test: a segment's bytes, with its raw ranges from {@code raw} on (or none for -1). */
    private byte[] segmentBytes(Segment segment, int from, int to, int raw) {
        ByteBufferBuilder verifyScratch = new ByteBufferBuilder(1 << 12);
        try {
            BufferBuilder builder = new BufferBuilder(verifyScratch, segment.renderType.primitiveTopology(), segment.renderType.format());
            boolean lineWidth = hasLineWidth(segment.renderType);
            if (raw < 0)
                replay(data, from, to, builder, lineWidth);
            else
                replayWithRaw(segment, from, to, builder, lineWidth, raw);
            try (MeshData mesh = builder.build()) {
                if (mesh == null)
                    return new byte[0];
                java.nio.ByteBuffer bytes = mesh.vertexBuffer();
                byte[] out = new byte[bytes.remaining()];
                bytes.get(out);
                return out;
            }
        } finally {
            verifyScratch.close();
        }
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
            // segments of one render type, gathered while recording (on the worker) for submitOwned
            Group group = groupOf.get(renderType);
            if (group == null) {
                group = new Group(renderType);
                groupOf.put(renderType, group);
                groups.add(group);
            }
            group.add(segments.size() - 1);
        }
        return recorder;
    }

    /**
     * Like {@link #submitTo}, but without copying: the callbacks read this source directly, so it must not be
     * reset or reused until {@link #idle()} (AvatarJobs keeps it aside until then). Encoded segments are copied
     * into the target buffer in one piece when it is a plain buffer builder of the same format.
     */
    public void submitOwned(OrderedSubmitNodeCollector collector) {
        if (vertexCount == 0)
            return;
        if (!org.figuramc.figura.model.rendering.RenderShortcuts.on) {
            submitOwnedPerSegment(collector);
            return;
        }
        PoseStack identity = new PoseStack();
        // one submit per render type, not per segment: parts switching between textures or primary and
        // emissive make many short segments, and each submit costs the game thread (and is sorted when
        // translucent). Vanilla batches custom geometry by render type anyway, so the order is kept where it counts.
        for (Group group : groups) {
            RenderType type = group.type;
            int n = 0;
            int[] indices = new int[group.count], froms = new int[group.count], tos = new int[group.count];
            for (int g = 0; g < group.count; g++) {
                int t = group.segments[g], from = segments.get(t).start, to = endOf(t);
                if (to > from) {
                    indices[n] = t;
                    froms[n] = from;
                    tos[n] = to;
                    n++;
                }
            }
            if (n == 0)
                continue;
            int count = n;
            boolean lineWidth = hasLineWidth(type);
            pending.incrementAndGet();
            collector.submitCustomGeometry(identity, type, (pose, buffer) -> {
                try {
                    for (int i = 0; i < count; i++) {
                        int index = indices[i], from = froms[i], to = tos[i];
                        if (!(bulkCopy && hasEncoded && encodedLength[index] >= 0 && buffer instanceof BulkVertexSink sink
                                && sink.figura$putBulk(type.format(), encoded, encodedOffset[index], encodedLength[index], encodedVertices[index]))) {
                            replay(data, from, to, buffer, lineWidth);
                            REPLAYED_VERTICES.add(to - from);
                        } else {
                            BULK_VERTICES.add(to - from);
                        }
                    }
                } finally {
                    pending.decrementAndGet();
                }
            });
        }
    }

    /** submitOwned as it was before 1.3.0, one submit per segment (for the crowd test's comparison). */
    private void submitOwnedPerSegment(OrderedSubmitNodeCollector collector) {
        PoseStack identity = new PoseStack();
        for (int s = 0; s < segments.size(); s++) {
            Segment segment = segments.get(s);
            int end = endOf(s);
            if (end <= segment.start)
                continue;
            int from = segment.start, to = end, index = s;
            pending.incrementAndGet();
            collector.submitCustomGeometry(identity, segment.renderType, (pose, buffer) -> {
                try {
                    if (!(bulkCopy && hasEncoded && encodedLength[index] >= 0 && buffer instanceof BulkVertexSink sink
                            && sink.figura$putBulk(segment.renderType.format(), encoded, encodedOffset[index], encodedLength[index], encodedVertices[index]))) {
                        replay(data, from, to, buffer, hasLineWidth(segment.renderType));
                        REPLAYED_VERTICES.add(to - from);
                    } else {
                        BULK_VERTICES.add(to - from);
                    }
                } finally {
                    pending.decrementAndGet();
                }
            });
        }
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
            boolean lineWidth = hasLineWidth(segment.renderType);
            collector.submitCustomGeometry(identity, segment.renderType, (pose, buffer) -> replay(snapshot, from, to, buffer, lineWidth));
        }
    }

    /** Writes the recorded vertices straight into another sink (GUI paths that still draw immediately). */
    public void replayInto(FiguraBufferSource target) {
        for (int s = 0; s < segments.size(); s++) {
            Segment segment = segments.get(s);
            int end = endOf(s);
            if (end > segment.start)
                replay(data, segment.start, end, target.getBuffer(segment.renderType), hasLineWidth(segment.renderType));
        }
    }

    /** Whether vertices of this render type carry a line width (only lines do; others get it set and ignore it). */
    static boolean hasLineWidth(RenderType type) {
        return legacyReplay || type.format().contains("LineWidth");
    }

    /** For measuring against 1.1.0: every vertex written element by element, as it was. */
    public static volatile boolean legacyReplay;

    static void replay(int[] d, int from, int to, VertexConsumer buffer, boolean lineWidth) {
        for (int v = from; v < to; v++) {
            int i = v * STRIDE;
            if (!lineWidth || d[i + 11] == 0) {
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

    private static final class Group {
        final RenderType type;
        int[] segments = new int[4];
        int count;

        Group(RenderType type) {
            this.type = type;
        }

        void add(int segment) {
            if (count == segments.length)
                segments = Arrays.copyOf(segments, count * 2);
            segments[count++] = segment;
        }
    }

    private final java.util.IdentityHashMap<RenderType, Group> groupOf = new java.util.IdentityHashMap<>();
    private final List<Group> groups = new ArrayList<>();

    private record Segment(RenderType renderType, int start) {
    }

    private final class Recorder implements VertexConsumer, RawVertexSink {
        private int base = -1;

        @Override
        public int vertexMark() {
            return vertexCount;
        }

        @Override
        public void copyOut(int from, int to, int[] dst) {
            System.arraycopy(data, from * STRIDE, dst, 0, (to - from) * STRIDE);
        }

        @Override
        public void appendRaw(int[] src, int vertices) {
            int need = (vertexCount + vertices) * STRIDE;
            if (need > data.length)
                data = Arrays.copyOf(data, Math.max(need, data.length * 2));
            System.arraycopy(src, 0, data, vertexCount * STRIDE, vertices * STRIDE);
            vertexCount += vertices;
            base = -1;
        }

        @Override
        public void appendRaw(int[] src, int vertices, EncodedVertices bytes) {
            int start = vertexCount;
            appendRaw(src, vertices);
            if (bytes == null || vertices <= 0)
                return;
            if (rawCount == rawStart.length) {
                rawStart = Arrays.copyOf(rawStart, rawCount * 2);
                rawLength = Arrays.copyOf(rawLength, rawCount * 2);
                rawBytes = Arrays.copyOf(rawBytes, rawCount * 2);
            }
            rawStart[rawCount] = start;
            rawLength[rawCount] = vertices;
            rawBytes[rawCount] = bytes;
            rawCount++;
        }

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
