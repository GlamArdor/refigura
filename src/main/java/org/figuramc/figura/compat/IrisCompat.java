package org.figuramc.figura.compat;

import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import org.figuramc.figura.model.rendering.texture.FiguraRenderTypes;

public class IrisCompat {
    public static void assignPipelinesToIrisPrograms() {
        // every Figura render type now sits on a vanilla pipeline, which Iris already knows
    }

    /** Only called when Iris is loaded (see ClientAPI.HAS_IRIS). */
    public static boolean isShadowPass() {
        return IrisApi.getInstance().isRenderingShadowPass();
    }
}
