package org.figuramc.figura.ducks;

import com.mojang.blaze3d.vertex.PoseStack;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;

import java.util.List;
import java.util.function.BiFunction;

// this is used to set callbacks for pre and post rendering for Models, Model Parts, and other things
public interface FiguraSubmitCallBackExtension {
    void figura$addPreRenderingCallback(BiFunction<FiguraBufferSource, PoseStack, Boolean> callback);
    default List<BiFunction<FiguraBufferSource, PoseStack, Boolean>> figura$getPreRenderingCallbacks() {
        return List.of();
    }
    void figura$addPostRenderingCallback(Runnable callback);
    default List<Runnable> figura$getPostRenderingCallbacks() {
        return List.of();
    }

    default boolean figura$getPreventAnimSetup() {
        return false;
    }

    default void figura$setPreventAnimSetup(boolean prevent) {

    }

    /** Keep the callbacks for every submit made from this object instead of handing them to the first one. */
    default boolean figura$keepCallbacks() {
        return false;
    }

    default void figura$setKeepCallbacks(boolean keep) {

    }
}
