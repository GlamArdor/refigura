package org.figuramc.figura.compat;

import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import org.figuramc.figura.utils.PlatformUtils;
import org.figuramc.figura.model.rendering.texture.FiguraRenderTypes;

public class IrisCompat {
    public static void assignPipelinesToIrisPrograms() {
        // every Figura render type now sits on a vanilla pipeline, which Iris already knows
    }

    /** Only called when Iris is loaded (see ClientAPI.HAS_IRIS). */
    public static boolean isShadowPass() {
        return IrisApi.getInstance().isRenderingShadowPass();
    }

    private static boolean entityState = PlatformUtils.isModLoaded("iris");

    /**
     * What Iris tells the shader about the thing being drawn (entity, block entity and item ids, block entity pass),
     * taken when an avatar's job is dispatched, inside its entity. Iris reads it when geometry is submitted, and
     * worker jobs are submitted at the end of the pass, after block entities and particles: other players' avatars
     * got whatever was drawn last, which changes from frame to frame, and shaders lit them as that (blinking).
     * Null without Iris.
     */
    public static int[] captureEntityState() {
        if (!entityState)
            return null;
        try {
            CapturedRenderingState state = CapturedRenderingState.INSTANCE;
            return new int[]{state.getCurrentRenderedEntity(), state.getCurrentRenderedBlockEntity(), state.getCurrentRenderedItem(), ImmediateState.isRenderingBEs ? 1 : 0};
        } catch (LinkageError e) {
            entityState = false; // another Iris without these internals
            return null;
        }
    }

    /** Puts back a state from {@link #captureEntityState}; returns the one it replaced. */
    public static int[] applyEntityState(int[] values) {
        if (values == null)
            return null;
        int[] old = captureEntityState();
        if (old == null)
            return null;
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.setCurrentEntity(values[0]);
        state.setCurrentBlockEntity(values[1]);
        state.setCurrentRenderedItem(values[2]);
        ImmediateState.isRenderingBEs = values[3] != 0;
        return old;
    }
}
