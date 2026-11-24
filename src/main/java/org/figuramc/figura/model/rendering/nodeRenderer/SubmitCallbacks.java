package org.figuramc.figura.model.rendering.nodeRenderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Figura edits vanilla models (hide, move, re-pose parts) right before vanilla draws them. In 26.x that drawing
 * happens long after the submit, inside the feature renderers, and the submits are records that cannot carry
 * extra fields. So the callbacks queued on a model at submit time are moved into this side table, keyed by the
 * submit object, and taken out again when the feature renderer prepares that submit.
 */
public final class SubmitCallbacks {
    /** Callbacks used to draw extra geometry here; that now happens at submit time, so they get a sink that drops it. */
    public static final FiguraBufferSource DISCARD = renderType -> DiscardingConsumer.INSTANCE;

    private static final int SANITY_LIMIT = 1 << 15;
    private static final Map<Object, Entry> TABLE = new IdentityHashMap<>();

    public record Entry(List<BiFunction<FiguraBufferSource, PoseStack, Boolean>> pre, List<Runnable> post, boolean preventAnimSetup) {
        /** Runs the pre callbacks; false means vanilla should skip drawing (the post callbacks then already ran). */
        public boolean runPre(PoseStack poseStack) {
            boolean draw = true;
            for (var callback : pre)
                if (!callback.apply(DISCARD, poseStack))
                    draw = false;
            if (!draw)
                runPost();
            return draw;
        }

        public void runPost() {
            for (Runnable callback : post)
                callback.run();
        }
    }

    private SubmitCallbacks() {
    }

    /** Copies (does not clear) the callbacks pending on {@code source} onto {@code submit}. */
    public static void attach(Object submit, Object source) {
        if (!(source instanceof FiguraSubmitCallBackExtension ext))
            return;
        var pre = ext.figura$getPreRenderingCallbacks();
        var post = ext.figura$getPostRenderingCallbacks();
        boolean prevent = ext.figura$getPreventAnimSetup();
        if (pre.isEmpty() && post.isEmpty() && !prevent)
            return;
        if (TABLE.size() > SANITY_LIMIT)
            TABLE.clear(); // submits that were never prepared, e.g. a dropped frame
        TABLE.put(submit, new Entry(List.copyOf(pre), List.copyOf(post), prevent));
    }

    /** Forgets what was queued on {@code source}, once every submit made from it has its copy. */
    public static void consume(Object source) {
        if (!(source instanceof FiguraSubmitCallBackExtension ext) || ext.figura$keepCallbacks())
            return;
        if (!ext.figura$getPreRenderingCallbacks().isEmpty())
            ext.figura$getPreRenderingCallbacks().clear();
        if (!ext.figura$getPostRenderingCallbacks().isEmpty())
            ext.figura$getPostRenderingCallbacks().clear();
        ext.figura$setPreventAnimSetup(false);
    }

    public static Entry take(Object submit) {
        return TABLE.isEmpty() ? null : TABLE.remove(submit);
    }

    private enum DiscardingConsumer implements VertexConsumer {
        INSTANCE;

        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int color) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
