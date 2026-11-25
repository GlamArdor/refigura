package org.figuramc.figura.model.rendering.nodeRenderer;

import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import org.apache.commons.lang3.function.TriFunction;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import org.figuramc.figura.model.rendering.buffer.RecordingBufferSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs an avatar draw at submit time: the avatar is walked into a recording buffer while the entity model is
 * still posed for it, and the result goes to the collector as custom geometry. Draws can nest (an avatar can
 * carry an entity task whose entity has its own avatar), so the recorders are kept per depth.
 */
public final class FiguraSubmitter {
    private static final List<RecordingBufferSource> POOL = new ArrayList<>();
    /** Nanoseconds each avatar spent being drawn, summed until read (overlay, tests). */
    public static final java.util.Map<java.util.UUID, long[]> COST = new java.util.concurrent.ConcurrentHashMap<>();
    private static int depth;

    private FiguraSubmitter() {
    }

    /** Whether an avatar is being drawn right now (an entity drawn by an avatar's render task). */
    public static boolean isNested() {
        return depth > 0;
    }

    public static <S> void submit(OrderedSubmitNodeCollector collector, Avatar avatar, S state, TriFunction<Avatar, S, FiguraBufferSource, Void> renderer) {
        if (avatar == null)
            return;
        if (depth >= 8) // an avatar drawing itself through entity tasks
            return;
        if (POOL.size() <= depth)
            POOL.add(new RecordingBufferSource());
        RecordingBufferSource recorder = POOL.get(depth++);
        recorder.reset();
        recorder.withCollector(collector);
        long start = System.nanoTime();
        try {
            renderer.apply(avatar, state, recorder);
            recorder.submitTo(collector);
        } catch (Exception e) {
            FiguraMod.LOGGER.error("Failed to draw avatar of {}", avatar.entityName, e);
        } finally {
            recorder.reset();
            depth--;
            if (avatar.owner != null)
                COST.computeIfAbsent(avatar.owner, k -> new long[2])[0] += System.nanoTime() - start;
        }
    }
}
